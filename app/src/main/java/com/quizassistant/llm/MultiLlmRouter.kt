package com.quizassistant.llm

import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.LlmTier
import com.quizassistant.core.model.ParsedQuestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages parallel execution for:
 *  - Main HUD (HUD #1): races enabled Main HUD slots (Slots 1..6) in parallel.
 *  - Standalone HUD #2 (H2-HIGH) and HUD #3 (NEON): each runs in its own isolated job
 *    so triggers NEVER interfere with or cancel each other!
 */
class MultiLlmRouter(
    private val configStore: LlmConfigStore,
    private val client: OkHttpLlmClient = OkHttpLlmClient()
) {
    private var activeMainHudJob: Job? = null
    private val isolatedJobs = ConcurrentHashMap<LlmTier, Job>()

    fun warmActiveConnections() {
        client.warmConnections(configStore.loadAllProfiles())
    }

    fun hasAnyUsableMainProfile(): Boolean {
        return configStore.loadMainHudProfiles().any { it.isUsable() }
    }

    /** Dispatches ONLY to enabled Main HUD slots (never touches H2-HIGH or NEON). */
    fun dispatchQuestion(
        scope: CoroutineScope,
        question: ParsedQuestion,
        onAnswer: (LlmAnswer) -> Unit
    ) {
        activeMainHudJob?.cancel()

        val activeProfiles = configStore.loadMainHudProfiles().filter { it.isUsable() }
        if (activeProfiles.isEmpty()) return

        activeMainHudJob = scope.launch(Dispatchers.IO) {
            val latestFastNormalized = AtomicReference("")

            for (profile in activeProfiles) {
                launch {
                    client.streamAnswer(profile, question).collect { ans ->
                        if (profile.tier.isFastMode) {
                            latestFastNormalized.set(normalizeForComparison(ans.answerText))
                            onAnswer(ans)
                        } else {
                            val fastNorm = latestFastNormalized.get()
                            val displayAnswer = if (!ans.isPartial &&
                                fastNorm.isNotEmpty() &&
                                normalizeForComparison(ans.answerText) == fastNorm
                            ) {
                                ans.copy(answerText = "${ans.answerText} ✓")
                            } else {
                                ans
                            }
                            onAnswer(displayAnswer)
                        }
                    }
                }
            }
        }
    }

    /**
     * Dispatches to a SINGLE standalone HUD profile (e.g., HYDROGEN_HIGH or GEMINI_NEON)
     * in complete isolation from Main HUD and other standalone HUDs.
     */
    fun dispatchIsolatedProfile(
        scope: CoroutineScope,
        profile: LlmModelProfile,
        question: ParsedQuestion,
        onAnswer: (LlmAnswer) -> Unit
    ) {
        isolatedJobs.remove(profile.tier)?.cancel()
        if (!profile.isUsable()) return

        val job = scope.launch(Dispatchers.IO) {
            client.streamAnswer(profile, question).collect { ans ->
                onAnswer(ans)
            }
        }
        isolatedJobs[profile.tier] = job
    }

    fun cancelActive() {
        activeMainHudJob?.cancel()
        activeMainHudJob = null
        isolatedJobs.values.forEach { it.cancel() }
        isolatedJobs.clear()
    }

    private fun normalizeForComparison(text: String): String {
        return text.lowercase()
            .replace(Regex("[^a-z0-9çğıöşü ]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
