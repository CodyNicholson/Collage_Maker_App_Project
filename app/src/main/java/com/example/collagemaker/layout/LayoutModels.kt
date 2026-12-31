package com.example.collagemaker.layout

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val LayoutJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "type"
}

@Serializable
data class NormPoint(
    val x: Float,
    val y: Float
)

@Serializable
enum class SplitAxis {
    HORIZONTAL,
    VERTICAL
}

@Serializable
sealed interface SplitNode {
    @Serializable
    @SerialName("split")
    data class Split(
        val id: String,
        val axis: SplitAxis,
        val weights: List<Float>,
        val children: List<SplitNode>,
        val minWeightFraction: Float = 0.12f
    ) : SplitNode

    @Serializable
    @SerialName("leaf")
    data class Leaf(
        val slotIndex: Int
    ) : SplitNode
}

@Serializable
data class PolygonSlot(
    val slotIndex: Int,
    val vertices: List<NormPoint>
)

@Serializable
sealed interface LayoutGeometry {
    @Serializable
    @SerialName("split_tree")
    data class SplitTree(
        val root: SplitNode
    ) : LayoutGeometry

    @Serializable
    @SerialName("polygon_set")
    data class PolygonSet(
        val cells: List<PolygonSlot>
    ) : LayoutGeometry
}

@Serializable
data class LayoutStyle(
    val outerMarginFactor: Float = 0.015f,
    val innerGutterFactor: Float = 0.012f,
    val cornerRadiusFactor: Float = 0.016f
) {
    fun clamped(): LayoutStyle = copy(
        outerMarginFactor = outerMarginFactor.coerceIn(0f, MAX_OUTER_MARGIN_FACTOR),
        innerGutterFactor = innerGutterFactor.coerceIn(0f, MAX_INNER_GUTTER_FACTOR),
        cornerRadiusFactor = cornerRadiusFactor.coerceIn(0f, MAX_CORNER_RADIUS_FACTOR)
    )

    companion object {
        const val MAX_OUTER_MARGIN_FACTOR = 0.06f
        const val MAX_INNER_GUTTER_FACTOR = 0.06f
        const val MAX_CORNER_RADIUS_FACTOR = 0.08f
    }
}

@Serializable
data class LayoutTemplate(
    val id: String,
    val displayName: String,
    val slotCount: Int,
    val category: String = "grid",
    val geometry: LayoutGeometry,
    val defaultStyle: LayoutStyle = LayoutStyle(),
    val preferredOrientation: LayoutOrientation = LayoutOrientation.ANY
)
