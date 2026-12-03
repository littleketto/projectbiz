package com.quizassistant.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.quizassistant.R
import com.quizassistant.capture.accessibility.AccessibilityCaptureBus
import com.quizassistant.capture.accessibility.AccessibilityQuestionStrategy
import com.quizassistant.capture.network.LocalVpnService
import com.quizassistant.capture.network.NetworkCaptureBus
import com.quizassistant.capture.network.NetworkQuestionStrategy
import com.quizassistant.capture.network.NetworkSelfTest
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.LlmTier
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import com.quizassistant.overlay.OverlayManager
import com.quizassistant.ui.SetupActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Persistent foreground service hosting the Overlay HUD and the WaterfallOrchestrator.
 * Phase 3 wires Plan A (VPN) -> Plan B (AccessibilityNodeInfo) automatic cascade.
 */
class AssistantForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var overlayManager: OverlayManager
    private lateinit var orchestrator: WaterfallOrchestrator
    private var collectorJob: Job? = null
    private var stateObserverJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        overlayManager = OverlayManager(applicationContext)
        orchestrator = WaterfallOrchestrator(
            strategies = listOf(
                NetworkQuestionStrategy(applicationContext),
                AccessibilityQuestionStrategy()
            )
        )
        ensureNotificationChannel()
        observeOrchestratorOutputs()
    }

    private fun observeOrchestratorOutputs() {
        collectorJob?.cancel()
        collectorJob = serviceScope.launch {
            orchestrator.questions.collect { question ->
                val preview = if (question.options.isEmpty()) {
                    "[${question.format.name}] ${question.questionText}"
                } else {
                    "${question.questionText} (${question.options.size} şık)"
                }
                val totalMs = LatencyTracker.markStage(
                    question.traceId,
                    "ORCH_DISPATCH",
                    "src=${question.source.label}"
                )
                overlayManager.renderAnswer(
                    LlmAnswer(
                        traceId = question.traceId,
                        tier = LlmTier.FAST,
                        modelLabel = question.source.label,
                        answerText = preview,
                        latencyMs = totalMs
                    )
                )
                overlayManager.renderAnswer(
                    LlmAnswer(
                        traceId = question.traceId,
                        tier = LlmTier.ACCURATE,
                        modelLabel = "FORMAT",
                        answerText = "Kaynak: ${question.source.label} • ${question.format.name}",
                        latencyMs = totalMs
                    )
                )
                LatencyTracker.endTrace(
                    question.traceId,
                    "CAPTURE_E2E",
                    "captured_via=${question.source.label}"
                )
            }
        }

        stateObserverJob?.cancel()
        stateObserverJob = serviceScope.launch {
            launch {
                orchestrator.activeSource.collect { source ->
                    if (overlayManager.isShowing) {
                        val label = when (source) {
                            null -> "Şelale Beklemede"
                            else -> "Aktif: ${source.label}"
                        }
                        overlayManager.updateStatus(label)
                    }
                }
            }
            launch {
                merge(NetworkCaptureBus.results, AccessibilityCaptureBus.results).collect { result ->
                    if (result is CaptureResult.FallbackRequired) {
                        overlayManager.updateStatus(
                            statusText = "${result.fromSource.label}→Sonraki (${result.reason.name})",
                            latencyMs = result.elapsedMs
                        )
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startInForeground()
                val targetPkg = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
                AccessibilityCaptureBus.targetPackageName = targetPkg
                val shown = overlayManager.show()
                isRunning = shown
                if (shown) {
                    orchestrator.start(serviceScope)
                } else {
                    stopSelf()
                }
            }

            ACTION_START_VPN_MONITOR -> {
                startInForeground()
                if (!overlayManager.isShowing) {
                    isRunning = overlayManager.show()
                }
                val targetPkg = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
                AccessibilityCaptureBus.targetPackageName = targetPkg
                LocalVpnService.start(applicationContext, targetPkg)
                serviceScope.launch {
                    delay(200L) // Allow TUN establishment
                    orchestrator.start(serviceScope)
                }
            }

            ACTION_STOP_VPN_MONITOR -> {
                LocalVpnService.stop(applicationContext)
                overlayManager.updateStatus("Plan A VPN Durduruldu")
            }

            ACTION_TEST_PLAN_A_JSON -> {
                serviceScope.launch(Dispatchers.IO) {
                    NetworkSelfTest.sendPlaintextQuestionPacket(openEnded = false)
                }
            }

            ACTION_TEST_PLAN_A_OPEN_ENDED -> {
                serviceScope.launch(Dispatchers.IO) {
                    NetworkSelfTest.sendPlaintextQuestionPacket(openEnded = true)
                }
            }

            ACTION_TEST_PLAN_A_TLS -> {
                serviceScope.launch(Dispatchers.IO) {
                    NetworkSelfTest.sendTlsFallbackPacket()
                }
            }

            ACTION_STOP -> {
                orchestrator.stop()
                LocalVpnService.stop(applicationContext)
                overlayManager.hide()
                isRunning = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            ACTION_TOGGLE_TOUCH_LOCK -> {
                val locked = !overlayManager.isTouchLocked
                overlayManager.setTouchLocked(locked)
                isTouchLocked = locked
            }

            ACTION_TEST_DUAL_HUD -> {
                runDualSlotLatencySimulation()
            }
        }
        return START_STICKY
    }

    private fun runDualSlotLatencySimulation() {
        if (!overlayManager.isShowing) {
            startInForeground()
            if (!overlayManager.show()) return
            isRunning = true
        }
        serviceScope.launch {
            val traceId = LatencyTracker.startTrace("PHASE1_HUD_TEST")
            overlayManager.clearAnswers("TEST • Ölçülüyor")

            val fastAnswer = LlmAnswer(
                traceId = traceId,
                tier = LlmTier.FAST,
                modelLabel = "FAST-SIM",
                answerText = "Ankara (Hızlı Cevap)",
                latencyMs = LatencyTracker.markStage(traceId, "SIM_FAST_READY", "tier=FAST")
            )
            overlayManager.renderAnswer(fastAnswer)

            delay(250L)
            val accurateAnswer = LlmAnswer(
                traceId = traceId,
                tier = LlmTier.ACCURATE,
                modelLabel = "ACC-SIM",
                answerText = "Ankara ✓ (Doğrulandı)",
                latencyMs = LatencyTracker.markStage(traceId, "SIM_ACCURATE_DONE", "tier=ACCURATE")
            )
            overlayManager.renderAnswer(accurateAnswer)
            LatencyTracker.endTrace(traceId, "SIM_COMPLETE", "ok")
        }
    }

    private fun startInForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        Log.i(LogTags.OVERLAY, "AssistantForegroundService running in foreground.")
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, SetupActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        stateObserverJob?.cancel()
        orchestrator.stop()
        LocalVpnService.stop(applicationContext)
        overlayManager.hide()
        isRunning = false
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "quiz_assistant_engine"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.quizassistant.action.START"
        const val ACTION_STOP = "com.quizassistant.action.STOP"
        const val ACTION_TOGGLE_TOUCH_LOCK = "com.quizassistant.action.TOGGLE_TOUCH_LOCK"
        const val ACTION_TEST_DUAL_HUD = "com.quizassistant.action.TEST_DUAL_HUD"
        const val ACTION_START_VPN_MONITOR = "com.quizassistant.action.START_VPN_MONITOR"
        const val ACTION_STOP_VPN_MONITOR = "com.quizassistant.action.STOP_VPN_MONITOR"
        const val ACTION_TEST_PLAN_A_JSON = "com.quizassistant.action.TEST_PLAN_A_JSON"
        const val ACTION_TEST_PLAN_A_OPEN_ENDED = "com.quizassistant.action.TEST_PLAN_A_OPEN_ENDED"
        const val ACTION_TEST_PLAN_A_TLS = "com.quizassistant.action.TEST_PLAN_A_TLS"
        const val EXTRA_TARGET_PACKAGE = "extra_target_package"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isTouchLocked: Boolean = false
            private set

        fun sendAction(context: Context, action: String, targetPackage: String = "") {
            val intent = Intent(context, AssistantForegroundService::class.java).apply {
                this.action = action
                if (targetPackage.isNotBlank()) {
                    putExtra(EXTRA_TARGET_PACKAGE, targetPackage)
                }
            }
            val backgroundSafe = action == ACTION_STOP ||
                action == ACTION_TOGGLE_TOUCH_LOCK ||
                action == ACTION_STOP_VPN_MONITOR ||
                action == ACTION_TEST_PLAN_A_JSON ||
                action == ACTION_TEST_PLAN_A_OPEN_ENDED ||
                action == ACTION_TEST_PLAN_A_TLS

            if (backgroundSafe) {
                context.startService(intent)
            } else {
                context.startForegroundService(intent)
            }
        }
    }
}
