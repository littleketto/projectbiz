package com.quizassistant.capture.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.quizassistant.core.model.CaptureResult
import com.quizassistant.core.model.FallbackReason
import com.quizassistant.core.model.SourceType
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import java.util.Locale

/**
 * Plan B: Read-only AccessibilityService UI tree reader.
 * Strictly read-only: NO auto-click, NO performAction, NO gesture dispatch.
 */
class ScreenReaderService : AccessibilityService() {

    private var lastParseElapsedMs: Long = 0L
    private var consecutiveEmptyReads: Int = 0

    private val ignoredPackages = setOf(
        "com.android.systemui",
        "com.miui.home",
        "com.android.launcher",
        "com.google.android.inputmethod.latin",
        "com.miui.securitycenter"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityCaptureBus.isServiceConnected = true
        AccessibilityCaptureBus.onSnapshotRequested = {
            inspectActiveWindow(trigger = "PLAN_B_SNAPSHOT", force = true)
        }
        Log.i(LogTags.ACCESSIBILITY, "ScreenReaderService connected (read-only, gestures disabled).")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!AccessibilityCaptureBus.isListening) return
        val pkg = event?.packageName?.toString().orEmpty()
        if (!shouldInspectPackage(pkg)) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastParseElapsedMs < MIN_PARSE_INTERVAL_MS) return

        inspectActiveWindow(trigger = "PLAN_B_EVENT:$pkg", force = false)
    }

    private fun shouldInspectPackage(pkg: String): Boolean {
        if (pkg.isBlank() || pkg in ignoredPackages) return false
        val target = AccessibilityCaptureBus.targetPackageName
        if (target.isNotBlank()) {
            return pkg == target
        }
        // When no specific target package is set, ignore our own app to avoid reading SetupActivity controls
        return pkg != packageName
    }

    private fun findApplicationRoot(): AccessibilityNodeInfo? {
        // When an Overlay HUD is active, MIUI/Android 13 may focus the overlay window;
        // scanning TYPE_APPLICATION windows guarantees we always read the game/app underneath.
        val appWindows = windows
        if (!appWindows.isNullOrEmpty()) {
            for (win in appWindows) {
                if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = win.root ?: continue
                    val pkg = root.packageName?.toString().orEmpty()
                    if (shouldInspectPackage(pkg)) {
                        return root
                    }
                }
            }
        }
        return rootInActiveWindow
    }

    private fun inspectActiveWindow(trigger: String, force: Boolean) {
        val root = findApplicationRoot() ?: return
        val rootPkg = root.packageName?.toString().orEmpty()
        if (!force && !shouldInspectPackage(rootPkg)) return
        if (force && (rootPkg in ignoredPackages || (AccessibilityCaptureBus.targetPackageName.isBlank() && rootPkg == packageName))) {
            return
        }

        lastParseElapsedMs = SystemClock.elapsedRealtime()
        val startNanos = SystemClock.elapsedRealtimeNanos()
        val traceId = LatencyTracker.startTrace(trigger)

        when (val outcome = NodeTreeParser.parse(root, traceId)) {
            is NodeTreeParser.ParseOutcome.QuestionFound -> {
                consecutiveEmptyReads = 0
                val parseMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0
                LatencyTracker.markStage(
                    traceId,
                    "PLAN_B_NODE_HIT",
                    String.format(
                        Locale.US,
                        "pkg=%s format=%s opts=%d parse=%.2fms",
                        rootPkg,
                        outcome.question.format.name,
                        outcome.question.options.size,
                        parseMs
                    )
                )
                AccessibilityCaptureBus.emit(
                    CaptureResult.Success(
                        question = outcome.question,
                        captureDurationMs = parseMs
                    )
                )
            }

            is NodeTreeParser.ParseOutcome.FallbackToOcr -> {
                // Avoid premature fallback during a 1-frame app-switch animation unless Canvas/Unity is explicitly detected
                if (!outcome.isCanvasDetected) {
                    consecutiveEmptyReads++
                    if (consecutiveEmptyReads < 2) return
                }
                consecutiveEmptyReads = 0
                val parseMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0
                val reason = if (outcome.isCanvasDetected) {
                    FallbackReason.CANVAS_DETECTED
                } else {
                    FallbackReason.NO_READABLE_NODES
                }
                LatencyTracker.endTrace(
                    traceId,
                    "PLAN_B_FALLBACK",
                    String.format(
                        Locale.US,
                        "pkg=%s reason=%s nodes=%d parse=%.2fms",
                        rootPkg,
                        reason.name,
                        outcome.nodeCount,
                        parseMs
                    )
                )
                AccessibilityCaptureBus.emit(
                    CaptureResult.FallbackRequired(
                        fromSource = SourceType.PLAN_B_ACCESSIBILITY,
                        reason = reason,
                        elapsedMs = parseMs
                    )
                )
            }

            NodeTreeParser.ParseOutcome.Ignored -> {
                // If an app (e.g. Unity/Flutter/custom canvas) repeatedly emits UI events with no readable
                // question text, cascade to Plan C (OCR) instead of staying stuck in Plan B.
                consecutiveEmptyReads++
                if (consecutiveEmptyReads >= 2) {
                    consecutiveEmptyReads = 0
                    val parseMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000.0
                    LatencyTracker.endTrace(
                        traceId,
                        "PLAN_B_FALLBACK",
                        String.format(Locale.US, "pkg=%s reason=NO_READABLE_NODES(ignored_x2) parse=%.2fms", rootPkg, parseMs)
                    )
                    AccessibilityCaptureBus.emit(
                        CaptureResult.FallbackRequired(
                            fromSource = SourceType.PLAN_B_ACCESSIBILITY,
                            reason = FallbackReason.NO_READABLE_NODES,
                            elapsedMs = parseMs
                        )
                    )
                }
            }
        }
    }

    override fun onInterrupt() {
        Log.w(LogTags.ACCESSIBILITY, "ScreenReaderService interrupted.")
    }

    override fun onDestroy() {
        AccessibilityCaptureBus.isServiceConnected = false
        AccessibilityCaptureBus.isListening = false
        AccessibilityCaptureBus.onSnapshotRequested = null
        super.onDestroy()
    }

    companion object {
        private const val MIN_PARSE_INTERVAL_MS = 120L
    }
}
