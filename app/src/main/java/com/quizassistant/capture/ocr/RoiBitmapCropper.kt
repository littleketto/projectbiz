package com.quizassistant.capture.ocr

import android.graphics.Bitmap
import android.media.Image
import kotlin.math.abs

/**
 * Converts [Image] from [android.media.ImageReader] into a cropped ROI [Bitmap]
 * (excluding status/nav bars) and performs a sub-millisecond sampled pixel diff
 * to skip ML Kit OCR when the screen has not changed.
 */
class RoiBitmapCropper(
    private val topFraction: Float = 0.12f,
    private val bottomFraction: Float = 0.88f,
    private val diffThreshold: Int = 14
) {
    private var lastSignature: IntArray? = null

    fun extractRoiBitmapIfChanged(image: Image, forceCapture: Boolean = false): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val rowPadding = rowStride - pixelStride * width

        val fullBitmap = Bitmap.createBitmap(
            width + rowPadding / pixelStride,
            height,
            Bitmap.Config.ARGB_8888
        )
        fullBitmap.copyPixelsFromBuffer(buffer)

        val roiTop = (height * topFraction).toInt().coerceIn(0, height - 1)
        val roiHeight = ((height * (bottomFraction - topFraction)).toInt()).coerceIn(1, height - roiTop)

        val cropped = Bitmap.createBitmap(fullBitmap, 0, roiTop, width, roiHeight)
        if (cropped !== fullBitmap) {
            fullBitmap.recycle()
        }

        val signature = computeSampleSignature(cropped)
        if (!forceCapture && !hasMeaningfulChange(signature)) {
            cropped.recycle()
            return null
        }
        lastSignature = signature
        return cropped
    }

    fun resetDiffState() {
        lastSignature = null
    }

    /**
     * Samples an 8x8 grid (64 pixels) of approximate luma values in <0.15ms.
     */
    private fun computeSampleSignature(bitmap: Bitmap): IntArray {
        val sig = IntArray(64)
        val w = bitmap.width
        val h = bitmap.height
        var idx = 0
        for (gy in 0 until 8) {
            val y = ((gy + 0.5f) * h / 8f).toInt().coerceIn(0, h - 1)
            for (gx in 0 until 8) {
                val x = ((gx + 0.5f) * w / 8f).toInt().coerceIn(0, w - 1)
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                sig[idx++] = (r * 3 + g * 6 + b) / 10
            }
        }
        return sig
    }

    private fun hasMeaningfulChange(current: IntArray): Boolean {
        val prev = lastSignature ?: return true
        var totalDiff = 0
        for (i in current.indices) {
            totalDiff += abs(current[i] - prev[i])
        }
        val avgDiff = totalDiff / current.size
        return avgDiff >= diffThreshold
    }
}
