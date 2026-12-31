package com.example.collagemaker.export

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface CollageBackground {
    @Serializable
    @SerialName("solid")
    data class Solid(
        val argb: Long
    ) : CollageBackground

    @Serializable
    @SerialName("linear_gradient")
    data class LinearGradient(
        val startArgb: Long,
        val endArgb: Long,
        val angleDegrees: Float = 45f
    ) : CollageBackground

    companion object {
        val WHITE = Solid(0xFFFFFFFFL)
        val BLACK = Solid(0xFF000000L)
        val CHARCOAL = Solid(0xFF1E2024L)
        val WARM_CREAM = Solid(0xFFF6F1E9L)
        val BLUSH = Solid(0xFFF5D5D8L)
        val SAGE = Solid(0xFFD5E4D8L)
        val SLATE = Solid(0xFFCBD5E1L)
        val SUNSET_GRADIENT = LinearGradient(0xFFFF7E5FL, 0xFFFEB47BL, 45f)
        val OCEAN_GRADIENT = LinearGradient(0xFF2193B0L, 0xFF6DD5EDL, 135f)
        val TWILIGHT_GRADIENT = LinearGradient(0xFF2C3E50L, 0xFFFD746CL, 45f)
        val STUDIO_DARK_GRADIENT = LinearGradient(0xFF1F2229L, 0xFF0F1013L, 180f)

        val PRESETS: List<CollageBackground> = listOf(
            WHITE,
            WARM_CREAM,
            BLACK,
            CHARCOAL,
            BLUSH,
            SAGE,
            SLATE,
            SUNSET_GRADIENT,
            OCEAN_GRADIENT,
            TWILIGHT_GRADIENT,
            STUDIO_DARK_GRADIENT
        )
    }
}
