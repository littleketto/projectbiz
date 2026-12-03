package com.quizassistant.capture.network

import android.content.Context
import android.net.VpnService
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.SourceType
import com.quizassistant.engine.QuestionSourceStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * Plan A Strategy implementation (Priority 1 - Fastest).
 * Listens to [NetworkCaptureBus] events emitted by [LocalVpnService].
 */
class NetworkQuestionStrategy(
    private val context: Context
) : QuestionSourceStrategy {

    override val priority: Int = 1
    override val sourceType: SourceType = SourceType.PLAN_A_VPN

    override suspend fun isReady(): Boolean {
        return VpnService.prepare(context) == null && NetworkCaptureBus.isVpnActive
    }

    override fun observe(scope: CoroutineScope): Flow<CaptureResult> {
        return NetworkCaptureBus.results
    }

    override fun stop() {
        if (NetworkCaptureBus.isVpnActive) {
            LocalVpnService.stop(context)
        }
    }
}
