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
import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.LlmTier
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import com.quizassistant.overlay.OverlayManager
import com.quizassistant.ui.SetupActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Persistent foreground service hosting the Overlay HUD and the WaterfallOrchestrator.
 * Keeps background capture & rendering alive on Redmi/MIUI Android 13 devices.
 */
class AssistantForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var overlayManager: OverlayManager
    private lateinit var orchestrator: WaterfallOrchestrator

    override fun onCreate() {
        super.onCreate()
        overlayManager = OverlayManager(applicationContext)
        orchestrator = WaterfallOrchestrator(strategies = emptyList())
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startInForeground()
                val shown = overlayManager.show()
                isRunning = shown
                if (shown) {
                    orchestrator.start(serviceScope)
                } else {
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                orchestrator.stop()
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

            // Simulated Tier 1 (Fast model) arrival
            val fastAnswer = LlmAnswer(
                traceId = traceId,
                tier = LlmTier.FAST,
                modelLabel = "FAST-SIM",
                answerText = "Ankara (Hızlı Cevap)",
                latencyMs = LatencyTracker.markStage(traceId, "SIM_FAST_READY", "tier=FAST")
            )
            overlayManager.renderAnswer(fastAnswer)

            // Simulated Tier 2 (Accurate verifier) arrival 250ms later
            delay(250L)
            val accurateAnswer = LlmAnswer(
                traceId = traceId,
                tier = LlmTier.ACCURATE,
                modelLabel = "ACC-SIM",
                answerText = "Ankara ✓ (Doğrulandı)",
                latencyMs = LatencyTracker.endTrace(traceId, "SIM_ACCURATE_DONE", "tier=ACCURATE")
            )
            overlayManager.renderAnswer(accurateAnswer)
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
        orchestrator.stop()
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

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isTouchLocked: Boolean = false
            private set

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, AssistantForegroundService::class.java).apply {
                this.action = action
            }
            if (action == ACTION_STOP || action == ACTION_TOGGLE_TOUCH_LOCK) {
                context.startService(intent)
            } else {
                context.startForegroundService(intent)
            }
        }
    }
}
