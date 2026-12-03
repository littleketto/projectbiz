package com.quizassistant.engine

import android.os.SystemClock

/**
 * Prevents duplicate LLM requests when the same question is captured
 * by overlapping UI events or fallback tiers within a short window.
 */
class QuestionDeduplicator(
    private val cooldownMs: Long = 3_500L
) {
    private var lastHash: Int = 0
    private var lastTimestampMs: Long = 0L

    @Synchronized
    fun isDuplicate(normalizedText: String): Boolean {
        val cleaned = normalizedText.trim().lowercase().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return true

        val now = SystemClock.elapsedRealtime()
        val hash = cleaned.hashCode()
        val duplicate = (hash == lastHash) && (now - lastTimestampMs < cooldownMs)

        if (!duplicate) {
            lastHash = hash
            lastTimestampMs = now
        }
        return duplicate
    }

    @Synchronized
    fun reset() {
        lastHash = 0
        lastTimestampMs = 0L
    }
}
