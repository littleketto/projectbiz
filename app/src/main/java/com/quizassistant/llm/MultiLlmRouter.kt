package com.quizassistant.llm

import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.ParsedQuestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * Races all enabled LLM slots (up to 4: Fast, Accurate, Hydrogen-Text, Hydrogen-Vision)
 * in parallel over the shared [OkHttpLlmClient] connection pool.
 * - Cancels any in-flight previous question immediately when a new question arrives.
 * - Appends a verification checkmark (✓) when a Vision/Accurate tier confirms a Fast tier's answer.
 */
class MultiLlmRouter(
    private val configStore: LlmConfigStore,
    private val client: OkHttpLlmClient = OkHttpLlmClient()
) {
    private var activeQuestionJob: Job? = null

    fun warmActiveConnections() {
        client.warmConnections(configStore.loadAllProfiles())
    }

    fun hasAnyUsableProfile(): Boolean {
        return configStore.loadAllProfiles().any { it.isUsable() }
    }

    fun dispatchQuestion(
        scope: CoroutineScope,
        question: ParsedQuestion,
        onAnswer: (LlmAnswer) -> Unit
    ) {
        activeQuestionJob?.cancel()

        val activeProfiles = configStore.loadAllProfiles().filter { it.isUsable() }
        if (activeProfiles.isEmpty()) return

        activeQuestionJob = scope.launch(Dispatchers.IO) {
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
