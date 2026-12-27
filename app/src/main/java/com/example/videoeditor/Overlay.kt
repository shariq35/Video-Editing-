package com.example.videoeditor

import android.view.View
import android.view.animation.BounceInterpolator

enum class OverlayKind { TEXT, IMAGE, LOTTIE }

enum class OverlayAnimation(val label: String) {
    NONE("None"), ZOOM("Zoom in"), BOUNCE("Bounce"), SLIDE("Slide in"), FADE("Fade in / out")
}

data class OverlayPose(
    val x: Float,
    val y: Float,
    val scale: Float,
    val alpha: Float
)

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

    /** Computes position, scale and alpha at [timeMs]. Returns null if outside [startMs..endMs]. */
    fun poseAt(timeMs: Long, stageWidth: Int, stageHeight: Int, animate: Boolean): OverlayPose? {
        if (timeMs !in startMs..endMs) return null

        var alpha = 1f
        var zoom = 1f
        var offsetX = 0f
        var offsetY = 0f

        if (animate) {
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

        return OverlayPose(
            x = centerX * stageWidth + offsetX,
            y = centerY * stageHeight + offsetY,
            scale = scale * zoom,
            alpha = alpha
        )
    }

    /** Returns normalized Lottie playback progress (0f..1f) at [timeMs]. */
    fun lottieProgress(timeMs: Long): Float {
        if (loopMs <= 0f) return 0f
        val elapsed = (timeMs - startMs).coerceAtLeast(0L).toFloat()
        return (elapsed % loopMs) / loopMs
    }

    /** Sets the view's transform for [timeMs]. [editing] shows it without animation. */
    fun apply(timeMs: Long, stageWidth: Int, stageHeight: Int, editing: Boolean) {
        val pose = poseAt(timeMs, stageWidth, stageHeight, animate = !editing)
        view.visibility = if (pose != null) View.VISIBLE else View.INVISIBLE
        if (pose == null) return

        view.alpha = pose.alpha
        view.scaleX = pose.scale
        view.scaleY = pose.scale
        view.rotation = rotation
        view.translationX = pose.x - view.width / 2f
        view.translationY = pose.y - view.height / 2f
    }

    private companion object {
        const val ANIMATION_MS = 700L
        val bounce = BounceInterpolator()
    }
}
