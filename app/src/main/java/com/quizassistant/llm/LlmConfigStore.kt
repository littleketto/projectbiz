package com.quizassistant.llm

import android.content.Context
import com.quizassistant.core.model.LlmTier

/**
 * Stores Tier 1 (Fast) and Tier 2 (Accurate) LLM profiles locally on device.
 * API keys stay strictly on-device and are never committed to Git.
 */
class LlmConfigStore(context: Context) {

    private val prefs = context.getSharedPreferences("quiz_llm_profiles", Context.MODE_PRIVATE)

    fun loadFastProfile(): LlmModelProfile {
        val def = LlmModelProfile.groqFastPreset()
        return loadProfile("fast", LlmTier.FAST, def)
    }

    fun loadAccurateProfile(): LlmModelProfile {
        val def = LlmModelProfile.geminiAccuratePreset()
        return loadProfile("accurate", LlmTier.ACCURATE, def)
    }

    fun saveProfile(profile: LlmModelProfile) {
        val prefix = if (profile.tier == LlmTier.FAST) "fast" else "accurate"
        prefs.edit()
            .putBoolean("${prefix}_enabled", profile.enabled)
            .putString("${prefix}_label", profile.label)
            .putString("${prefix}_protocol", profile.protocol.name)
            .putString("${prefix}_endpoint", profile.endpointUrl.trim())
            .putString("${prefix}_model", profile.modelName.trim())
            .putString("${prefix}_key", profile.apiKey.trim())
            .putBoolean("${prefix}_send_image", profile.sendImage)
            .apply()
    }

    private fun loadProfile(prefix: String, tier: LlmTier, fallback: LlmModelProfile): LlmModelProfile {
        val protocolName = prefs.getString("${prefix}_protocol", fallback.protocol.name)
        val protocol = runCatching { ApiProtocol.valueOf(protocolName ?: "") }
            .getOrDefault(fallback.protocol)

        return LlmModelProfile(
            tier = tier,
            enabled = prefs.getBoolean("${prefix}_enabled", fallback.enabled),
            label = prefs.getString("${prefix}_label", fallback.label).orEmpty().ifBlank { fallback.label },
            protocol = protocol,
            endpointUrl = prefs.getString("${prefix}_endpoint", fallback.endpointUrl).orEmpty(),
            modelName = prefs.getString("${prefix}_model", fallback.modelName).orEmpty(),
            apiKey = prefs.getString("${prefix}_key", "").orEmpty(),
            sendImage = prefs.getBoolean("${prefix}_send_image", fallback.sendImage)
        )
    }
}
