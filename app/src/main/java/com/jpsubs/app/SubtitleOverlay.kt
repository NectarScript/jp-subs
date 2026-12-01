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
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Frosted-glass subtitle card floating above every app.
 *  - white line(s): final subtitles
 *  - soft italic line: live preview while the person is still talking
 * Drag it up/down to move it; the position is remembered.
 */
class SubtitleOverlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val dp = ctx.resources.displayMetrics.density
    private val finals = ArrayDeque<String>()
    private var card: LinearLayout? = null
    private lateinit var finalView: TextView
    private lateinit var liveView: TextView
    private lateinit var metaView: TextView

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
        y = Prefs.overlayY(ctx)
    }

    private val hide = Runnable {
        finals.clear()
        card?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction { card?.visibility = View.GONE }?.start()
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() = main.post {
        if (card != null) return@post
        val size = Prefs.textSize(ctx)
        fun tv(sizeSp: Float, color: Int, style: Int) = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            typeface = Typeface.create("sans-serif-medium", style)
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt())
            setLineSpacing(2 * dp, 1f)
        }
        finalView = tv(size, 0xFFFFFFFF.toInt(), Typeface.NORMAL)
        liveView = tv(size * 0.92f, 0xCCE9E4FF.toInt(), Typeface.ITALIC).apply { visibility = View.GONE }
        metaView = tv(10f, 0x99FFFFFF.toInt(), Typeface.NORMAL).apply { visibility = View.GONE }

        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            minimumWidth = (120 * dp).toInt()
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xB3221B3A.toInt(), 0xB30F0C1D.toInt())
            ).apply {
                cornerRadius = 22 * dp
                setStroke((1 * dp).toInt().coerceAtLeast(1), 0x40FFFFFF)
            }
            addView(finalView); addView(liveView); addView(metaView)
            visibility = View.GONE
            alpha = 0f
        }
        val maxW = (ctx.resources.displayMetrics.widthPixels * 0.9).toInt()
        finalView.maxWidth = maxW; liveView.maxWidth = maxW

        var startY = 0f
        var startParamY = 0
        c.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startY = e.rawY; startParamY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.y = (startParamY - (e.rawY - startY)).toInt().coerceAtLeast(0)
                    wm.updateViewLayout(v, params); true
                }
                MotionEvent.ACTION_UP -> { Prefs.setOverlayY(ctx, params.y); true }
                else -> false
            }
        }
        wm.addView(c, params)
        card = c
    }

    private fun reveal(timeoutMs: Long) {
        val c = card ?: return
        c.animate().cancel()
        if (c.visibility != View.VISIBLE) { c.visibility = View.VISIBLE }
        c.animate().alpha(1f).setDuration(150).start()
        main.removeCallbacks(hide)
        main.postDelayed(hide, timeoutMs)
    }

    /** Small status text such as "Listening". */
    fun status(text: String) = main.post {
        if (card == null) return@post
        finals.clear()
        finalView.text = text
        finalView.alpha = 0.85f
        finalView.visibility = View.VISIBLE
        liveView.visibility = View.GONE
        metaView.visibility = View.GONE
        reveal(2500)
    }

    /** Live preview of the line currently being spoken. */
    fun live(text: String) = main.post {
        if (card == null) return@post
        liveView.text = text
        liveView.visibility = View.VISIBLE
        if (finals.isEmpty()) finalView.visibility = View.GONE
        reveal(6000)
    }

    fun clearLive() = main.post {
        if (card == null) return@post
        liveView.visibility = View.GONE
        if (finals.isEmpty()) main.post(hide)
    }

    /** A finished subtitle line. Keeps the last two. delayMs < 0 hides the delay readout. */
    fun commit(text: String, delayMs: Long, computeMs: Long) = main.post {
        if (card == null) return@post
        finals.addLast(text)
        while (finals.size > 2) finals.removeFirst()
        finalView.text = finals.joinToString("\n")
        finalView.alpha = 1f
        finalView.visibility = View.VISIBLE
        liveView.visibility = View.GONE
        if (delayMs >= 0) {
            metaView.text = "%.1f s after speech · %.1f s processing".format(delayMs / 1000f, computeMs / 1000f)
            metaView.visibility = View.VISIBLE
        } else metaView.visibility = View.GONE
        reveal(6500)
    }

    fun remove() = main.post {
        main.removeCallbacks(hide)
        card?.let { runCatching { wm.removeView(it) } }
        card = null
    }
}
