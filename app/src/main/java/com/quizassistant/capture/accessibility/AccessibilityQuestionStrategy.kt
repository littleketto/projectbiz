package com.quizassistant.capture.accessibility

import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.SourceType
import com.quizassistant.engine.QuestionSourceStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * Plan B Strategy implementation (Priority 2 - UI Tree Node Reader).
 * Automatically activated by [com.quizassistant.engine.WaterfallOrchestrator] when Plan A
 * is unavailable or encounters TLS/SSL-pinned traffic.
 */
class AccessibilityQuestionStrategy : QuestionSourceStrategy {

    override val priority: Int = 2
    override val sourceType: SourceType = SourceType.PLAN_B_ACCESSIBILITY

    override suspend fun isReady(): Boolean {
        return AccessibilityCaptureBus.isServiceConnected
    }

    override fun observe(scope: CoroutineScope): Flow<CaptureResult> {
        AccessibilityCaptureBus.isListening = true
        // Immediately inspect the active window upon activation / fallback from Plan A
        AccessibilityCaptureBus.requestImmediateSnapshot()
        return AccessibilityCaptureBus.results
    }

    override fun stop() {
        AccessibilityCaptureBus.isListening = false
    }
}
