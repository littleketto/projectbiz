package com.quizassistant.core.model

import android.os.SystemClock

enum class SourceType(val label: String) {
    PLAN_A_VPN("VPN"),
    PLAN_B_ACCESSIBILITY("A11Y"),
    PLAN_C_OCR("OCR"),
    SIMULATED("TEST")
}

enum class QuestionFormat {
    MULTIPLE_CHOICE,
    TRUE_FALSE,
    OPEN_ENDED,
    NUMERIC,
    UNKNOWN
}

/**
 * Format-agnostic question payload supporting MCQ, open-ended, true/false,
 * numeric estimation, and puzzle/word trivia.
 */
data class ParsedQuestion(
    val traceId: String,
    val rawText: String,
    val questionText: String,
    val options: List<String> = emptyList(),
    val format: QuestionFormat = QuestionFormat.UNKNOWN,
    val source: SourceType,
    val imageBase64Jpeg: String? = null,
    val capturedAtNanos: Long = SystemClock.elapsedRealtimeNanos()
)
