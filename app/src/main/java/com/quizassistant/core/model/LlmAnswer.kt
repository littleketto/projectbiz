package com.quizassistant.core.model

enum class LlmTier {
    FAST,
    ACCURATE
}

data class LlmAnswer(
    val traceId: String,
    val tier: LlmTier,
    val modelLabel: String,
    val answerText: String,
    val latencyMs: Double,
    val isPartial: Boolean = false
)
