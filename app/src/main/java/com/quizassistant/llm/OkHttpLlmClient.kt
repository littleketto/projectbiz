package com.quizassistant.llm

import android.os.SystemClock
import android.util.Log
import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.LlmTier
import com.quizassistant.core.model.ParsedQuestion
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Ultra-low-latency LLM HTTP client built on OkHttp ConnectionPool (keep-alive),
 * HTTP/2 multiplexing, TLS pre-warming, and Server-Sent Events (SSE) token streaming.
 * Supports both OpenAI-compatible APIs (Groq, OpenAI, DeepSeek, Together...) and native Gemini REST.
 */
class OkHttpLlmClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val sseFactory = EventSources.createFactory(httpClient)

    /**
     * Pre-warms DNS + TCP + TLS 1.3 handshake for configured providers before a question arrives.
     * Saves 150-300ms on the very first question.
     */
    fun warmConnections(profiles: List<LlmModelProfile>) {
        val hosts = profiles
            .filter { it.isUsable() }
            .mapNotNull { extractBaseOrigin(it.endpointUrl) }
            .distinct()

        for (origin in hosts) {
            val startNanos = SystemClock.elapsedRealtimeNanos()
            val req = Request.Builder()
                .url(origin)
                .head()
                .build()

            httpClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    Log.d(LogTags.LLM, "Warmup finished for $origin (${e.message})")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    val ms = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0
                    Log.i(LogTags.LLM, String.format(Locale.US, "Connection pre-warmed: %s (%.1fms, proto=%s)", origin, ms, response.protocol))
                }
            })
        }
    }

    fun streamAnswer(profile: LlmModelProfile, question: ParsedQuestion): Flow<LlmAnswer> = callbackFlow {
        val requestStartNanos = SystemClock.elapsedRealtimeNanos()
        val request = buildStreamingRequest(profile, question)
        val accumulated = StringBuilder(64)
        var firstTokenRecorded = false

        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val trimmed = data.trim()
                if (trimmed.isEmpty() || trimmed == "[DONE]") return

                val delta = extractTokenDelta(profile.protocol, trimmed)
                if (delta.isNullOrEmpty()) return

                accumulated.append(delta)
                val elapsedMs = (SystemClock.elapsedRealtimeNanos() - requestStartNanos) / 1_000_000.0

                if (!firstTokenRecorded) {
                    firstTokenRecorded = true
                    LatencyTracker.markStage(
                        question.traceId,
                        "LLM_${profile.tier.name}_TTFT",
                        String.format(Locale.US, "model=%s ttft=%.1fms", profile.label, elapsedMs)
                    )
                }

                val cleaned = accumulated.toString().trim().replace(Regex("\\s+"), " ")
                if (cleaned.isNotEmpty()) {
                    trySend(
                        LlmAnswer(
                            traceId = question.traceId,
                            tier = profile.tier,
                            modelLabel = profile.label,
                            answerText = cleaned,
                            latencyMs = elapsedMs,
                            isPartial = true
                        )
                    )
                }
            }

            override fun onClosed(eventSource: EventSource) {
                val elapsedMs = (SystemClock.elapsedRealtimeNanos() - requestStartNanos) / 1_000_000.0
                val finalAnswer = accumulated.toString().trim().replace(Regex("\\s+"), " ")
                if (finalAnswer.isNotEmpty()) {
                    LatencyTracker.markStage(
                        question.traceId,
                        "LLM_${profile.tier.name}_DONE",
                        String.format(Locale.US, "model=%s total=%.1fms ans=%s", profile.label, elapsedMs, finalAnswer)
                    )
                    trySend(
                        LlmAnswer(
                            traceId = question.traceId,
                            tier = profile.tier,
                            modelLabel = profile.label,
                            answerText = finalAnswer,
                            latencyMs = elapsedMs,
                            isPartial = false
                        )
                    )
                }
                close()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val code = response?.code
                val errBody = runCatching { response?.body?.string()?.take(140) }.getOrNull()
                response?.close()

                // Ignore intentional cancellation when a newer question supersedes an old request
                if (t is IOException && t.message?.contains("Canceled", ignoreCase = true) == true) {
                    close()
                    return
                }

                val elapsedMs = (SystemClock.elapsedRealtimeNanos() - requestStartNanos) / 1_000_000.0
                val finalAnswer = accumulated.toString().trim()
                if (finalAnswer.isNotEmpty()) {
                    // Stream already delivered the answer before server closed connection
                    trySend(
                        LlmAnswer(
                            traceId = question.traceId,
                            tier = profile.tier,
                            modelLabel = profile.label,
                            answerText = finalAnswer,
                            latencyMs = elapsedMs,
                            isPartial = false
                        )
                    )
                } else {
                    val errMsg = "Hata(${code ?: t?.javaClass?.simpleName ?: "NET"})"
                    Log.e(LogTags.LLM, "[${profile.label}] Request failed: $errMsg body=$errBody", t)
                    trySend(
                        LlmAnswer(
                            traceId = question.traceId,
                            tier = profile.tier,
                            modelLabel = profile.label,
                            answerText = errMsg,
                            latencyMs = elapsedMs,
                            isPartial = false
                        )
                    )
                }
                close()
            }
        }

        val eventSource = sseFactory.newEventSource(request, listener)
        awaitClose {
            eventSource.cancel()
        }
    }

    private fun buildStreamingRequest(profile: LlmModelProfile, question: ParsedQuestion): Request {
        val userPrompt = PromptBuilder.buildUserPrompt(question)
        val imageB64 = if (profile.sendImage) question.imageBase64Jpeg else null

        return when (profile.protocol) {
            ApiProtocol.OPENAI_COMPATIBLE -> {
                val supportsVision = supportsOpenAiVision(profile.modelName)
                val payload = buildJsonObject {
                    put("model", profile.modelName)
                    put("stream", true)
                    put("temperature", profile.temperature)
                    put("max_tokens", profile.maxTokens)
                    put("messages", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "system")
                            put("content", PromptBuilder.SYSTEM_PROMPT)
                        })
                        if (imageB64 != null && supportsVision) {
                            add(buildJsonObject {
                                put("role", "user")
                                put("content", buildJsonArray {
                                    add(buildJsonObject {
                                        put("type", "text")
                                        put("text", userPrompt)
                                    })
                                    add(buildJsonObject {
                                        put("type", "image_url")
                                        put("image_url", buildJsonObject {
                                            put("url", "data:image/jpeg;base64,$imageB64")
                                        })
                                    })
                                })
                            })
                        } else {
                            add(buildJsonObject {
                                put("role", "user")
                                put("content", userPrompt)
                            })
                        }
                    })
                }.toString()

                Request.Builder()
                    .url(profile.endpointUrl)
                    .header("Authorization", "Bearer ${profile.apiKey}")
                    .header("Accept", "text/event-stream")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
            }

            ApiProtocol.GEMINI_NATIVE -> {
                val urlWithKey = buildGeminiStreamUrl(profile)
                val payload = buildJsonObject {
                    put("systemInstruction", buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", PromptBuilder.SYSTEM_PROMPT) })
                        })
                    })
                    put("contents", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray {
                                if (imageB64 != null) {
                                    add(buildJsonObject {
                                        put("inlineData", buildJsonObject {
                                            put("mimeType", "image/jpeg")
                                            put("data", imageB64)
                                        })
                                    })
                                }
                                add(buildJsonObject { put("text", userPrompt) })
                            })
                        })
                    })
                    put("generationConfig", buildJsonObject {
                        put("temperature", profile.temperature)
                        val isFast = profile.tier.isFastMode
                        val modelLower = profile.modelName.lowercase()
                        val explicitLevel = profile.thinkingLevel
                        when {
                            modelLower.contains("gemini-4") ||
                                modelLower.contains("hydrogen") ||
                                modelLower.contains("neon") -> {
                                // Gemini 4 family supports low / medium / high (never minimal)
                                val level = when (explicitLevel) {
                                    "low", "medium", "high" -> explicitLevel
                                    else -> if (isFast) "low" else "medium"
                                }
                                val outTokens = when (level) {
                                    "high" -> maxOf(profile.maxTokens, 2048)
                                    "medium" -> maxOf(profile.maxTokens, 768)
                                    else -> maxOf(profile.maxTokens, 512)
                                }
                                put("maxOutputTokens", outTokens)
                                put("thinkingConfig", buildJsonObject {
                                    put("thinkingLevel", level)
                                })
                            }
                            modelLower.contains("gemini-3") -> {
                                val level = explicitLevel ?: if (isFast) "minimal" else "low"
                                put("maxOutputTokens", if (level == "minimal") profile.maxTokens else maxOf(profile.maxTokens, 640))
                                put("thinkingConfig", buildJsonObject {
                                    put("thinkingLevel", level)
                                })
                            }
                            modelLower.contains("gemini-2.5") -> {
                                put("maxOutputTokens", if (isFast) profile.maxTokens else 640)
                                put("thinkingConfig", buildJsonObject {
                                    put("thinkingBudget", if (isFast) 0 else 512)
                                })
                            }
                            else -> {
                                put("maxOutputTokens", profile.maxTokens)
                            }
                        }
                    })
                }.toString()

                Request.Builder()
                    .url(urlWithKey)
                    .header("Accept", "text/event-stream")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
            }
        }
    }

    private fun supportsOpenAiVision(modelName: String): Boolean {
        val m = modelName.lowercase()
        return m.contains("gpt-4o") ||
            m.contains("gpt-4.1") ||
            m.contains("vision") ||
            m.contains("llama-4") ||
            m.contains("gemini")
    }

    private fun buildGeminiStreamUrl(profile: LlmModelProfile): String {
        val model = profile.modelName.trim().removePrefix("models/")
        val rawBase = profile.endpointUrl.trim()
        // Always derive the active model path from profile.modelName so editing Model Name alone works
        val baseModelsRoot = when {
            rawBase.contains("/models/") -> rawBase.substringBefore("/models/") + "/models"
            rawBase.endsWith("/models") -> rawBase
            rawBase.isBlank() -> "https://generativelanguage.googleapis.com/v1beta/models"
            else -> rawBase.trimEnd('/')
        }
        return "$baseModelsRoot/$model:streamGenerateContent?alt=sse&key=${profile.apiKey}"
    }

    private fun extractTokenDelta(protocol: ApiProtocol, rawJson: String): String? {
        val root = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null

        return when (protocol) {
            ApiProtocol.OPENAI_COMPATIBLE -> {
                val choices = root["choices"] as? JsonArray ?: return null
                val first = choices.firstOrNull() as? JsonObject ?: return null
                val delta = first["delta"] as? JsonObject ?: return null
                (delta["content"] as? JsonPrimitive)?.contentOrNull
            }

            ApiProtocol.GEMINI_NATIVE -> {
                val candidates = root["candidates"] as? JsonArray ?: return null
                val first = candidates.firstOrNull() as? JsonObject ?: return null
                val content = first["content"] as? JsonObject ?: return null
                val parts = content["parts"] as? JsonArray ?: return null
                val textPart = parts.firstOrNull() as? JsonObject ?: return null
                (textPart["text"] as? JsonPrimitive)?.contentOrNull
            }
        }
    }

    private fun extractBaseOrigin(url: String): String? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd == -1) return null
        val pathStart = url.indexOf('/', startIndex = schemeEnd + 3)
        return if (pathStart == -1) url else url.substring(0, pathStart)
    }
}
