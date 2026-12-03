package com.quizassistant.engine

import android.util.Log
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.ParsedQuestion
import com.quizassistant.core.model.SourceType
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates the Plan A (VPN) -> Plan B (Accessibility) -> Plan C (OCR) waterfall.
 * Starts at the highest-priority ready strategy and cascades immediately on [CaptureResult.FallbackRequired].
 */
class WaterfallOrchestrator(
    strategies: List<QuestionSourceStrategy>,
    private val deduplicator: QuestionDeduplicator = QuestionDeduplicator()
) {
    private val orderedStrategies = strategies.sortedBy { it.priority }

    private val _questions = MutableSharedFlow<ParsedQuestion>(extraBufferCapacity = 8)
    val questions: SharedFlow<ParsedQuestion> = _questions.asSharedFlow()

    private val _activeSource = MutableStateFlow<SourceType?>(null)
    val activeSource: StateFlow<SourceType?> = _activeSource.asStateFlow()

    private var activeJob: Job? = null
    private var activeIndex: Int = -1

    fun start(scope: CoroutineScope) {
        stop()
        if (orderedStrategies.isEmpty()) {
            Log.w(LogTags.WATERFALL, "No capture strategies registered yet (Phase 1 skeleton).")
            return
        }
        activateStrategyAt(scope, 0)
    }

    private fun activateStrategyAt(scope: CoroutineScope, startIndex: Int) {
        activeJob?.cancel()
        activeJob = scope.launch {
            var idx = startIndex
            while (idx < orderedStrategies.size) {
                val strategy = orderedStrategies[idx]
                if (strategy.isReady()) {
                    activeIndex = idx
                    _activeSource.value = strategy.sourceType
                    Log.d(LogTags.WATERFALL, "Activated strategy: ${strategy.sourceType.label} (priority=${strategy.priority})")

                    strategy.observe(scope).collect { result ->
                        when (result) {
                            is CaptureResult.Success -> {
                                if (!deduplicator.isDuplicate(result.question.questionText)) {
                                    LatencyTracker.markStage(
                                        result.question.traceId,
                                        "CAPTURE_${result.question.source.label}",
                                        "ok=${result.captureDurationMs}ms"
                                    )
                                    _questions.tryEmit(result.question)
                                }
                            }

                            is CaptureResult.FallbackRequired -> {
                                Log.d(
                                    LogTags.WATERFALL,
                                    "Fallback from ${result.fromSource.label}: ${result.reason} (${result.elapsedMs}ms)"
                                )
                                strategy.stop()
                                activateStrategyAt(scope, idx + 1)
                            }

                            is CaptureResult.Error -> {
                                Log.e(LogTags.WATERFALL, "Error in ${result.fromSource.label}", result.cause)
                            }
                        }
                    }
                    return@launch
                } else {
                    Log.d(LogTags.WATERFALL, "Skipping ${strategy.sourceType.label}: not ready")
                    idx++
                }
            }
            _activeSource.value = null
            Log.w(LogTags.WATERFALL, "All waterfall strategies exhausted or unavailable.")
        }
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        if (activeIndex in orderedStrategies.indices) {
            orderedStrategies[activeIndex].stop()
        }
        activeIndex = -1
        _activeSource.value = null
    }
}
