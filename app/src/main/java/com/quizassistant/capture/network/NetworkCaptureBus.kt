package com.quizassistant.capture.network

import com.quizassistant.core.model.CaptureResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * In-process lock-free event bus connecting [LocalVpnService] to [NetworkQuestionStrategy].
 */
object NetworkCaptureBus {
    private val _results = MutableSharedFlow<CaptureResult>(extraBufferCapacity = 16)
    val results: SharedFlow<CaptureResult> = _results.asSharedFlow()

    @Volatile
    var isVpnActive: Boolean = false

    @Volatile
    var targetPackageName: String = ""

    fun emit(result: CaptureResult) {
        _results.tryEmit(result)
    }
}
