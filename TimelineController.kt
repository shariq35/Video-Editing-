package com.example.videoeditor

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import com.example.videoeditor.databinding.ActivityEditorBinding
import kotlin.math.roundToInt

/**
 * Draws the tracks and keeps them aligned with the fixed centre playhead.
 * All positions passed in and out are relative to the trim start.
 */
@SuppressLint("ClickableViewAccessibility")
class TimelineController(
    private val binding: ActivityEditorBinding,
    private val onScrubStart: () -> Unit,
    private val onScrub: (Long) -> Unit,
    private val onOverlayClick: (Overlay) -> Unit
) {
    private val context = binding.root.context
    private val density = context.resources.displayMetrics.density
    private val pxPerMs = 60f * density / 1000f
    private var scrubbing = false
    private var durationMs = 0L

    init {
        binding.timelineContent.minimumWidth = 0
        binding.timelineScroll.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_MOVE
            ) {
                if (!scrubbing) onScrubStart()
                scrubbing = true
            }
            false // let the scroll view scroll and fling as usual
        }
        binding.timelineScroll.setOnScrollChangeListener { _, scrollX, _, _, _ ->
            if (scrubbing) onScrub((scrollX / pxPerMs).toLong().coerceIn(0L, durationMs))
        }
    }

    /** Stops any fling and hands the scroll position back to playback. */
    fun stopScrubbing() {
        scrubbing = false
        binding.timelineScroll.fling(0)
    }

    fun follow(positionMs: Long) {
        if (!scrubbing) binding.timelineScroll.scrollTo((positionMs * pxPerMs).roundToInt(), 0)
    }

    fun rebuild(trimStartMs: Long, trimEndMs: Long, overlays: List<Overlay>) {
        durationMs = trimEndMs - trimStartMs
        val half = binding.timelineScroll.width / 2
        binding.timelineContent.minimumWidth = half * 2 + (durationMs * pxPerMs).roundToInt()

        listOf(
            binding.timeRuler, binding.trackVideo, binding.trackOverlay,
            binding.trackText, binding.trackAudio
        ).forEach { it.removeAllViews() }
        if (durationMs <= 0) return

        addRuler(half)
        addBlock(binding.trackVideo, half, 0, durationMs, "Video", 0xFF3D5AFE.toInt())

        overlays.forEach { overlay ->
            val from = (overlay.startMs - trimStartMs).coerceAtLeast(0L)
            val to = (overlay.endMs - trimStartMs).coerceAtMost(durationMs)
            if (to <= from) return@forEach
            val isText = overlay.kind == OverlayKind.TEXT
            val track = if (isText) binding.trackText else binding.trackOverlay
            val color = if (isText) 0xFFB0508F.toInt() else 0xFF8E5AD6.toInt()
            addBlock(track, half, from, to, overlay.label, color)
                .setOnClickListener { onOverlayClick(overlay) }
        }
    }

    private fun addRuler(half: Int) {
        // At most about 200 labels, however long the video is.
        val stepMs = maxOf(2000L, (durationMs / 200_000L + 1) * 1000L)
        var time = 0L
        while (time <= durationMs) {
            val label = TextView(context).apply {
                text = formatTime(time)
                textSize = 9f
                setTextColor(context.getColor(R.color.text_secondary))
            }
            val params = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            params.leftMargin = half + (time * pxPerMs).roundToInt()
            binding.timeRuler.addView(label, params)
            time += stepMs
        }
    }

    private fun addBlock(
        track: FrameLayout, half: Int, fromMs: Long, toMs: Long, title: String, color: Int
    ): TextView {
        val block = TextView(context).apply {
            text = title
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * density).toInt(), 0, (6 * density).toInt(), 0)
            setTextColor(context.getColor(R.color.text_primary))
            background = GradientDrawable().apply {
                setColor(color)
                cornerRadius = 6 * density
            }
        }
        val params = FrameLayout.LayoutParams(
            ((toMs - fromMs) * pxPerMs).roundToInt(), FrameLayout.LayoutParams.MATCH_PARENT
        )
        params.leftMargin = half + (fromMs * pxPerMs).roundToInt()
        track.addView(block, params)
        return block
    }
}

fun formatTime(ms: Long): String {
    val seconds = ms / 1000
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}
