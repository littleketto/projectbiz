package com.quizassistant.capture.ocr

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.quizassistant.core.telemetry.LogTags

/**
 * Manages [MediaProjection] + [VirtualDisplay] + [ImageReader] for Plan C (OCR).
 * Downscales capture resolution by 0.5x at the GPU compositor level to cut memory
 * bandwidth by 4x and accelerate on-device ML Kit OCR.
 */
class ScreenCaptureManager(private val context: Context) {

    private val projectionManager =
        context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    private val cropper = RoiBitmapCropper()

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    @Volatile
    var isProjectionReady: Boolean = false
        private set

    fun startProjection(resultCode: Int, resultData: Intent): Boolean {
        stopProjection()

        val projection = try {
            projectionManager.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            Log.e(LogTags.OCR, "Failed to obtain MediaProjection", e)
            return false
        } ?: return false

        val metrics = DisplayMetrics()
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)

        val captureWidth = (metrics.widthPixels / 2).coerceAtLeast(360)
        val captureHeight = (metrics.heightPixels / 2).coerceAtLeast(640)
        val densityDpi = (metrics.densityDpi / 2).coerceAtLeast(160)

        val thread = HandlerThread("QuizOcrCapture").apply { start() }
        val handler = Handler(thread.looper)

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                Log.w(LogTags.OCR, "MediaProjection stopped by system/user.")
                stopProjection()
            }
        }, handler)

        val reader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        val display = projection.createVirtualDisplay(
            "QuizAssistant-PlanC",
            captureWidth,
            captureHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        mediaProjection = projection
        imageReader = reader
        virtualDisplay = display
        captureThread = thread
        captureHandler = handler
        cropper.resetDiffState()
        isProjectionReady = true

        Log.i(LogTags.OCR, "MediaProjection active (${captureWidth}x${captureHeight} @ ${densityDpi}dpi)")
        return true
    }

    fun captureLatestRoiBitmap(forceCapture: Boolean = false): Bitmap? {
        val reader = imageReader ?: return null
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            Log.w(LogTags.OCR, "acquireLatestImage failed: ${e.message}")
            null
        } ?: return null

        return try {
            cropper.extractRoiBitmapIfChanged(image, forceCapture = forceCapture)
        } catch (e: Exception) {
            Log.e(LogTags.OCR, "ROI crop failed", e)
            null
        } finally {
            image.close()
        }
    }

    fun resetDiffState() {
        cropper.resetDiffState()
    }

    fun stopProjection() {
        isProjectionReady = false
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        } finally {
            virtualDisplay = null
        }

        try {
            imageReader?.close()
        } catch (_: Exception) {
        } finally {
            imageReader = null
        }

        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        } finally {
            mediaProjection = null
        }

        try {
            captureThread?.quitSafely()
        } catch (_: Exception) {
        } finally {
            captureThread = null
            captureHandler = null
        }
    }
}
