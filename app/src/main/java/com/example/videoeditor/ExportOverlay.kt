package com.example.videoeditor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A frozen copy of one overlay that is safe to draw on Transformer's GL thread. */
class ExportLayer private constructor(
    private val overlay: Overlay,
    private val width: Float,
    private val height: Float,
    private val bitmap: Bitmap?,
    private val lottie: LottieDrawable?
) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val box = RectF(-width / 2f, -height / 2f, width / 2f, height / 2f)

    fun isVisibleAt(timeMs: Long) = timeMs in overlay.startMs..overlay.endMs

    /** [ratio] converts preview pixels to output video pixels. */
    fun draw(canvas: Canvas, timeMs: Long, stageWidth: Int, stageHeight: Int, ratio: Float) {
        val pose = overlay.poseAt(timeMs, stageWidth, stageHeight, animate = true) ?: return
        if (pose.alpha <= 0f || pose.scale <= 0f) return

        val save = canvas.save()
        canvas.translate(pose.x * ratio, pose.y * ratio)
        canvas.rotate(overlay.rotation)
        canvas.scale(pose.scale * ratio, pose.scale * ratio)
        val alpha = (pose.alpha * 255).roundToInt()

        bitmap?.let {
            paint.alpha = alpha
            canvas.drawBitmap(it, null, box, paint)
        }
        lottie?.let { drawable ->
            drawable.progress = overlay.lottieProgress(timeMs)
            drawable.alpha = alpha
            canvas.translate(box.left, box.top)
            drawable.draw(canvas)
        }
        canvas.restoreToCount(save)
    }

    companion object {
        private const val MAX_RASTER = 2048f

        /** Call on the main thread after the view has been laid out. */
        fun from(overlay: Overlay, ratio: Float): ExportLayer? {
            val view: View = overlay.view
            if (view.width == 0 || view.height == 0) return null

            val composition = (view as? LottieAnimationView)?.composition
            if (composition != null) {
                val drawable = LottieDrawable()
                drawable.setComposition(composition)
                // Fit the composition inside the view box, like the preview does.
                val source = composition.bounds
                val fit = min(
                    view.width.toFloat() / source.width(),
                    view.height.toFloat() / source.height()
                )
                val w = (source.width() * fit).roundToInt()
                val h = (source.height() * fit).roundToInt()
                drawable.bounds = Rect(0, 0, w, h)
                return ExportLayer(overlay, w.toFloat(), h.toFloat(), null, drawable)
            }

            // Rasterise text and images at output resolution so they stay sharp.
            val largest = max(view.width, view.height).toFloat()
            val density = min(ratio * overlay.scale, MAX_RASTER / largest).coerceAtLeast(1f)
            val bitmap = Bitmap.createBitmap(
                ceil(view.width * density).toInt(),
                ceil(view.height * density).toInt(),
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.TRANSPARENT)
            canvas.scale(density, density)
            view.draw(canvas)
            return ExportLayer(overlay, view.width.toFloat(), view.height.toFloat(), bitmap, null)
        }
    }
}

/** Draws every layer into one transparent frame the size of the output video. */
@OptIn(markerClass = [UnstableApi::class])
class LayersOverlay(
    private val layers: List<ExportLayer>,
    private val trimStartMs: Long,
    private val stageWidth: Int,
    private val stageHeight: Int,
    outputWidth: Int,
    outputHeight: Int
) : BitmapOverlay() {

    private val frame = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(frame)
    private val ratio = outputWidth.toFloat() / stageWidth
    private var blank = true

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        // Export timestamps start at zero at the trim point.
        val timeMs = trimStartMs + presentationTimeUs / 1000
        val visible = layers.filter { it.isVisibleAt(timeMs) }
        if (visible.isEmpty() && blank) return frame

        // Changing the bitmap bumps its generation id, which makes Media3 re-upload it.
        frame.eraseColor(Color.TRANSPARENT)
        visible.forEach { it.draw(canvas, timeMs, stageWidth, stageHeight, ratio) }
        blank = visible.isEmpty()
        return frame
    }
}
