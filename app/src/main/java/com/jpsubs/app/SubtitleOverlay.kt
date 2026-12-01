package com.jpsubs.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/** Floating subtitle box drawn on top of every app. Drag it up or down to move it. */
class SubtitleOverlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val lines = ArrayDeque<String>()
    private var view: TextView? = null
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = Settings.overlayY(ctx)
    }
    private val hideRunnable = Runnable {
        lines.clear()
        view?.visibility = View.GONE
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() = main.post {
        if (view != null) return@post
        val dp = ctx.resources.displayMetrics.density
        val tv = TextView(ctx).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Settings.textSize(ctx).toFloat())
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 0f, 0xFF000000.toInt())
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.92).toInt()
            background = GradientDrawable().apply {
                setColor(0xAA000000.toInt())
                cornerRadius = 12 * dp
            }
            visibility = View.GONE
        }
        // Drag vertically to reposition; position is remembered.
        var startY = 0f
        var startParamY = 0
        tv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startY = e.rawY; startParamY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.y = (startParamY - (e.rawY - startY)).toInt().coerceAtLeast(0)
                    wm.updateViewLayout(v, params); true
                }
                MotionEvent.ACTION_UP -> { Settings.setOverlayY(ctx, params.y); true }
                else -> false
            }
        }
        wm.addView(tv, params)
        view = tv
    }

    /** Show a status message (e.g. "Loading model…"). */
    fun status(text: String) = main.post {
        view?.let { it.text = text; it.visibility = View.VISIBLE }
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, 4000)
    }

    /** Add a new subtitle line; keeps the last two lines visible. */
    fun add(text: String) = main.post {
        val v = view ?: return@post
        if (lines.lastOrNull() == text) return@post
        lines.addLast(text)
        while (lines.size > 2) lines.removeFirst()
        v.text = lines.joinToString("\n")
        v.visibility = View.VISIBLE
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, 7000)
    }

    fun remove() = main.post {
        main.removeCallbacks(hideRunnable)
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }
}
