package com.quizassistant.llm

import com.quizassistant.core.model.ParsedQuestion
import com.quizassistant.core.model.QuestionFormat

/**
 * Builds ultra-compact prompts minimizing input & output tokens for lowest possible TTFT.
 * Handles MCQ, True/False, Open-ended, Numeric, and puzzle trivia seamlessly.
 */
object PromptBuilder {

    const val SYSTEM_PROMPT =
        "Sen ultra hızlı bir bilgi yarışması asistanısın. " +
            "Görsel ekliyse soruyu mutlaka görsele bakarak çöz. " +
            "SADECE doğru cevabı en kısa şekilde (en fazla 1-5 kelime) yaz. " +
            "Açıklama, giriş cümlesi veya gereksiz ekleme YAPMA. " +
            "Şıklar verilmişse sadece doğru şıkkı yaz; şık yoksa doğrudan cevabı yaz."

    fun buildUserPrompt(question: ParsedQuestion): String {
        val sb = StringBuilder(256)
        sb.append("Soru: ").append(question.questionText.trim())

        if (question.options.isNotEmpty()) {
            sb.append("\nŞıklar:")
            question.options.forEachIndexed { index, opt ->
                val letter = ('A' + index)
                sb.append('\n').append(letter).append(") ").append(opt.trim())
            }
        } else if (question.format == QuestionFormat.TRUE_FALSE) {
            sb.append("\n(Doğru veya Yanlış olarak cevapla)")
        }
        return sb.toString()
    }
}
