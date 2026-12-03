package com.quizassistant.llm

import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.LlmTier
import com.quizassistant.core.model.ParsedQuestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * Races Tier 1 (FAST ⚡) and Tier 2 (ACCURATE 🎯) models in parallel over the shared
 * [OkHttpLlmClient] connection pool.
 * - Cancels any in-flight previous question immediately when a new question arrives.
 * - Appends a verification checkmark (✓) when Tier 2 confirms Tier 1's fast answer.
 */
class MultiLlmRouter(
    private val configStore: LlmConfigStore,
    private val client: OkHttpLlmClient = OkHttpLlmClient()
) {
    private var activeQuestionJob: Job? = null

    fun warmActiveConnections() {
        val profiles = listOf(configStore.loadFastProfile(), configStore.loadAccurateProfile())
        client.warmConnections(profiles)
    }

    fun hasAnyUsableProfile(): Boolean {
        return configStore.loadFastProfile().isUsable() || configStore.loadAccurateProfile().isUsable()
    }

    fun dispatchQuestion(
        scope: CoroutineScope,
        question: ParsedQuestion,
        onAnswer: (LlmAnswer) -> Unit
    ) {
        activeQuestionJob?.cancel()

        val fastProfile = configStore.loadFastProfile()
        val accurateProfile = configStore.loadAccurateProfile()

        activeQuestionJob = scope.launch(Dispatchers.IO) {
            val latestFastNormalized = AtomicReference("")

            if (fastProfile.isUsable()) {
                launch {
                    client.streamAnswer(fastProfile, question).collect { ans ->
                        latestFastNormalized.set(normalizeForComparison(ans.answerText))
                        onAnswer(ans)
                    }
                }
            }

            if (accurateProfile.isUsable()) {
                launch {
                    client.streamAnswer(accurateProfile, question).collect { ans ->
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

    fun cancelActive() {
        activeQuestionJob?.cancel()
        activeQuestionJob = null
    }

    private fun normalizeForComparison(text: String): String {
        return text.lowercase()
            .replace(Regex("[^a-z0-9çğıöşü ]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
