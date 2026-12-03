package com.quizassistant.core.telemetry

import android.os.SystemClock
import android.util.Log
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Monotonic nanosecond-precision latency tracker.
 * Emits structured logs under [LogTags.PERF] for ADB logcat profiling:
 *   adb logcat -v threadtime,usec -s QuizPerf:I Waterfall:D
 */
object LatencyTracker {

    private val sequence = AtomicInteger(0)
    private val traceStartNanos = ConcurrentHashMap<String, Long>()
    private val lastStageNanos = ConcurrentHashMap<String, Long>()

    fun startTrace(triggerSource: String): String {
        val id = String.format(Locale.US, "Q-%03d", sequence.incrementAndGet())
        val now = SystemClock.elapsedRealtimeNanos()
        traceStartNanos[id] = now
        lastStageNanos[id] = now
        Log.i(LogTags.PERF, "[$id] STAGE=TRIGGER delta=0.00ms total=0.00ms detail=$triggerSource")
        return id
    }

    fun markStage(traceId: String, stage: String, detail: String = ""): Double {
        val now = SystemClock.elapsedRealtimeNanos()
        val start = traceStartNanos[traceId] ?: now
        val prev = lastStageNanos.put(traceId, now) ?: now

        val deltaMs = (now - prev) / 1_000_000.0
        val totalMs = (now - start) / 1_000_000.0

        Log.i(
            LogTags.PERF,
            String.format(
                Locale.US,
                "[%s] STAGE=%-16s delta=%.2fms total=%.2fms detail=%s",
                traceId,
                stage,
                deltaMs,
                totalMs,
                detail
            )
        )
        return totalMs
    }

    fun endTrace(traceId: String, stage: String = "OVERLAY_RENDER", detail: String = "DONE"): Double {
        val totalMs = markStage(traceId, stage, detail)
        traceStartNanos.remove(traceId)
        lastStageNanos.remove(traceId)
        return totalMs
    }
}
