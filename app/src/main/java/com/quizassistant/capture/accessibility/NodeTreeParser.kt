package com.quizassistant.capture.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.quizassistant.core.model.ParsedQuestion
import com.quizassistant.core.model.QuestionFormat
import com.quizassistant.core.model.SourceType

/**
 * Single-pass iterative DFS parser over [AccessibilityNodeInfo].
 * - Extracts format-agnostic trivia questions (MCQ, True/False, Open-ended, Numeric).
 * - Detects Unity/Canvas/SurfaceView games with unreadable text trees for immediate Plan C fallback.
 * - Strictly read-only: never invokes performAction or gestures.
 */
object NodeTreeParser {

    private data class TextBlock(
        val text: String,
        val topY: Int,
        val isClickable: Boolean
    )

    sealed interface ParseOutcome {
        data class QuestionFound(val question: ParsedQuestion) : ParseOutcome
        data class FallbackToOcr(val isCanvasDetected: Boolean, val nodeCount: Int) : ParseOutcome
        data object Ignored : ParseOutcome
    }

    private val ignoredNoise = setOf(
        "geri", "ileri", "tamam", "iptal", "kapat", "ayarlar", "paylaş", "devam",
        "back", "next", "ok", "cancel", "close", "settings", "share", "continue"
    )

    private val timerRegex = Regex("^\\d{1,2}(:\\d{2})?\\s*(sn|s)?$", RegexOption.IGNORE_CASE)
    private val pureNumberRegex = Regex("^[\\d.,+%]+$")
    private val urlRegex = Regex("^(https?://|www\\.|[a-z0-9-]+\\.(com|org|net|tr|io)/).*", RegexOption.IGNORE_CASE)

    fun parse(root: AccessibilityNodeInfo?, traceId: String): ParseOutcome {
        if (root == null) return ParseOutcome.FallbackToOcr(isCanvasDetected = false, nodeCount = 0)

        val queue = ArrayDeque<AccessibilityNodeInfo>(64)
        queue.add(root)

        val textBlocks = ArrayList<TextBlock>(24)
        val rect = Rect()
        var visitedNodes = 0
        var hasCanvasSurface = false

        while (queue.isNotEmpty() && visitedNodes < 300) {
            val node = queue.removeFirst()
            visitedNodes++

            val className = node.className?.toString().orEmpty()
            if (className.contains("SurfaceView", ignoreCase = true) ||
                className.contains("GLSurfaceView", ignoreCase = true) ||
                className.contains("UnityPlayer", ignoreCase = true) ||
                className.contains("TextureView", ignoreCase = true)
            ) {
                hasCanvasSurface = true
            }

            if (node.isVisibleToUser) {
                val raw = (node.text ?: node.contentDescription)?.toString()?.trim()
                if (!raw.isNullOrBlank() && raw.length >= 2) {
                    val lower = raw.lowercase()
                    if (lower !in ignoredNoise && !timerRegex.matches(raw) && !urlRegex.matches(raw)) {
                        node.getBoundsInScreen(rect)
                        textBlocks.add(
                            TextBlock(
                                text = raw.replace(Regex("\\s+"), " "),
                                topY = rect.top,
                                isClickable = node.isClickable
                            )
                        )
                    }
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    queue.addLast(child)
                }
            }
        }

        // Deduplicate identical text lines while preserving top-to-bottom visual order
        val ordered = textBlocks
            .sortedBy { it.topY }
            .distinctBy { it.text }

        // If a game surface is present and there is no readable question text, fall back to Plan C (OCR)
        val totalChars = ordered.sumOf { it.text.length }
        if (ordered.isEmpty() || (hasCanvasSurface && totalChars < 16)) {
            return ParseOutcome.FallbackToOcr(isCanvasDetected = hasCanvasSurface, nodeCount = visitedNodes)
        }

        // Identify the primary question block:
        // Prefer a block containing '?' or the longest multi-word sentence (>= 15 chars)
        val questionBlock = ordered.firstOrNull { it.text.contains('?') && it.text.length >= 6 }
            ?: ordered.maxByOrNull { if (it.text.contains(' ')) it.text.length else 0 }
                ?.takeIf { it.text.length >= 15 && it.text.contains(' ') }
            ?: return if (hasCanvasSurface) {
                ParseOutcome.FallbackToOcr(isCanvasDetected = true, nodeCount = visitedNodes)
            } else {
                ParseOutcome.Ignored
            }

        // Collect candidate options appearing visually below the question
        val options = ordered
            .filter { it.text != questionBlock.text && it.topY >= questionBlock.topY }
            .filter { it.text.length in 1..65 && !pureNumberRegex.matches(it.text) || it.isClickable }
            .map { it.text }
            .take(6)

        val format = inferFormat(questionBlock.text, options)
        val rawCombined = if (options.isEmpty()) {
            questionBlock.text
        } else {
            "${questionBlock.text} | ${options.joinToString(" / ")}"
        }

        return ParseOutcome.QuestionFound(
            ParsedQuestion(
                traceId = traceId,
                rawText = rawCombined,
                questionText = questionBlock.text,
                options = options,
                format = format,
                source = SourceType.PLAN_B_ACCESSIBILITY
            )
        )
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
}
