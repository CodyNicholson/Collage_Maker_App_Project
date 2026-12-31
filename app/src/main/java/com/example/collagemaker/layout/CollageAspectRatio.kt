package com.example.collagemaker.layout

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
enum class LayoutOrientation {
    PORTRAIT,
    SQUARE,
    LANDSCAPE,
    ANY
}

@Serializable
enum class CollageAspectRatio(
    val label: String,
    val widthUnits: Int,
    val heightUnits: Int
) {
    @SerialName("1:1")
    SQUARE("1:1", 1, 1),

    @SerialName("4:5")
    PORTRAIT_4_5("4:5", 4, 5),

    @SerialName("3:4")
    PORTRAIT_3_4("3:4", 3, 4),

    @SerialName("2:3")
    PORTRAIT_2_3("2:3", 2, 3),

    @SerialName("9:16")
    STORY_9_16("9:16", 9, 16),

    @SerialName("9:20")
    PHONE_9_20("9:20", 9, 20),

    @SerialName("4:3")
    CLASSIC_4_3("4:3", 4, 3),

    @SerialName("3:2")
    LANDSCAPE_3_2("3:2", 3, 2),

    @SerialName("16:9")
    WIDE_16_9("16:9", 16, 9),

    @SerialName("21:9")
    CINEMA_21_9("21:9", 21, 9);

    val ratio: Float
        get() = widthUnits.toFloat() / heightUnits.toFloat()

    val orientation: LayoutOrientation
        get() = when {
            ratio < 0.92f -> LayoutOrientation.PORTRAIT
            ratio > 1.08f -> LayoutOrientation.LANDSCAPE
            else -> LayoutOrientation.SQUARE
        }

    /**
     * Returns pixel `(width, height)` scaled so the longest edge equals [longEdgePx].
     */
    fun dimensionsForLongEdge(longEdgePx: Int): Pair<Int, Int> {
        require(longEdgePx > 0) { "longEdgePx must be positive, got $longEdgePx" }
        return if (widthUnits >= heightUnits) {
            val h = ((longEdgePx.toFloat() * heightUnits) / widthUnits).roundToInt().coerceAtLeast(1)
            longEdgePx to h
        } else {
            val w = ((longEdgePx.toFloat() * widthUnits) / heightUnits).roundToInt().coerceAtLeast(1)
            w to longEdgePx
        }
    }

    /**
     * Returns even pixel `(width, height)` rounded to multiples of 2 as required by
     * hardware H.264 / HEVC MediaCodec encoders.
     */
    fun videoDimensionsForLongEdge(longEdgePx: Int): Pair<Int, Int> {
        val (rawW, rawH) = dimensionsForLongEdge(longEdgePx)
        val evenW = ((rawW / 2) * 2).coerceAtLeast(2)
        val evenH = ((rawH / 2) * 2).coerceAtLeast(2)
        return evenW to evenH
    }
}
