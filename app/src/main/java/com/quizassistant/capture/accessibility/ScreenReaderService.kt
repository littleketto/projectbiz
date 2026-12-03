package com.quizassistant.capture.accessibility

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.quizassistant.core.telemetry.LogTags

/**
 * Plan B: Read-only AccessibilityService stub registered in Phase 1.
 * Auto-click / gesture dispatch is strictly disabled in XML and code.
 * Full AccessibilityNodeInfo parser will be implemented in Phase 3.
 */
class ScreenReaderService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Implemented in Phase 3
    }

    override fun onInterrupt() {
        Log.d(LogTags.ACCESSIBILITY, "ScreenReaderService interrupted.")
    }
}
