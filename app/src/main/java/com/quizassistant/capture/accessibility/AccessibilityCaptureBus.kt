package com.quizassistant.capture.accessibility

import com.quizassistant.core.model.CaptureResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Lock-free bridge between [ScreenReaderService] and [AccessibilityQuestionStrategy].
 */
object AccessibilityCaptureBus {
    private val _results = MutableSharedFlow<CaptureResult>(extraBufferCapacity = 16)
    val results: SharedFlow<CaptureResult> = _results.asSharedFlow()

    @Volatile
    var isServiceConnected: Boolean = false

    @Volatile
    var isListening: Boolean = false

    @Volatile
    var targetPackageName: String = ""

    /** Callback set by ScreenReaderService so Plan B can immediately snapshot the active window on fallback. */
    @Volatile
    var onSnapshotRequested: (() -> Unit)? = null

    fun emit(result: CaptureResult) {
        _results.tryEmit(result)
    }

    fun requestImmediateSnapshot() {
        onSnapshotRequested?.invoke()
    }
}
