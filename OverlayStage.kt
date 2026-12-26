package com.example.videoeditor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.airbnb.lottie.LottieAnimationView
import kotlin.math.atan2
import kotlin.math.hypot

/** Sits exactly over the video frame. Handles select, drag, pinch-scale and rotate. */
class OverlayStage(context: Context) : FrameLayout(context) {

    private val overlays = mutableListOf<Overlay>()
    var selected: Overlay? = null
        private set
    var onTouchStarted: () -> Unit = {}

    private var lastX = 0f
    private var lastY = 0f
    private var startSpan = 0f
    private var startAngle = 0f
    private var startScale = 1f
    private var startRotation = 0f

    val items: List<Overlay> get() = overlays

    fun add(overlay: Overlay) {
        overlays.add(overlay)
        addView(
            overlay.view,
            overlay.view.layoutParams
                ?: LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        )
        (overlay.view.layoutParams as LayoutParams).gravity = Gravity.TOP or Gravity.LEFT
        select(overlay)
    }

    fun remove(overlay: Overlay) {
        if (selected == overlay) select(null)
        overlays.remove(overlay)
        removeView(overlay.view)
    }

    fun clear() {
        selected = null
        overlays.clear()
        removeAllViews()
    }

    fun select(overlay: Overlay?) {
        selected?.view?.foreground = null
        selected = overlay
        overlay?.view?.foreground = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke((2 * resources.displayMetrics.density).toInt(), context.getColor(R.color.accent))
        }
    }

    fun render(timeMs: Long, playing: Boolean) {
        overlays.forEach { overlay ->
            overlay.apply(timeMs, width, height, editing = !playing && overlay == selected)
            val view = overlay.view
            if (view is LottieAnimationView && overlay.loopMs > 0f) {
                val elapsed = (timeMs - overlay.startMs).coerceAtLeast(0L)
                view.progress = (elapsed % overlay.loopMs) / overlay.loopMs
            }
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onTouchStarted()
                select(findAt(event.x, event.y))
                lastX = event.x
                lastY = event.y
            }

            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                startSpan = span(event)
                startAngle = angle(event)
                startScale = selected?.scale ?: 1f
                startRotation = selected?.rotation ?: 0f
                lastX = (event.getX(0) + event.getX(1)) / 2f
                lastY = (event.getY(0) + event.getY(1)) / 2f
            }

            MotionEvent.ACTION_MOVE -> {
                val target = selected ?: return true
                val two = event.pointerCount >= 2
                val x = if (two) (event.getX(0) + event.getX(1)) / 2f else event.x
                val y = if (two) (event.getY(0) + event.getY(1)) / 2f else event.y
                if (width > 0 && height > 0) {
                    target.centerX = (target.centerX + (x - lastX) / width).coerceIn(0f, 1f)
                    target.centerY = (target.centerY + (y - lastY) / height).coerceIn(0f, 1f)
                }
                if (two && startSpan > 0f) {
                    target.scale = (startScale * span(event) / startSpan).coerceIn(0.25f, 6f)
                    target.rotation = startRotation + angle(event) - startAngle
                }
                lastX = x
                lastY = y
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // Continue dragging with the finger that stays down, without a jump.
                val remaining = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(remaining)
                lastY = event.getY(remaining)
                startSpan = 0f
            }
        }
        return true
    }

    private fun findAt(x: Float, y: Float): Overlay? = overlays.lastOrNull { overlay ->
        val view = overlay.view
        if (view.visibility != View.VISIBLE) return@lastOrNull false
        val inverse = Matrix()
        if (!view.matrix.invert(inverse)) return@lastOrNull false
        val point = floatArrayOf(x - view.left, y - view.top)
        inverse.mapPoints(point)
        point[0] >= 0 && point[0] <= view.width && point[1] >= 0 && point[1] <= view.height
    }

    private fun span(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))

    private fun angle(e: MotionEvent) = Math.toDegrees(
        atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())
    ).toFloat()
}
