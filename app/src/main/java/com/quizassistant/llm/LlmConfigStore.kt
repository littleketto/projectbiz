package com.quizassistant.llm

import android.content.Context
import com.quizassistant.core.model.LlmTier

/**
 * Stores all 4 configurable LLM slots locally on device:
 *  - Slot 1: FAST (existing)
 *  - Slot 2: ACCURATE (existing)
 *  - Slot 3: HYDROGEN_TEXT (gemini-4-hydrogen, text-only, minimal thinking)
 *  - Slot 4: HYDROGEN_VISION (gemini-4-hydrogen, vision, low thinking)
 * API keys stay strictly on-device and are never committed to Git.
 */
class LlmConfigStore(context: Context) {

    private val prefs = context.getSharedPreferences("quiz_llm_profiles", Context.MODE_PRIVATE)

    fun isManualTriggerMode(): Boolean = prefs.getBoolean("manual_trigger_mode", false)

    fun setManualTriggerMode(enabled: Boolean) {
        prefs.edit().putBoolean("manual_trigger_mode", enabled).apply()
    }

    fun loadFastProfile(): LlmModelProfile =
        loadProfile("fast", LlmTier.FAST, LlmModelProfile.groqFastPreset())

    fun loadAccurateProfile(): LlmModelProfile =
        loadProfile("accurate", LlmTier.ACCURATE, LlmModelProfile.geminiAccuratePreset())

    fun loadHydrogenTextProfile(): LlmModelProfile =
        loadProfile("h2_text", LlmTier.HYDROGEN_TEXT, LlmModelProfile.hydrogenTextPreset())

    fun loadHydrogenVisionProfile(): LlmModelProfile =
        loadProfile("h2_vision", LlmTier.HYDROGEN_VISION, LlmModelProfile.hydrogenVisionPreset())

    /**
     * Loads all 4 slots. If a Gemini slot's API key is left blank, it inherits
     * any saved Gemini key from Slot 1 or Slot 2 so the user doesn't have to paste it 4 times.
     */
    fun loadAllProfiles(): List<LlmModelProfile> {
        val fast = loadFastProfile()
        val acc = loadAccurateProfile()
        val h2Text = loadHydrogenTextProfile()
        val h2Vision = loadHydrogenVisionProfile()

        val sharedGeminiKey = listOf(fast, acc, h2Text, h2Vision)
            .firstOrNull { it.protocol == ApiProtocol.GEMINI_NATIVE && it.apiKey.isNotBlank() }
            ?.apiKey
            .orEmpty()

        return listOf(fast, acc, h2Text, h2Vision).map { p ->
            if (p.protocol == ApiProtocol.GEMINI_NATIVE && p.apiKey.isBlank() && sharedGeminiKey.isNotBlank()) {
                p.copy(apiKey = sharedGeminiKey)
            } else {
                p
            }
        }
    }

    fun saveProfile(profile: LlmModelProfile) {
        val prefix = prefixFor(profile.tier)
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

    private fun prefixFor(tier: LlmTier): String = when (tier) {
        LlmTier.FAST -> "fast"
        LlmTier.ACCURATE -> "accurate"
        LlmTier.HYDROGEN_TEXT -> "h2_text"
        LlmTier.HYDROGEN_VISION -> "h2_vision"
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
