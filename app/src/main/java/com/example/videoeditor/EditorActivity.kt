package com.example.videoeditor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Choreographer
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieComposition
import com.airbnb.lottie.LottieCompositionFactory
import com.example.videoeditor.databinding.ActivityEditorBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.RangeSlider
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(markerClass = [UnstableApi::class])
class EditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditorBinding
    private lateinit var player: ExoPlayer
    private lateinit var stage: OverlayStage
    private lateinit var timeline: TimelineController

    private var videoUri: Uri? = null
    private var sourceDurationMs = 0L
    private var trimStartMs = 0L
    private var trimEndMs = 0L
    private var filter = VideoFilter.NONE
    private var videoAspect = 0f
    private var iconShowsPause = false

    private val positionMs: Long
        get() = player.currentPosition.coerceIn(0L, (trimEndMs - trimStartMs).coerceAtLeast(0L))

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            renderFrame()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val pickVideo = registerForActivityResult(PickVisualMedia()) { uri ->
        uri?.let(::loadVideo)
    }
    private val pickImage = registerForActivityResult(PickVisualMedia()) { uri ->
        uri?.let(::addImage)
    }
    private val pickLottie = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::addLottieFile)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setUpPlayer()
        setUpStage()
        setUpTimeline()
        setUpButtons()
    }

    // region Setup

    private fun setUpPlayer() {
        player = ExoPlayer.Builder(this).build()
        player.setAudioAttributes(AudioAttributes.DEFAULT, true)
        binding.playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width == 0 || videoSize.height == 0) return
                videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                fitStage()
            }

            override fun onPlayerError(error: PlaybackException) {
                toast(getString(R.string.error_playback, error.errorCodeName))
            }
        })
    }

    private fun setUpStage() {
        stage = OverlayStage(this)
        stage.onTouchStarted = { player.pause() }
        // Above the video, below the import button.
        binding.previewContainer.addView(stage, 1, FrameLayout.LayoutParams(-1, -1))
        binding.previewContainer.addOnLayoutChangeListener { view, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) view.post { fitStage() }
        }
    }

    /** Matches the stage to the letterboxed video rectangle. */
    private fun fitStage() {
        val boxWidth = binding.previewContainer.width
        val boxHeight = binding.previewContainer.height
        if (videoAspect <= 0f || boxWidth == 0 || boxHeight == 0) return
        var width = boxWidth
        var height = (width / videoAspect).roundToInt()
        if (height > boxHeight) {
            height = boxHeight
            width = (height * videoAspect).roundToInt()
        }
        stage.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
    }

    private fun setUpTimeline() {
        timeline = TimelineController(
            binding,
            onScrubStart = {
                player.pause()
                stage.select(null)
            },
            onScrub = { player.seekTo(it) },
            onOverlayClick = { overlay ->
                player.pause()
                stage.select(overlay)
                seek((overlay.startMs - trimStartMs).coerceAtLeast(0L))
            }
        )
        binding.timelineScroll.addOnLayoutChangeListener { view, l, _, r, _, ol, _, or, _ ->
            if (r - l != or - ol) view.post { refreshTimeline() }
        }
    }

    private fun setUpButtons() = with(binding) {
        btnImport.setOnClickListener {
            pickVideo.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
        }
        btnPlayPause.setOnClickListener { requireVideo { togglePlayback() } }
        btnPrevious.setOnClickListener { requireVideo { seek(0L) } }
        btnNext.setOnClickListener { requireVideo { seek(trimEndMs - trimStartMs) } }
        btnTrim.setOnClickListener { requireVideo { showTrimDialog() } }
        btnText.setOnClickListener { requireVideo { showTextDialog() } }
        btnAnimate.setOnClickListener { requireVideo { showAnimateDialog() } }
        btnFilter.setOnClickListener { requireVideo { showFilterDialog() } }
        btnMusic.setOnClickListener { toast(getString(R.string.coming_in_part_3)) }
        btnExport.setOnClickListener { toast(getString(R.string.coming_in_part_3)) }
        btnUndo.isEnabled = false
        btnRedo.isEnabled = false
    }

    // endregion

    // region Playback

    private fun loadVideo(uri: Uri) {
        lifecycleScope.launch {
            val duration = withContext(Dispatchers.IO) { readDuration(uri) }
            if (duration < MIN_CLIP_MS) {
                toast(getString(R.string.error_video))
                return@launch
            }
            videoUri = uri
            sourceDurationMs = duration
            trimStartMs = 0L
            trimEndMs = duration
            filter = VideoFilter.NONE
            stage.clear()
            preparePlayer()

            binding.btnImport.setText(R.string.replace_video)
            binding.btnImport.layoutParams =
                (binding.btnImport.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = Gravity.TOP or Gravity.END
                }
        }
    }

    private fun readDuration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (e: RuntimeException) {
            0L
        } finally {
            retriever.release()
        }
    }

    private fun preparePlayer() {
        val uri = videoUri ?: return
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(trimStartMs)
            .setEndPositionMs(trimEndMs)
            .build()
        val item = MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping).build()

        player.stop()
        // Must be set before prepare() so the effects pipeline is created.
        player.setVideoEffects(filter.effects())
        player.setMediaItem(item)
        player.prepare()
        timeline.stopScrubbing()
        binding.txtDuration.text = formatTime(trimEndMs - trimStartMs)
        refreshTimeline()
    }

    private fun togglePlayback() {
        if (player.isPlaying) {
            player.pause()
            return
        }
        timeline.stopScrubbing()
        stage.select(null)
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
        player.play()
    }

    private fun seek(position: Long) {
        timeline.stopScrubbing()
        player.seekTo(position)
        timeline.follow(position)
    }

    private fun renderFrame() {
        if (videoUri == null) return
        val position = positionMs
        val playing = player.isPlaying
        binding.txtCurrentTime.text = formatTime(position)
        if (playing) timeline.follow(position)
        stage.render(trimStartMs + position, playing)

        if (playing != iconShowsPause) {
            iconShowsPause = playing
            binding.btnPlayPause.setIconResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            binding.btnPlayPause.contentDescription =
                getString(if (playing) R.string.pause else R.string.play)
        }
    }

    private fun refreshTimeline() {
        if (videoUri == null) return
        timeline.rebuild(trimStartMs, trimEndMs, stage.items)
        binding.timelineScroll.post { timeline.follow(positionMs) }
    }

    // endregion

    // region Trim and filter

    private fun showTrimDialog() {
        player.pause()
        val max = sourceDurationMs / 1000f
        val label = TextView(this).apply { gravity = Gravity.CENTER }
        val slider = RangeSlider(this).apply {
            valueFrom = 0f
            valueTo = max
            values = listOf(
                (trimStartMs / 1000f).coerceIn(0f, max),
                (trimEndMs / 1000f).coerceIn(0f, max)
            )
            setLabelFormatter { formatTime((it * 1000).toLong()) }
        }
        fun updateLabel() {
            val (from, to) = slider.values
            label.text = getString(
                R.string.trim_range,
                formatTime((from * 1000).toLong()),
                formatTime((to * 1000).toLong())
            )
        }
        updateLabel()
        slider.addOnChangeListener { _, _, _ -> updateLabel() }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), 0)
            addView(label)
            addView(slider)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tool_trim)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.apply) { _, _ ->
                val start = (slider.values[0] * 1000).toLong()
                val end = (slider.values[1] * 1000).toLong().coerceAtMost(sourceDurationMs)
                if (end - start < MIN_CLIP_MS) {
                    toast(getString(R.string.error_clip_too_short))
                } else {
                    trimStartMs = start
                    trimEndMs = end
                    preparePlayer()
                }
            }
            .show()
    }

    private fun showFilterDialog() {
        val options = VideoFilter.values()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tool_filter)
            .setSingleChoiceItems(
                options.map { it.label }.toTypedArray(), filter.ordinal
            ) { dialog, which ->
                filter = options[which]
                player.setVideoEffects(filter.effects())
                player.seekTo(player.currentPosition) // redraw the paused frame
                dialog.dismiss()
            }
            .show()
    }

    // endregion

    // region Overlays

    private fun showTextDialog() {
        player.pause()
        val input = EditText(this).apply { setHint(R.string.text_hint) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tool_text)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.add) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty()) addText(value)
            }
            .show()
    }

    private fun showAnimateDialog() {
        player.pause()
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        stage.selected?.let { overlay ->
            OverlayAnimation.values().forEach { animation ->
                actions.add(getString(R.string.animation_item, animation.label) to {
                    overlay.animation = animation
                    preview(overlay)
                })
            }
            actions.add(getString(R.string.end_here) to {
                overlay.endMs = (trimStartMs + positionMs).coerceAtLeast(overlay.startMs + MIN_CLIP_MS)
                refreshTimeline()
            })
            actions.add(getString(R.string.delete_layer) to {
                stage.remove(overlay)
                refreshTimeline()
            })
        }
        actions.add(getString(R.string.add_star) to { addBuiltInSticker() })
        actions.add(getString(R.string.add_image) to {
            pickImage.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        })
        actions.add(getString(R.string.add_lottie) to {
            pickLottie.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        })

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tool_animate)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .show()
    }

    private fun preview(overlay: Overlay) {
        seek((overlay.startMs - trimStartMs).coerceAtLeast(0L))
        stage.select(null)
        player.play()
    }

    private fun addText(value: String) {
        val view = TextView(this).apply {
            text = value
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setShadowLayer(8f, 2f, 2f, Color.BLACK)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        addOverlay(OverlayKind.TEXT, view, value)
    }

    private fun addImage(uri: Uri) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { runCatching { decodeImage(uri) }.getOrNull() }
            if (bitmap == null) {
                toast(getString(R.string.error_sticker))
                return@launch
            }
            val view = ImageView(this@EditorActivity).apply {
                setImageBitmap(bitmap)
                adjustViewBounds = true
                layoutParams = FrameLayout.LayoutParams(dp(140), dp(140))
            }
            addOverlay(OverlayKind.IMAGE, view, getString(R.string.image_layer))
        }
    }

    /** Decodes at no more than about 1024 px to keep memory use low. */
    private fun decodeImage(uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val largest = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize((largest / 1024).coerceAtLeast(1))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 1024).coerceAtLeast(1)
        }
        return contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private fun addBuiltInSticker() {
        lifecycleScope.launch {
            val composition = withContext(Dispatchers.IO) {
                LottieCompositionFactory.fromRawResSync(this@EditorActivity, R.raw.sticker_star).value
            }
            addLottie(composition)
        }
    }

    private fun addLottieFile(uri: Uri) {
        lifecycleScope.launch {
            val composition = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use {
                        LottieCompositionFactory.fromJsonInputStreamSync(it, uri.toString()).value
                    }
                }.getOrNull()
            }
            addLottie(composition)
        }
    }

    private fun addLottie(composition: LottieComposition?) {
        if (composition == null) {
            toast(getString(R.string.error_sticker))
            return
        }
        val view = LottieAnimationView(this).apply {
            setComposition(composition)
            layoutParams = FrameLayout.LayoutParams(dp(140), dp(140))
        }
        addOverlay(OverlayKind.LOTTIE, view, getString(R.string.sticker_layer)) {
            it.loopMs = composition.duration
        }
    }

    private fun addOverlay(
        kind: OverlayKind,
        view: android.view.View,
        label: String,
        configure: (Overlay) -> Unit = {}
    ) {
        var start = trimStartMs + positionMs
        if (start > trimEndMs - MIN_CLIP_MS) {
            start = (trimEndMs - DEFAULT_LAYER_MS).coerceAtLeast(trimStartMs)
        }
        val end = (start + DEFAULT_LAYER_MS).coerceAtMost(trimEndMs)
        val overlay = Overlay(kind, view, label, start, end)
        configure(overlay)
        stage.add(overlay)
        seek(start - trimStartMs)
        refreshTimeline()
    }

    // endregion

    private inline fun requireVideo(action: () -> Unit) {
        if (videoUri == null) toast(getString(R.string.import_first)) else action()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onStart() {
        super.onStart()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun onStop() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        player.pause()
        super.onStop()
    }

    override fun onDestroy() {
        binding.playerView.player = null
        player.release()
        super.onDestroy()
    }

    private companion object {
        const val MIN_CLIP_MS = 500L
        const val DEFAULT_LAYER_MS = 3000L
    }
}
