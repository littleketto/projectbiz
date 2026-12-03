package com.quizassistant.llm

import com.quizassistant.core.model.LlmTier

enum class ApiProtocol {
    OPENAI_COMPATIBLE,
    GEMINI_NATIVE
}

data class LlmModelProfile(
    val tier: LlmTier,
    val enabled: Boolean,
    val label: String,
    val protocol: ApiProtocol,
    val endpointUrl: String,
    val modelName: String,
    val apiKey: String,
    val sendImage: Boolean = !tier.isFastMode,
    val maxTokens: Int = 32,
    val temperature: Double = 0.0
) {
    fun isUsable(): Boolean = enabled && endpointUrl.isNotBlank() && modelName.isNotBlank() && apiKey.isNotBlank()

    companion object {
        fun groqFastPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.FAST,
            enabled = true,
            label = "Groq-8B",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
            modelName = "llama-3.1-8b-instant",
            apiKey = apiKey
        )

        fun geminiFastPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.FAST,
            enabled = true,
            label = "Gemini-Lite",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = "https://generativelanguage.googleapis.com/v1beta/models",
            modelName = "gemini-3.5-flash-lite",
            apiKey = apiKey
        )

        fun geminiAccuratePreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.ACCURATE,
            enabled = false,
            label = "Gemini-Flash",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = "https://generativelanguage.googleapis.com/v1beta/models",
            modelName = "gemini-3.8-flash",
            apiKey = apiKey
        )

        fun groqAccuratePreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.ACCURATE,
            enabled = false,
            label = "Groq-70B",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
            modelName = "llama-3.3-70b-versatile",
            apiKey = apiKey
        )

        fun openAiAccuratePreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.ACCURATE,
            enabled = false,
            label = "GPT-4o-mini",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            endpointUrl = "https://api.openai.com/v1/chat/completions",
            modelName = "gpt-4o-mini",
            apiKey = apiKey
        )

        fun hydrogenTextPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.HYDROGEN_TEXT,
            enabled = true,
            label = "H2-Text",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = "https://generativelanguage.googleapis.com/v1beta/models",
            modelName = "gemini-4-hydrogen",
            apiKey = apiKey,
            sendImage = false
        )

        fun hydrogenVisionPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.HYDROGEN_VISION,
            enabled = true,
            label = "H2-Vision",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = "https://generativelanguage.googleapis.com/v1beta/models",
            modelName = "gemini-4-hydrogen",
            apiKey = apiKey,
            sendImage = true
        )
    }
}
