package com.quizassistant.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.quizassistant.R
import com.quizassistant.core.model.LlmAnswer
import com.quizassistant.core.model.LlmTier
import com.quizassistant.core.telemetry.LatencyTracker
import com.quizassistant.core.telemetry.LogTags
import java.util.Locale

/**
 * Manages the always-on-top, ultra-lightweight transparent HUD overlay.
 * Uses pure Android Views + WindowManager (TYPE_APPLICATION_OVERLAY) for <5ms update latency.
 * Supports toggling FLAG_NOT_TOUCHABLE so touches pass straight through to the game underneath.
 */
class OverlayManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var hudView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var tvStatus: TextView? = null
    private var tvLatency: TextView? = null
    private var tvFastAnswer: TextView? = null
    private var tvAccurateAnswer: TextView? = null
    private var tvGroq70Answer: TextView? = null
    private var tvH2TextAnswer: TextView? = null
    private var tvH2VisionLowAnswer: TextView? = null
    private var tvH2VisionAnswer: TextView? = null
    private var btnHudTrigger: TextView? = null

    var onManualTriggerClick: (() -> Unit)? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    @Volatile
    var isTouchLocked: Boolean = false
        private set

    @Volatile
    var isManualMode: Boolean = false
        private set

    @SuppressLint("ClickableViewAccessibility")
    fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            Log.w(LogTags.OVERLAY, "Cannot show overlay: SYSTEM_ALERT_WINDOW permission missing.")
            return false
        }
        if (isShowing) return true

        runOnMain {
            if (isShowing) return@runOnMain

            val view = LayoutInflater.from(context).inflate(R.layout.overlay_hud, null)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                buildWindowFlags(touchLocked = isTouchLocked && !isManualMode),
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 24
                y = 140
            }

            setupDragListener(view, params)

            try {
                windowManager.addView(view, params)
                hudView = view
                layoutParams = params
                tvStatus = view.findViewById(R.id.tvHudStatus)
                tvLatency = view.findViewById(R.id.tvHudLatency)
                tvFastAnswer = view.findViewById(R.id.tvFastAnswer)
                tvAccurateAnswer = view.findViewById(R.id.tvAccurateAnswer)
                tvGroq70Answer = view.findViewById(R.id.tvGroq70Answer)
                tvH2TextAnswer = view.findViewById(R.id.tvH2TextAnswer)
                tvH2VisionLowAnswer = view.findViewById(R.id.tvH2VisionLowAnswer)
                tvH2VisionAnswer = view.findViewById(R.id.tvH2VisionAnswer)
                btnHudTrigger = view.findViewById<TextView>(R.id.btnHudTrigger).apply {
                    visibility = if (isManualMode) View.VISIBLE else View.GONE
                    setOnClickListener { onManualTriggerClick?.invoke() }
                }
                isShowing = true
                Log.i(LogTags.OVERLAY, "Overlay HUD attached to WindowManager.")
            } catch (e: Exception) {
                Log.e(LogTags.OVERLAY, "Failed to attach overlay view", e)
            }
        }
        return true
    }

    fun hide() {
        runOnMain {
            val view = hudView ?: return@runOnMain
            try {
                windowManager.removeViewImmediate(view)
            } catch (e: Exception) {
                Log.w(LogTags.OVERLAY, "Error removing overlay view", e)
            } finally {
                hudView = null
                layoutParams = null
                tvStatus = null
                tvLatency = null
                tvFastAnswer = null
                tvAccurateAnswer = null
                tvGroq70Answer = null
                tvH2TextAnswer = null
                tvH2VisionLowAnswer = null
                tvH2VisionAnswer = null
                btnHudTrigger = null
                isShowing = false
                Log.i(LogTags.OVERLAY, "Overlay HUD removed.")
            }
        }
    }

    fun setTouchLocked(locked: Boolean) {
        isTouchLocked = locked
        runOnMain {
            val view = hudView ?: return@runOnMain
            val params = layoutParams ?: return@runOnMain
            params.flags = buildWindowFlags(touchLocked = locked && !isManualMode)
            windowManager.updateViewLayout(view, params)
            tvStatus?.text = if (isManualMode) {
                "MANUEL • 🔍 SOR'a bas"
            } else if (locked) {
                "KİLİTLİ • Dokunma Geçer"
            } else {
                "AÇIK • Sürüklenebilir"
            }
            Log.i(LogTags.OVERLAY, "Overlay touchLocked=$locked manualMode=$isManualMode")
        }
    }

    fun setManualMode(enabled: Boolean) {
        isManualMode = enabled
        runOnMain {
            btnHudTrigger?.visibility = if (enabled) View.VISIBLE else View.GONE
            val view = hudView ?: return@runOnMain
            val params = layoutParams ?: return@runOnMain
            // In manual mode, keep HUD touchable so the 🔍 SOR button is always clickable
            params.flags = buildWindowFlags(touchLocked = isTouchLocked && !enabled)
            windowManager.updateViewLayout(view, params)
            tvStatus?.text = if (enabled) "MANUEL • 🔍 SOR'a bas" else "OTOMATİK • Aktif"
            Log.i(LogTags.OVERLAY, "Overlay manualMode=$enabled")
        }
    }

    fun updateStatus(statusText: String, latencyMs: Double? = null) {
        runOnMain {
            tvStatus?.text = statusText
            if (latencyMs != null) {
                tvLatency?.text = String.format(Locale.US, "%.1f ms", latencyMs)
            }
        }
    }

    fun renderAnswer(answer: LlmAnswer) {
        val dispatchStart = SystemClock.elapsedRealtimeNanos()
        runOnMain {
            val msTag = String.format(Locale.US, "(%.0fms)", answer.latencyMs)
            when (answer.tier) {
                LlmTier.FAST -> {
                    tvFastAnswer?.visibility = View.VISIBLE
                    tvFastAnswer?.text = "⚡ ${answer.answerText} $msTag"
                    tvLatency?.text = String.format(Locale.US, "%.0f ms", answer.latencyMs)
                    tvStatus?.text = "${answer.modelLabel} • ${if (isTouchLocked) "KİLİTLİ" else "AÇIK"}"
                }

                LlmTier.ACCURATE -> {
                    tvAccurateAnswer?.visibility = View.VISIBLE
                    tvAccurateAnswer?.text = "🎯 ${answer.answerText} $msTag"
                }

                LlmTier.GROQ_70B -> {
                    tvGroq70Answer?.visibility = View.VISIBLE
                    tvGroq70Answer?.text = "⚡G70 ${answer.answerText} $msTag"
                    tvLatency?.text = String.format(Locale.US, "%.0f ms", answer.latencyMs)
                }

                LlmTier.HYDROGEN_TEXT -> {
                    tvH2TextAnswer?.visibility = View.VISIBLE
                    tvH2TextAnswer?.text = "⚡H2 ${answer.answerText} $msTag"
                    tvLatency?.text = String.format(Locale.US, "%.0f ms", answer.latencyMs)
                }

                LlmTier.HYDROGEN_VISION_LOW -> {
                    tvH2VisionLowAnswer?.visibility = View.VISIBLE
                    tvH2VisionLowAnswer?.text = "🎯H2-L ${answer.answerText} $msTag"
                }

                LlmTier.HYDROGEN_VISION -> {
                    tvH2VisionAnswer?.visibility = View.VISIBLE
                    tvH2VisionAnswer?.text = "🎯H2-M ${answer.answerText} $msTag"
                }

                LlmTier.HYDROGEN_HIGH, LlmTier.GEMINI_NEON -> Unit
            }
            val uiMs = (SystemClock.elapsedRealtimeNanos() - dispatchStart) / 1_000_000.0
            LatencyTracker.markStage(
                answer.traceId,
                "HUD_${answer.tier.name}",
                String.format(Locale.US, "ui_draw=%.2fms text=%s", uiMs, answer.answerText)
            )
        }
    }

    fun clearAnswers(statusText: String = "Dinleniyor...") {
        runOnMain {
            tvStatus?.text = statusText
            tvLatency?.text = "—"
            tvFastAnswer?.text = "⚡ ..."
            tvAccurateAnswer?.text = "🎯 ..."
            if (tvGroq70Answer?.visibility == View.VISIBLE) {
                tvGroq70Answer?.text = "⚡G70 ..."
            }
            if (tvH2TextAnswer?.visibility == View.VISIBLE) {
                tvH2TextAnswer?.text = "⚡H2 ..."
            }
            if (tvH2VisionLowAnswer?.visibility == View.VISIBLE) {
                tvH2VisionLowAnswer?.text = "🎯H2-L ..."
            }
            if (tvH2VisionAnswer?.visibility == View.VISIBLE) {
                tvH2VisionAnswer?.text = "🎯H2-M ..."
            }
        }
    }

    private fun buildWindowFlags(touchLocked: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (touchLocked) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragListener(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        view.setOnTouchListener { _, event ->
            if (isTouchLocked) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(view, params)
                    true
                }

                else -> false
            }
        }
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }
}
