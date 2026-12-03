package com.quizassistant.core.model

enum class LlmTier(val isFastMode: Boolean, val icon: String) {
    FAST(isFastMode = true, icon = "⚡"),
    ACCURATE(isFastMode = false, icon = "🎯"),
    HYDROGEN_TEXT(isFastMode = true, icon = "⚡H2"),
    HYDROGEN_VISION(isFastMode = false, icon = "🎯H2")
}

data class LlmAnswer(
    val traceId: String,
    val tier: LlmTier,
    val modelLabel: String,
    val answerText: String,
    val latencyMs: Double,
    val isPartial: Boolean = false
)
