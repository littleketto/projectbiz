package com.quizassistant.llm

import android.content.Context
import com.quizassistant.core.model.LlmTier

/**
 * Persists all Main HUD slots (1..6) and Standalone HUD profiles (H2-HIGH, NEON) on-device.
 * API keys stay strictly in local SharedPreferences and are never committed to Git.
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

    fun loadGroq70bProfile(): LlmModelProfile =
        loadProfile("groq70b", LlmTier.GROQ_70B, LlmModelProfile.groq70bSlotPreset())

    fun loadHydrogenTextProfile(): LlmModelProfile =
        loadProfile("h2_text", LlmTier.HYDROGEN_TEXT, LlmModelProfile.hydrogenTextPreset())

    fun loadHydrogenVisionLowProfile(): LlmModelProfile =
        loadProfile("h2_vision_low", LlmTier.HYDROGEN_VISION_LOW, LlmModelProfile.hydrogenVisionLowPreset())

    fun loadHydrogenVisionProfile(): LlmModelProfile =
        loadProfile("h2_vision", LlmTier.HYDROGEN_VISION, LlmModelProfile.hydrogenVisionPreset())

    fun loadHydrogenHighProfile(): LlmModelProfile =
        withInheritedGeminiKey(loadProfile("h2_high", LlmTier.HYDROGEN_HIGH, LlmModelProfile.hydrogenHighPreset()))

    fun loadNeonProfile(): LlmModelProfile =
        withInheritedGeminiKey(loadProfile("gemini_neon", LlmTier.GEMINI_NEON, LlmModelProfile.geminiNeonPreset()))

    /** Returns only Main HUD slots (Slots 1..6) with shared Gemini key inheritance. */
    fun loadMainHudProfiles(): List<LlmModelProfile> {
        val raw = listOf(
            loadFastProfile(),
            loadAccurateProfile(),
            loadGroq70bProfile(),
            loadHydrogenTextProfile(),
            loadHydrogenVisionLowProfile(),
            loadHydrogenVisionProfile()
        )
        val sharedKey = findSharedGeminiKey(raw)
        return raw.map { applySharedKey(it, sharedKey) }
    }

    /** Returns ALL profiles (Main HUD + Standalone HUD #2 & #3) for connection pre-warming. */
    fun loadAllProfiles(): List<LlmModelProfile> {
        val main = loadMainHudProfiles()
        val standalone = listOf(loadHydrogenHighProfile(), loadNeonProfile())
        return main + standalone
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

    private fun withInheritedGeminiKey(profile: LlmModelProfile): LlmModelProfile {
        if (profile.apiKey.isNotBlank()) return profile
        val sharedKey = findSharedGeminiKey(
            listOf(loadFastProfile(), loadAccurateProfile(), loadHydrogenTextProfile())
        )
        return applySharedKey(profile, sharedKey)
    }

    private fun findSharedGeminiKey(candidates: List<LlmModelProfile>): String {
        return candidates
            .firstOrNull { it.protocol == ApiProtocol.GEMINI_NATIVE && it.apiKey.isNotBlank() }
            ?.apiKey
            .orEmpty()
    }

    private fun applySharedKey(profile: LlmModelProfile, sharedGeminiKey: String): LlmModelProfile {
        return if (profile.protocol == ApiProtocol.GEMINI_NATIVE &&
            profile.apiKey.isBlank() &&
            sharedGeminiKey.isNotBlank()
        ) {
            profile.copy(apiKey = sharedGeminiKey)
        } else {
            profile
        }
    }

    private fun prefixFor(tier: LlmTier): String = when (tier) {
        LlmTier.FAST -> "fast"
        LlmTier.ACCURATE -> "accurate"
        LlmTier.GROQ_70B -> "groq70b"
        LlmTier.HYDROGEN_TEXT -> "h2_text"
        LlmTier.HYDROGEN_VISION_LOW -> "h2_vision_low"
        LlmTier.HYDROGEN_VISION -> "h2_vision"
        LlmTier.HYDROGEN_HIGH -> "h2_high"
        LlmTier.GEMINI_NEON -> "gemini_neon"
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
            sendImage = prefs.getBoolean("${prefix}_send_image", fallback.sendImage),
            thinkingLevel = fallback.thinkingLevel,
            maxTokens = fallback.maxTokens
        )
    }
}
