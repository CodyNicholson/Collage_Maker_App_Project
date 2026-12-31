package com.example.collagemaker.canvas

sealed interface ActiveEdgeState {
    data class SplitDivider(
        val splitId: String,
        val dividerIndex: Int
    ) : ActiveEdgeState

    data class PolygonEdge(
        val edgeId: String
    ) : ActiveEdgeState
}
