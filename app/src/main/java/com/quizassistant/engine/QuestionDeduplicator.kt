package com.quizassistant.engine

import android.os.SystemClock

/**
 * Prevents duplicate LLM requests (and 429 quota burn) when the same question remains
 * on screen across animation frames or minor 1-2 character OCR jitter.
 * Uses Jaccard word-set similarity (>= 0.70) within a 12-second window.
 */
class QuestionDeduplicator(
    private val cooldownMs: Long = 12_000L,
    private val similarityThreshold: Double = 0.70
) {
    private var lastTokens: Set<String> = emptySet()
    private var lastNormalized: String = ""
    private var lastTimestampMs: Long = 0L

    @Synchronized
    fun isDuplicate(questionText: String): Boolean {
        val cleaned = questionText.trim().lowercase()
            .replace(Regex("[^a-z0-9çğıöşü ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.length < 4) return true

        val tokens = cleaned.split(' ').filter { it.length >= 2 }.toSet()
        val now = SystemClock.elapsedRealtime()
        val withinWindow = (now - lastTimestampMs) < cooldownMs

        val duplicate = if (withinWindow && lastNormalized.isNotEmpty()) {
            cleaned == lastNormalized || jaccardSimilarity(tokens, lastTokens) >= similarityThreshold
        } else {
            false
        }

        if (!duplicate) {
            lastNormalized = cleaned
            lastTokens = tokens
            lastTimestampMs = now
        }
        return duplicate
    }

    private fun jaccardSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val intersection = a.count { it in b }
        val union = a.size + b.size - intersection
        return if (union == 0) 0.0 else intersection.toDouble() / union.toDouble()
    }

    @Synchronized
    fun reset() {
        lastTokens = emptySet()
        lastNormalized = ""
        lastTimestampMs = 0L
    }
}
