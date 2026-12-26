package com.example.videoeditor

import android.view.View
import android.view.animation.BounceInterpolator

enum class OverlayKind { TEXT, IMAGE, LOTTIE }

enum class OverlayAnimation(val label: String) {
    NONE("None"), ZOOM("Zoom in"), BOUNCE("Bounce"), SLIDE("Slide in"), FADE("Fade in / out")
}

/**
 * One sticker or caption. Times are in SOURCE video milliseconds, so trimming does not
 * shift overlays against the picture. Position is normalised (0..1) to the video frame.
 */
class Overlay(
    val kind: OverlayKind,
    val view: View,
    val label: String,
    var startMs: Long,
    var endMs: Long
) {
    var animation = OverlayAnimation.NONE
    var centerX = 0.5f
    var centerY = 0.5f
    var scale = 1f
    var rotation = 0f

    /** Lottie composition length; 0 for other kinds. */
    var loopMs = 0f

    /** Sets the view's transform for [timeMs]. [editing] shows it without animation. */
    fun apply(timeMs: Long, stageWidth: Int, stageHeight: Int, editing: Boolean) {
        val visible = timeMs in startMs..endMs
        view.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        if (!visible) return

        var alpha = 1f
        var zoom = 1f
        var offsetX = 0f
        var offsetY = 0f

        if (!editing) {
            val length = (endMs - startMs).coerceAtLeast(1L)
            val window = minOf(ANIMATION_MS, length / 2).coerceAtLeast(1L)
            val enter = ((timeMs - startMs).toFloat() / window).coerceIn(0f, 1f)
            val exit = ((endMs - timeMs).toFloat() / window).coerceIn(0f, 1f)
            val eased = 1f - (1f - enter) * (1f - enter)

            when (animation) {
                OverlayAnimation.NONE -> Unit
                OverlayAnimation.ZOOM -> zoom = eased
                OverlayAnimation.BOUNCE ->
                    offsetY = -(1f - bounce.getInterpolation(enter)) * stageHeight * 0.4f
                OverlayAnimation.SLIDE -> offsetX = -(1f - eased) * stageWidth
                OverlayAnimation.FADE -> alpha = minOf(enter, exit)
            }
        }

        view.alpha = alpha
        view.scaleX = scale * zoom
        view.scaleY = scale * zoom
        view.rotation = rotation
        view.translationX = centerX * stageWidth - view.width / 2f + offsetX
        view.translationY = centerY * stageHeight - view.height / 2f + offsetY
    }

    private companion object {
        const val ANIMATION_MS = 700L
        val bounce = BounceInterpolator()
    }
}
