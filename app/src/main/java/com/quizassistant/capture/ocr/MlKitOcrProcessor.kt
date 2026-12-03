package com.quizassistant.capture.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.quizassistant.core.model.ParsedQuestion
import com.quizassistant.core.model.QuestionFormat
import com.quizassistant.core.model.SourceType
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device ML Kit Latin/Turkish OCR processor.
 * Converts a cropped ROI Bitmap into a format-agnostic [ParsedQuestion].
 */
class MlKitOcrProcessor {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val timerRegex = Regex("^\\d{1,2}(:\\d{2})?\\s*(sn|s)?$", RegexOption.IGNORE_CASE)
    private val hudMarkerRegex = Regex("^(⚡|🎯|Aktif:|HAZIR|KİLİTLİ|AÇIK|VPN→|A11Y→).*")

    suspend fun recognizeQuestion(bitmap: Bitmap, traceId: String): ParsedQuestion? {
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val visionText = suspendCancellableCoroutine<Text> { cont ->
            recognizer.process(inputImage)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener { error ->
                    if (cont.isActive) cont.resumeWithException(error)
                }
        }

        val blocks = visionText.textBlocks
            .sortedBy { it.boundingBox?.top ?: Int.MAX_VALUE }
            .mapNotNull { block ->
                val cleaned = block.text.trim().replace(Regex("\\s+"), " ")
                if (cleaned.length < 2 || timerRegex.matches(cleaned) || hudMarkerRegex.matches(cleaned)) {
                    null
                } else {
                    BlockEntry(cleaned, block.boundingBox?.top ?: 0)
                }
            }
            .distinctBy { it.text }

        if (blocks.isEmpty()) return null

        val questionBlock = blocks.firstOrNull { it.text.contains('?') && it.text.length >= 6 }
            ?: blocks.maxByOrNull { if (it.text.contains(' ')) it.text.length else 0 }
                ?.takeIf { it.text.length >= 12 && it.text.contains(' ') }
            ?: return null

        val options = blocks
            .filter { it.text != questionBlock.text && it.topY >= questionBlock.topY }
            .filter { it.text.length in 1..65 }
            .map { it.text }
            .take(6)

        val format = inferFormat(questionBlock.text, options)
        val rawCombined = if (options.isEmpty()) {
            questionBlock.text
        } else {
            "${questionBlock.text} | ${options.joinToString(" / ")}"
        }

        return ParsedQuestion(
            traceId = traceId,
            rawText = rawCombined,
            questionText = questionBlock.text,
            options = options,
            format = format,
            source = SourceType.PLAN_C_OCR
        )
    }

    fun close() {
        recognizer.close()
    }

    private fun inferFormat(questionText: String, options: List<String>): QuestionFormat {
        if (options.size == 2) {
            val joined = options.joinToString(" ").lowercase()
            if (joined.contains("doğru") || joined.contains("yanlış") ||
                joined.contains("true") || joined.contains("false")
            ) {
                return QuestionFormat.TRUE_FALSE
            }
        }
        if (options.size >= 2) return QuestionFormat.MULTIPLE_CHOICE

        val lower = questionText.lowercase()
        if (lower.contains("kaç") || lower.contains("hangi yıl") || lower.contains("how many")) {
            return QuestionFormat.NUMERIC
        }
        return QuestionFormat.OPEN_ENDED
    }

    private data class BlockEntry(val text: String, val topY: Int)
}
