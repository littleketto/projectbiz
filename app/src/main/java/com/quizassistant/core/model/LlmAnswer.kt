package com.quizassistant.core.model

enum class LlmTier(
    val isFastMode: Boolean,
    val isMainHud: Boolean,
    val icon: String
) {
    FAST(isFastMode = true, isMainHud = true, icon = "⚡"),
    ACCURATE(isFastMode = false, isMainHud = true, icon = "🎯"),
    GROQ_70B(isFastMode = true, isMainHud = true, icon = "⚡G70"),
    HYDROGEN_TEXT(isFastMode = true, isMainHud = true, icon = "⚡H2"),
    HYDROGEN_VISION_LOW(isFastMode = false, isMainHud = true, icon = "🎯H2-L"),
    HYDROGEN_VISION(isFastMode = false, isMainHud = true, icon = "🎯H2-M"),

    // Standalone independent HUDs (never auto-triggered, never cross-trigger)
    HYDROGEN_HIGH(isFastMode = false, isMainHud = false, icon = "🔥H2"),
    GEMINI_NEON(isFastMode = false, isMainHud = false, icon = "💎NEON")
}

data class LlmAnswer(
    val traceId: String,
    val tier: LlmTier,
    val modelLabel: String,
    val answerText: String,
    val latencyMs: Double,
    val isPartial: Boolean = false
)
