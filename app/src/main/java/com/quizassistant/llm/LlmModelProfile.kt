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
    val thinkingLevel: String? = null,
    val maxTokens: Int = 64,
    val temperature: Double = 0.0
) {
    fun isUsable(): Boolean = enabled && endpointUrl.isNotBlank() && modelName.isNotBlank() && apiKey.isNotBlank()

    companion object {
        private const val GEMINI_MODELS_ROOT = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val GROQ_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"

        fun groqFastPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.FAST,
            enabled = true,
            label = "Groq-8B",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            endpointUrl = GROQ_ENDPOINT,
            modelName = "llama-3.1-8b-instant",
            apiKey = apiKey,
            sendImage = false,
            thinkingLevel = null,
            maxTokens = 32
        )

        fun geminiFastPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.FAST,
            enabled = true,
            label = "Gemini-Lite",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = GEMINI_MODELS_ROOT,
            modelName = "gemini-3.5-flash-lite",
            apiKey = apiKey,
            sendImage = false,
            thinkingLevel = "minimal",
            maxTokens = 32
        )

        fun geminiAccuratePreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.ACCURATE,
            enabled = false,
            label = "Gemini-Flash",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = GEMINI_MODELS_ROOT,
            modelName = "gemini-3.8-flash",
            apiKey = apiKey,
            sendImage = true,
            thinkingLevel = "low",
            maxTokens = 640
        )

        fun groqAccuratePreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.ACCURATE,
            enabled = false,
            label = "Groq-70B",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            endpointUrl = GROQ_ENDPOINT,
            modelName = "llama-3.3-70b-versatile",
            apiKey = apiKey,
            sendImage = false,
            thinkingLevel = null,
            maxTokens = 48
        )

        fun openAiAccuratePreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.ACCURATE,
            enabled = false,
            label = "GPT-4o-mini",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            endpointUrl = "https://api.openai.com/v1/chat/completions",
            modelName = "gpt-4o-mini",
            apiKey = apiKey,
            sendImage = true,
            thinkingLevel = null,
            maxTokens = 48
        )

        fun groq70bSlotPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.GROQ_70B,
            enabled = false,
            label = "Groq-70B",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            endpointUrl = GROQ_ENDPOINT,
            modelName = "llama-3.3-70b-versatile",
            apiKey = apiKey,
            sendImage = false,
            thinkingLevel = null,
            maxTokens = 48
        )

        fun hydrogenTextPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.HYDROGEN_TEXT,
            enabled = true,
            label = "H2-Text",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = GEMINI_MODELS_ROOT,
            modelName = "gemini-4-hydrogen",
            apiKey = apiKey,
            sendImage = false,
            thinkingLevel = "low",
            maxTokens = 512
        )

        fun hydrogenVisionLowPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.HYDROGEN_VISION_LOW,
            enabled = true,
            label = "H2-V-Low",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = GEMINI_MODELS_ROOT,
            modelName = "gemini-4-hydrogen",
            apiKey = apiKey,
            sendImage = true,
            thinkingLevel = "low",
            maxTokens = 512
        )

        fun hydrogenVisionPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.HYDROGEN_VISION,
            enabled = true,
            label = "H2-V-Med",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = GEMINI_MODELS_ROOT,
            modelName = "gemini-4-hydrogen",
            apiKey = apiKey,
            sendImage = true,
            thinkingLevel = "medium",
            maxTokens = 768
        )

        fun hydrogenHighPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.HYDROGEN_HIGH,
            enabled = false,
            label = "H2-HIGH",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = GEMINI_MODELS_ROOT,
            modelName = "gemini-4-hydrogen",
            apiKey = apiKey,
            sendImage = true,
            thinkingLevel = "high",
            maxTokens = 2048
        )

        fun geminiNeonPreset(apiKey: String = ""): LlmModelProfile = LlmModelProfile(
            tier = LlmTier.GEMINI_NEON,
            enabled = false,
            label = "NEON",
            protocol = ApiProtocol.GEMINI_NATIVE,
            endpointUrl = GEMINI_MODELS_ROOT,
            modelName = "gemini-4-neon",
            apiKey = apiKey,
            sendImage = true,
            thinkingLevel = "high",
            maxTokens = 2048
        )
    }
}
