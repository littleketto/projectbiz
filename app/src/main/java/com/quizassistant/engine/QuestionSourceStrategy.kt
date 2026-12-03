package com.quizassistant.engine

import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * Strategy Pattern contract for the 3-tier waterfall capture pipeline:
 *  - Priority 1: Plan A (VpnService network packet monitor)
 *  - Priority 2: Plan B (AccessibilityNodeInfo UI tree reader)
 *  - Priority 3: Plan C (MediaProjection + ML Kit OCR)
 */
interface QuestionSourceStrategy {
    val priority: Int
    val sourceType: SourceType

    suspend fun isReady(): Boolean
    fun observe(scope: CoroutineScope): Flow<CaptureResult>
    fun stop()
}
