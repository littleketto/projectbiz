package com.quizassistant.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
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
import com.quizassistant.core.telemetry.LogTags
import java.util.Locale

/**
 * Independent, draggable, manual-only floating HUD window used for:
 *  - HUD #2: 🔥 H2-HIGH (gemini-4-hydrogen, Vision, thinkingLevel=high)
 *  - HUD #3: 💎 NEON (gemini-4-neon, Vision, thinkingLevel=high)
 *
 * Completely isolated from the Main HUD and from other MiniTriggerHuds.
 */
class MiniTriggerHud(
    private val context: Context,
    private val title: String,
    private val buttonLabel: String,
    private val accentColor: Int,
    private val initialX: Int,
    private val initialY: Int
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: View? = null
    private var tvTitle: TextView? = null
    private var tvAnswer: TextView? = null
    private var btnTrigger: TextView? = null

    var onTriggerClick: (() -> Unit)? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    @SuppressLint("ClickableViewAccessibility")
    fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        if (isShowing) return true

        runOnMain {
            if (isShowing) return@runOnMain
            val view = LayoutInflater.from(context).inflate(R.layout.overlay_mini_hud, null)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initialX
                y = initialY
            }

            setupDragListener(view, params)

            try {
                windowManager.addView(view, params)
                rootView = view
                tvTitle = view.findViewById<TextView>(R.id.tvMiniTitle).apply {
                    text = title
                    setTextColor(accentColor)
                }
                btnTrigger = view.findViewById<TextView>(R.id.btnMiniTrigger).apply {
                    text = buttonLabel
                    setBackgroundColor(accentColor)
                    setOnClickListener { onTriggerClick?.invoke() }
                }
                tvAnswer = view.findViewById(R.id.tvMiniAnswer)
                isShowing = true
                Log.i(LogTags.OVERLAY, "MiniTriggerHud attached: $title")
            } catch (e: Exception) {
                Log.e(LogTags.OVERLAY, "Failed to attach MiniTriggerHud: $title", e)
            }
        }
        return true
    }

    fun hide() {
        runOnMain {
            val view = rootView ?: return@runOnMain
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
            } finally {
                rootView = null
                tvTitle = null
                tvAnswer = null
                btnTrigger = null
                isShowing = false
                Log.i(LogTags.OVERLAY, "MiniTriggerHud removed: $title")
            }
        }
    }

    fun setLoading(message: String = "Düşünüyor...") {
        runOnMain {
            tvAnswer?.text = message
        }
    }

    fun renderAnswer(answer: LlmAnswer) {
        runOnMain {
            val msTag = String.format(Locale.US, "(%.0fms)", answer.latencyMs)
            tvAnswer?.text = "${answer.answerText} $msTag"
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragListener(view: View, params: WindowManager.LayoutParams) {
        var initialPosX = 0
        var initialPosY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialPosX = params.x
                    initialPosY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    params.x = initialPosX + (event.rawX - initialTouchX).toInt()
                    params.y = initialPosY + (event.rawY - initialTouchY).toInt()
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
