package com.quizassistant.capture.ocr

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.SourceType
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import com.quizassistant.engine.QuestionSourceStrategy
import com.quizassistant.ui.SetupActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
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

    suspend fun runOcrCycle(
        forceCapture: Boolean,
        emitToWaterfall: Boolean = true
    ): CaptureResult? {
        if (!captureManager.isProjectionReady) return null
        // Pause background OCR while user is on our own SetupActivity to avoid wasted API calls
        if (!forceCapture && SetupActivity.isForeground) return null

        val startNanos = SystemClock.elapsedRealtimeNanos()
        val bitmap = captureManager.captureLatestRoiBitmap(forceCapture = forceCapture) ?: return null

        val traceId = LatencyTracker.startTrace(if (forceCapture) "PLAN_C_MANUAL" else "PLAN_C_FRAME_DIFF")
        val cropMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0
        LatencyTracker.markStage(traceId, "OCR_ROI_CROP", String.format(Locale.US, "crop=%.2fms", cropMs))

        return try {
            val question = ocrProcessor.recognizeQuestion(bitmap, traceId)
            val totalOcrMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0

            if (question != null) {
                val base64Jpeg = encodeThumbnailJpeg(bitmap)
                val enrichedQuestion = question.copy(imageBase64Jpeg = base64Jpeg)
                LatencyTracker.markStage(
                    traceId,
                    "PLAN_C_OCR_HIT",
                    String.format(
                        Locale.US,
                        "format=%s opts=%d imgKB=%d ocr=%.2fms",
                        enrichedQuestion.format.name,
                        enrichedQuestion.options.size,
                        (base64Jpeg.length * 3 / 4) / 1024,
                        totalOcrMs
                    )
                )
                val success = CaptureResult.Success(question = enrichedQuestion, captureDurationMs = totalOcrMs)
                if (emitToWaterfall) {
                    _results.tryEmit(success)
                }
                success
            } else {
                LatencyTracker.endTrace(traceId, "PLAN_C_NO_TEXT", String.format(Locale.US, "ocr=%.2fms", totalOcrMs))
                null
            }
        } catch (e: Exception) {
            Log.e(LogTags.OCR, "ML Kit OCR failed", e)
            val err = CaptureResult.Error(SourceType.PLAN_C_OCR, e)
            if (emitToWaterfall) {
                _results.tryEmit(err)
            }
            err
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Downscales the cropped ROI to max width 384px and JPEG quality 65 (~15-25 KB)
     * in <8ms so Multimodal LLMs (Gemini / GPT-4o) can solve image-based trivia questions.
     */
    private fun encodeThumbnailJpeg(source: Bitmap): String {
        val maxW = 384
        val scaled = if (source.width > maxW) {
            val scale = maxW.toFloat() / source.width.toFloat()
            val targetH = (source.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, maxW, targetH, true)
        } else {
            source
        }

        val baos = ByteArrayOutputStream(24_576)
        scaled.compress(Bitmap.CompressFormat.JPEG, 65, baos)
        if (scaled !== source) {
            scaled.recycle()
        }
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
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
        private const val POLL_INTERVAL_MS = 500L
    }
}
