package com.quizassistant.capture.network

import com.quizassistant.core.model.ParsedQuestion
import com.quizassistant.core.model.QuestionFormat
import com.quizassistant.core.model.SourceType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Extracts format-agnostic trivia questions (MCQ, True/False, Open-ended, Numeric)
 * from plaintext HTTP/WebSocket JSON payloads captured at the network layer.
 */
object PayloadQuestionParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val questionKeys = listOf(
        "question", "questionText", "question_text", "soru", "prompt", "text", "body", "title"
    )
    private val optionKeys = listOf(
        "options", "choices", "answers", "secenekler", "siklar", "variants"
    )

    fun tryParse(payload: String, traceId: String): ParsedQuestion? {
        val jsonStart = payload.indexOf('{')
        val jsonEnd = payload.lastIndexOf('}')
        if (jsonStart == -1 || jsonEnd <= jsonStart) return null

        val candidate = payload.substring(jsonStart, jsonEnd + 1)
        val root = runCatching { json.parseToJsonElement(candidate) }.getOrNull() ?: return null
        val obj = findQuestionContainer(root) ?: return null

        val questionText = extractStringField(obj, questionKeys)?.trim()
        if (questionText.isNullOrBlank() || questionText.length < 4) return null

        val options = extractOptions(obj)
        val format = inferFormat(questionText, options)

        return ParsedQuestion(
            traceId = traceId,
            rawText = if (options.isEmpty()) questionText else "$questionText | ${options.joinToString(" / ")}",
            questionText = questionText,
            options = options,
            format = format,
            source = SourceType.PLAN_A_VPN
        )
    }

    private fun findQuestionContainer(element: JsonElement): JsonObject? {
        when (element) {
            is JsonObject -> {
                if (questionKeys.any { it in element }) return element
                for (value in element.values) {
                    val nested = findQuestionContainer(value)
                    if (nested != null) return nested
                }
            }

            is JsonArray -> {
                for (item in element) {
                    val nested = findQuestionContainer(item)
                    if (nested != null) return nested
                }
            }

            else -> Unit
        }
        return null
    }

    private fun extractStringField(obj: JsonObject, keys: List<String>): String? {
        for (key in keys) {
            val value = obj[key]
            if (value is JsonPrimitive && value.isString) {
                val text = value.contentOrNull
                if (!text.isNullOrBlank()) return text
            }
        }
        return null
    }

    private fun extractOptions(obj: JsonObject): List<String> {
        for (key in optionKeys) {
            val value = obj[key]
            if (value is JsonArray) {
                val parsed = value.mapNotNull { item ->
                    when (item) {
                        is JsonPrimitive -> item.contentOrNull?.trim()
                        is JsonObject -> extractStringField(item, listOf("text", "label", "value", "answer", "title"))
                        else -> null
                    }
                }.filter { it.isNotBlank() }
                if (parsed.isNotEmpty()) return parsed
            }
        }
        return emptyList()
    }

    private fun inferFormat(questionText: String, options: List<String>): QuestionFormat {
        if (options.size == 2) {
            val joined = options.joinToString(" ").lowercase()
            if (joined.contains("doğru") || joined.contains("yanlış") ||
                joined.contains("true") || joined.contains("false")
            ) {
                return QuestionFormat.TRUE_FALSE
            }
        }
        if (options.size >= 2) return QuestionFormat.MULTIPLE_CHOICE

        val lower = questionText.lowercase()
        if (lower.contains("kaç") || lower.contains("hangi yıl") || lower.contains("how many")) {
            return QuestionFormat.NUMERIC
        }
        return QuestionFormat.OPEN_ENDED
    }
}
