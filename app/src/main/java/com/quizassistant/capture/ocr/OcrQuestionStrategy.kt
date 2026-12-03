package com.quizassistant.capture.ocr

import android.os.SystemClock
import android.util.Log
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.SourceType
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import com.quizassistant.engine.QuestionSourceStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Plan C Strategy implementation (Priority 3 - MediaProjection + On-Device ML Kit OCR).
 * Activated automatically when Plan A (VPN) and Plan B (Accessibility) cannot read text
 * (e.g., Unity/Canvas/WebGL games).
 */
class OcrQuestionStrategy(
    private val captureManager: ScreenCaptureManager,
    private val ocrProcessor: MlKitOcrProcessor = MlKitOcrProcessor()
) : QuestionSourceStrategy {

    override val priority: Int = 3
    override val sourceType: SourceType = SourceType.PLAN_C_OCR

    private val _results = MutableSharedFlow<CaptureResult>(extraBufferCapacity = 8)
    private var pollingJob: Job? = null

    override suspend fun isReady(): Boolean = captureManager.isProjectionReady

    override fun observe(scope: CoroutineScope): Flow<CaptureResult> {
        stop()
        captureManager.resetDiffState()

        pollingJob = scope.launch(Dispatchers.Default) {
            Log.i(LogTags.OCR, "Plan C OCR loop started (interval=${POLL_INTERVAL_MS}ms).")
            var firstFrame = true
            while (isActive && captureManager.isProjectionReady) {
                runOcrCycle(forceCapture = firstFrame)
                firstFrame = false
                delay(POLL_INTERVAL_MS)
            }
        }
        return _results.asSharedFlow()
    }

    suspend fun runOcrCycle(forceCapture: Boolean): CaptureResult? {
        if (!captureManager.isProjectionReady) return null

        val startNanos = SystemClock.elapsedRealtimeNanos()
        val bitmap = captureManager.captureLatestRoiBitmap(forceCapture = forceCapture) ?: return null

        val traceId = LatencyTracker.startTrace(if (forceCapture) "PLAN_C_MANUAL" else "PLAN_C_FRAME_DIFF")
        val cropMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0
        LatencyTracker.markStage(traceId, "OCR_ROI_CROP", String.format(Locale.US, "crop=%.2fms", cropMs))

        return try {
            val question = ocrProcessor.recognizeQuestion(bitmap, traceId)
            val totalOcrMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0

            if (question != null) {
                LatencyTracker.markStage(
                    traceId,
                    "PLAN_C_OCR_HIT",
                    String.format(
                        Locale.US,
                        "format=%s opts=%d ocr=%.2fms",
                        question.format.name,
                        question.options.size,
                        totalOcrMs
                    )
                )
                val success = CaptureResult.Success(question = question, captureDurationMs = totalOcrMs)
                _results.tryEmit(success)
                success
            } else {
                LatencyTracker.endTrace(traceId, "PLAN_C_NO_TEXT", String.format(Locale.US, "ocr=%.2fms", totalOcrMs))
                null
            }
        } catch (e: Exception) {
            Log.e(LogTags.OCR, "ML Kit OCR failed", e)
            val err = CaptureResult.Error(SourceType.PLAN_C_OCR, e)
            _results.tryEmit(err)
            err
        } finally {
            bitmap.recycle()
        }
    }

    override fun stop() {
        pollingJob?.cancel()
        pollingJob = null
    }

    fun release() {
        stop()
        ocrProcessor.close()
    }

    companion object {
        private const val POLL_INTERVAL_MS = 350L
    }
}
