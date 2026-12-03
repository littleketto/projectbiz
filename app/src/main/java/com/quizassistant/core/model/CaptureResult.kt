package com.quizassistant.core.model

enum class FallbackReason {
    NOT_READY,
    TLS_ENCRYPTED,
    NO_READABLE_NODES,
    CANVAS_DETECTED,
    TIMEOUT,
    UNPARSEABLE_PAYLOAD
}

sealed interface CaptureResult {
    data class Success(
        val question: ParsedQuestion,
        val captureDurationMs: Double
    ) : CaptureResult

    data class FallbackRequired(
        val fromSource: SourceType,
        val reason: FallbackReason,
        val elapsedMs: Double
    ) : CaptureResult

    data class Error(
        val fromSource: SourceType,
        val cause: Throwable
    ) : CaptureResult
}
