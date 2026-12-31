package com.example.collagemaker.canvas

import kotlinx.serialization.Serializable

@Serializable
data class CellTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotationDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false
) {
    companion object {
        const val MIN_SCALE = 1f
        const val MAX_SCALE = 6f

        val IDENTITY = CellTransform()
    }
}
