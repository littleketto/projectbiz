package com.quizassistant.engine

import android.app.Activity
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
import com.quizassistant.capture.ocr.OcrQuestionStrategy
import com.quizassistant.capture.ocr.ScreenCaptureManager
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.LlmTier
import com.quizassistant.core.model.ParsedQuestion
import com.quizassistant.core.model.QuestionFormat
import com.quizassistant.core.model.SourceType
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import com.quizassistant.llm.LlmConfigStore
import com.quizassistant.llm.LlmModelProfile
import com.quizassistant.llm.MultiLlmRouter
import com.quizassistant.overlay.MiniTriggerHud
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
 * Persistent foreground service hosting the complete ultra-low-latency pipeline:
 *   Plan A (VPN) -> Plan B (Accessibility) -> Plan C (OCR) -> MultiLlmRouter (Fast ⚡ + Accurate 🎯) -> Overlay HUD
 */
class AssistantForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var overlayManager: OverlayManager
    private lateinit var h2HighHud: MiniTriggerHud
    private lateinit var neonHud: MiniTriggerHud
    private lateinit var screenCaptureManager: ScreenCaptureManager
    private lateinit var ocrStrategy: OcrQuestionStrategy
    private lateinit var orchestrator: WaterfallOrchestrator
    private lateinit var configStore: LlmConfigStore
    private lateinit var llmRouter: MultiLlmRouter
    private var collectorJob: Job? = null
    private var stateObserverJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        configStore = LlmConfigStore(applicationContext)
        overlayManager = OverlayManager(applicationContext)
        overlayManager.onManualTriggerClick = {
            triggerManualMainCapture()
        }

        h2HighHud = MiniTriggerHud(
            context = applicationContext,
            title = "🔥 H2-HIGH",
            buttonLabel = "🔥 SOR",
            accentColor = 0xFFD97706.toInt(),
            initialX = 24,
            initialY = 520
        ).apply {
            onTriggerClick = {
                triggerIsolatedHudCapture(
                    hud = this,
                    profileProvider = { configStore.loadHydrogenHighProfile() }
                )
            }
        }

        neonHud = MiniTriggerHud(
            context = applicationContext,
            title = "💎 NEON",
            buttonLabel = "💎 SOR",
            accentColor = 0xFF7C3AED.toInt(),
            initialX = 24,
            initialY = 690
        ).apply {
            onTriggerClick = {
                triggerIsolatedHudCapture(
                    hud = this,
                    profileProvider = { configStore.loadNeonProfile() }
                )
            }
        }

        screenCaptureManager = ScreenCaptureManager(applicationContext)
        ocrStrategy = OcrQuestionStrategy(screenCaptureManager)
        llmRouter = MultiLlmRouter(configStore)
        orchestrator = WaterfallOrchestrator(
            strategies = listOf(
                NetworkQuestionStrategy(applicationContext),
                AccessibilityQuestionStrategy(),
                ocrStrategy
            )
        )
        ensureNotificationChannel()
        observeOrchestratorOutputs()
    }

    private fun triggerManualMainCapture() {
        if (!screenCaptureManager.isProjectionReady) {
            overlayManager.updateStatus("Önce 4. Plan C izni ver!")
            return
        }
        overlayManager.clearAnswers("MANUEL • Ekran okunuyor...")
        serviceScope.launch(Dispatchers.Default) {
            val result = ocrStrategy.runOcrCycle(forceCapture = true, emitToWaterfall = false)
            if (result is CaptureResult.Success) {
                handleCapturedQuestion(result.question)
            } else {
                overlayManager.updateStatus("MANUEL • Soru metni bulunamadı")
            }
        }
    }

    private fun triggerIsolatedHudCapture(
        hud: MiniTriggerHud,
        profileProvider: () -> LlmModelProfile
    ) {
        if (!screenCaptureManager.isProjectionReady) {
            hud.setLoading("Önce 4. Plan C izni ver!")
            return
        }
        val profile = profileProvider()
        if (!profile.isUsable()) {
            hud.setLoading("API anahtarı veya model eksik!")
            return
        }
        hud.setLoading("Ekran okunuyor...")
        serviceScope.launch(Dispatchers.Default) {
            val result = ocrStrategy.runOcrCycle(forceCapture = true, emitToWaterfall = false)
            if (result is CaptureResult.Success) {
                hud.setLoading("Düşünüyor (${profile.thinkingLevel ?: "default"})...")
                llmRouter.dispatchIsolatedProfile(serviceScope, profile, result.question) { answer ->
                    hud.renderAnswer(answer)
                }
            } else {
                hud.setLoading("Soru metni bulunamadı")
            }
        }
    }

    private fun syncStandaloneHuds() {
        if (!isRunning) {
            h2HighHud.hide()
            neonHud.hide()
            return
        }
        if (configStore.loadHydrogenHighProfile().enabled) {
            h2HighHud.show()
        } else {
            h2HighHud.hide()
        }
        if (configStore.loadNeonProfile().enabled) {
            neonHud.show()
        } else {
            neonHud.hide()
        }
    }

    private fun applyCaptureMode() {
        val manual = configStore.isManualTriggerMode()
        overlayManager.setManualMode(manual)
        syncStandaloneHuds()
        if (manual) {
            orchestrator.stop()
            overlayManager.updateStatus("MANUEL • 🔍 SOR'a bas")
        } else {
            orchestrator.start(serviceScope)
        }
    }

    private fun observeOrchestratorOutputs() {
        collectorJob?.cancel()
        collectorJob = serviceScope.launch {
            orchestrator.questions.collect { question ->
                handleCapturedQuestion(question)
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

    private fun handleCapturedQuestion(question: ParsedQuestion) {
        val totalMs = LatencyTracker.markStage(
            question.traceId,
            "ORCH_DISPATCH",
            "src=${question.source.label}"
        )

        if (llmRouter.hasAnyUsableMainProfile()) {
            overlayManager.clearAnswers("${question.source.label} • LLM Soruluyor...")
            llmRouter.dispatchQuestion(serviceScope, question) { llmAnswer ->
                overlayManager.renderAnswer(llmAnswer)
            }
        } else {
            // Fallback preview mode when no LLM API key is configured yet
            val preview = if (question.options.isEmpty()) {
                "[${question.format.name}] ${question.questionText}"
            } else {
                "${question.questionText} (${question.options.size} şık)"
            }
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
                    modelLabel = "LLM",
                    answerText = "API anahtarı girilmedi (Önizleme modu)",
                    latencyMs = totalMs
                )
            )
            LatencyTracker.endTrace(question.traceId, "CAPTURE_E2E", "preview_only=true")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startInForeground(includeMediaProjection = screenCaptureManager.isProjectionReady)
                val targetPkg = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
                AccessibilityCaptureBus.targetPackageName = targetPkg
                val shown = overlayManager.show()
                isRunning = shown
                if (shown) {
                    llmRouter.warmActiveConnections()
                    applyCaptureMode()
                } else {
                    stopSelf()
                }
            }

            ACTION_SYNC_MANUAL_MODE -> {
                if (overlayManager.isShowing) {
                    applyCaptureMode()
                }
            }

            ACTION_WARM_LLM -> {
                llmRouter.warmActiveConnections()
                overlayManager.updateStatus("LLM Bağlantısı Isıtıldı (Keep-Alive)")
            }

            ACTION_TEST_LIVE_LLM -> {
                if (!overlayManager.isShowing) {
                    startInForeground(includeMediaProjection = screenCaptureManager.isProjectionReady)
                    isRunning = overlayManager.show()
                }
                val openEnded = intent.getBooleanExtra(EXTRA_OPEN_ENDED, false)
                val traceId = LatencyTracker.startTrace(if (openEnded) "LIVE_LLM_OPEN" else "LIVE_LLM_MCQ")
                val sampleQuestion = if (openEnded) {
                    ParsedQuestion(
                        traceId = traceId,
                        rawText = "Türkiye Cumhuriyeti hangi yılda ilan edildi?",
                        questionText = "Türkiye Cumhuriyeti hangi yılda ilan edildi?",
                        options = emptyList(),
                        format = QuestionFormat.NUMERIC,
                        source = SourceType.SIMULATED
                    )
                } else {
                    ParsedQuestion(
                        traceId = traceId,
                        rawText = "Güneş sistemindeki en büyük gezegen hangisidir?",
                        questionText = "Güneş sistemindeki en büyük gezegen hangisidir?",
                        options = listOf("Mars", "Jüpiter", "Satürn", "Venüs"),
                        format = QuestionFormat.MULTIPLE_CHOICE,
                        source = SourceType.SIMULATED
                    )
                }
                handleCapturedQuestion(sampleQuestion)
            }

            ACTION_INIT_MEDIA_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_PROJECTION_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val resultData = intent.getParcelableExtra<Intent>(EXTRA_PROJECTION_DATA)
                startInForeground(includeMediaProjection = true)
                if (!overlayManager.isShowing) {
                    isRunning = overlayManager.show()
                }
                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    val ok = screenCaptureManager.startProjection(resultCode, resultData)
                    isOcrProjectionReady = ok
                    if (ok) {
                        overlayManager.updateStatus("Plan C (OCR) Hazır")
                        llmRouter.warmActiveConnections()
                        applyCaptureMode()
                    }
                }
            }

            ACTION_TEST_PLAN_C_OCR -> {
                serviceScope.launch(Dispatchers.Default) {
                    val result = ocrStrategy.runOcrCycle(forceCapture = true)
                    if (result is CaptureResult.Success) {
                        handleCapturedQuestion(result.question)
                    } else {
                        overlayManager.updateStatus("Plan C OCR: Metin bulunamadı")
                    }
                }
            }

            ACTION_START_VPN_MONITOR -> {
                startInForeground(includeMediaProjection = screenCaptureManager.isProjectionReady)
                if (!overlayManager.isShowing) {
                    isRunning = overlayManager.show()
                }
                val targetPkg = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
                AccessibilityCaptureBus.targetPackageName = targetPkg
                LocalVpnService.start(applicationContext, targetPkg)
                llmRouter.warmActiveConnections()
                serviceScope.launch {
                    delay(200L)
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
                llmRouter.cancelActive()
                orchestrator.stop()
                LocalVpnService.stop(applicationContext)
                screenCaptureManager.stopProjection()
                isOcrProjectionReady = false
                h2HighHud.hide()
                neonHud.hide()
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
            startInForeground(includeMediaProjection = screenCaptureManager.isProjectionReady)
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

    private fun startInForeground(includeMediaProjection: Boolean) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val types = if (includeMediaProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, types)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && includeMediaProjection) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        Log.i(LogTags.OVERLAY, "AssistantForegroundService running (mediaProjection=$includeMediaProjection).")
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
        llmRouter.cancelActive()
        collectorJob?.cancel()
        stateObserverJob?.cancel()
        orchestrator.stop()
        ocrStrategy.release()
        screenCaptureManager.stopProjection()
        isOcrProjectionReady = false
        LocalVpnService.stop(applicationContext)
        h2HighHud.hide()
        neonHud.hide()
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
        const val ACTION_INIT_MEDIA_PROJECTION = "com.quizassistant.action.INIT_MEDIA_PROJECTION"
        const val ACTION_TEST_PLAN_C_OCR = "com.quizassistant.action.TEST_PLAN_C_OCR"
        const val ACTION_WARM_LLM = "com.quizassistant.action.WARM_LLM"
        const val ACTION_TEST_LIVE_LLM = "com.quizassistant.action.TEST_LIVE_LLM"
        const val ACTION_SYNC_MANUAL_MODE = "com.quizassistant.action.SYNC_MANUAL_MODE"

        const val EXTRA_TARGET_PACKAGE = "extra_target_package"
        const val EXTRA_PROJECTION_CODE = "extra_projection_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"
        const val EXTRA_OPEN_ENDED = "extra_open_ended"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isTouchLocked: Boolean = false
            private set

        @Volatile
        var isOcrProjectionReady: Boolean = false
            private set

        fun sendAction(
            context: Context,
            action: String,
            targetPackage: String = "",
            openEnded: Boolean = false
        ) {
            val intent = Intent(context, AssistantForegroundService::class.java).apply {
                this.action = action
                if (targetPackage.isNotBlank()) {
                    putExtra(EXTRA_TARGET_PACKAGE, targetPackage)
                }
                if (openEnded) {
                    putExtra(EXTRA_OPEN_ENDED, true)
                }
            }
            val backgroundSafe = action == ACTION_STOP ||
                action == ACTION_TOGGLE_TOUCH_LOCK ||
                action == ACTION_STOP_VPN_MONITOR ||
                action == ACTION_TEST_PLAN_A_JSON ||
                action == ACTION_TEST_PLAN_A_OPEN_ENDED ||
                action == ACTION_TEST_PLAN_A_TLS ||
                action == ACTION_TEST_PLAN_C_OCR ||
                action == ACTION_WARM_LLM ||
                action == ACTION_SYNC_MANUAL_MODE

            if (backgroundSafe) {
                context.startService(intent)
            } else {
                context.startForegroundService(intent)
            }
        }

        fun sendMediaProjectionToken(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, AssistantForegroundService::class.java).apply {
                action = ACTION_INIT_MEDIA_PROJECTION
                putExtra(EXTRA_PROJECTION_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
            }
            context.startForegroundService(intent)
        }
    }
}
