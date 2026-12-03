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
            endpointUrl = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:streamGenerateContent?alt=sse",
            modelName = "gemini-2.5-flash-lite",
            apiKey = apiKey
        )

        fun geminiAccuratePreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.ACCURATE,
            enabled = false,
            label = "Gemini-Flash",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse",
            modelName = "gemini-2.5-flash",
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
    }
}
