package com.quizassistant.capture.network

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.FallbackReason
import com.quizassistant.core.model.SourceType
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.IOException

/**
 * Plan A: Local VpnService network monitor.
 *
 * Isolates traffic to a single target application via [Builder.addAllowedApplication].
 * - Plaintext HTTP/WebSocket JSON payloads are parsed in <15ms and emitted as [CaptureResult.Success].
 * - Encrypted TLS/QUIC traffic (port 443 or TLS ClientHello) triggers an immediate <5ms
 *   [CaptureResult.FallbackRequired] and releases the TUN interface so the target app's
 *   encrypted network traffic continues natively without blocking.
 */
class LocalVpnService : VpnService() {

    private val vpnScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunInterface: ParcelFileDescriptor? = null
    private var readerJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val targetPkg = intent.getStringExtra(EXTRA_TARGET_PACKAGE)
                    ?.takeIf { it.isNotBlank() }
                    ?: packageName
                startVpn(targetPkg)
            }

            ACTION_STOP -> {
                stopVpn()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startVpn(targetPackage: String) {
        stopVpn()

        try {
            val builder = Builder()
                .setSession("QuizAssistant-PlanA")
                .setMtu(1500)
                .addAddress("10.88.0.2", 32)
                .addRoute("0.0.0.0", 0)
                .setBlocking(true)

            try {
                builder.addAllowedApplication(targetPackage)
            } catch (e: Exception) {
                Log.w(LogTags.VPN, "Target package not found ($targetPackage), falling back to self-test scope.")
                builder.addAllowedApplication(packageName)
            }

            val pfd = builder.establish()
            if (pfd == null) {
                Log.e(LogTags.VPN, "VpnService.Builder.establish() returned null (VPN permission missing?).")
                NetworkCaptureBus.isVpnActive = false
                NetworkCaptureBus.emit(
                    CaptureResult.FallbackRequired(
                        fromSource = SourceType.PLAN_A_VPN,
                        reason = FallbackReason.NOT_READY,
                        elapsedMs = 0.0
                    )
                )
                stopSelf()
                return
            }

            tunInterface = pfd
            NetworkCaptureBus.isVpnActive = true
            NetworkCaptureBus.targetPackageName = targetPackage
            Log.i(LogTags.VPN, "TUN established for package=$targetPackage")

            startPacketLoop(pfd)
        } catch (e: Exception) {
            Log.e(LogTags.VPN, "Failed to establish TUN interface", e)
            NetworkCaptureBus.isVpnActive = false
            NetworkCaptureBus.emit(CaptureResult.Error(SourceType.PLAN_A_VPN, e))
            stopSelf()
        }
    }

    private fun startPacketLoop(pfd: ParcelFileDescriptor) {
        readerJob = vpnScope.launch {
            val input = FileInputStream(pfd.fileDescriptor)
            val buffer = ByteArray(32_767) // Single reusable buffer (zero GC per packet)

            try {
                while (isActive) {
                    val bytesRead = input.read(buffer)
                    if (bytesRead <= 0) continue

                    val packetStartNanos = SystemClock.elapsedRealtimeNanos()
                    val packet = Ipv4PacketParser.parse(buffer, bytesRead) ?: continue

                    if (packet.isTlsOrEncrypted) {
                        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - packetStartNanos) / 1_000_000.0
                        val traceId = LatencyTracker.startTrace("PLAN_A_TLS_PACKET")
                        LatencyTracker.endTrace(
                            traceId,
                            "PLAN_A_FALLBACK",
                            "reason=TLS_ENCRYPTED dstPort=${packet.destPort} parse=${String.format("%.2f", elapsedMs)}ms"
                        )
                        NetworkCaptureBus.emit(
                            CaptureResult.FallbackRequired(
                                fromSource = SourceType.PLAN_A_VPN,
                                reason = FallbackReason.TLS_ENCRYPTED,
                                elapsedMs = elapsedMs
                            )
                        )
                        // Release TUN immediately so encrypted app traffic resumes natively!
                        stopVpn()
                        stopSelf()
                        break
                    }

                    if (packet.payloadLength > 0) {
                        val textPayload = Ipv4PacketParser.extractUtf8Payload(buffer, packet) ?: continue
                        val traceId = LatencyTracker.startTrace("PLAN_A_PACKET")
                        val parsed = PayloadQuestionParser.tryParse(textPayload, traceId)
                        if (parsed != null) {
                            val elapsedMs = (SystemClock.elapsedRealtimeNanos() - packetStartNanos) / 1_000_000.0
                            LatencyTracker.markStage(
                                traceId,
                                "PLAN_A_JSON_HIT",
                                "format=${parsed.format} opts=${parsed.options.size} parse=${String.format("%.2f", elapsedMs)}ms"
                            )
                            NetworkCaptureBus.emit(
                                CaptureResult.Success(
                                    question = parsed,
                                    captureDurationMs = elapsedMs
                                )
                            )
                        }
                    }
                }
            } catch (e: IOException) {
                if (isActive) {
                    Log.d(LogTags.VPN, "TUN read loop closed: ${e.message}")
                }
            }
        }
    }

    private fun stopVpn() {
        NetworkCaptureBus.isVpnActive = false
        readerJob?.cancel()
        readerJob = null
        try {
            tunInterface?.close()
        } catch (_: IOException) {
        } finally {
            tunInterface = null
        }
        Log.i(LogTags.VPN, "TUN interface closed.")
    }

    override fun onRevoke() {
        Log.w(LogTags.VPN, "VPN permission revoked by system.")
        stopVpn()
        super.onRevoke()
        stopSelf()
    }

    override fun onDestroy() {
        stopVpn()
        vpnScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.quizassistant.vpn.START"
        const val ACTION_STOP = "com.quizassistant.vpn.STOP"
        const val EXTRA_TARGET_PACKAGE = "extra_target_package"

        fun start(context: Context, targetPackage: String = "") {
            val intent = Intent(context, LocalVpnService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TARGET_PACKAGE, targetPackage)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocalVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
