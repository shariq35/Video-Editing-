package com.example.videoeditor

import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter

/** Effects work in both ExoPlayer (preview) and Transformer (export, Part 3). */
@OptIn(markerClass = [UnstableApi::class])
enum class VideoFilter(val label: String) {
    NONE("Original"),
    GRAYSCALE("Black & white"),
    SEPIA("Sepia"),
    WARM("Warm"),
    COOL("Cool"),
    VIVID("Vivid"),
    BRIGHT("Bright"),
    CONTRAST("High contrast");

    fun effects(): List<Effect> = when (this) {
        NONE -> emptyList()
        GRAYSCALE -> listOf(RgbFilter.createGrayscaleFilter())
        SEPIA -> listOf(RgbFilter.createGrayscaleFilter(), rgb(1.2f, 1.0f, 0.8f))
        WARM -> listOf(rgb(1.15f, 1.02f, 0.85f))
        COOL -> listOf(rgb(0.85f, 1.0f, 1.18f))
        VIVID -> listOf(HslAdjustment.Builder().adjustSaturation(35f).build())
        BRIGHT -> listOf(Brightness(0.12f))
        CONTRAST -> listOf(Contrast(0.3f))
    }

    private fun rgb(red: Float, green: Float, blue: Float): Effect =
        RgbAdjustment.Builder()
            .setRedScale(red)
            .setGreenScale(green)
            .setBlueScale(blue)
            .build()
}
