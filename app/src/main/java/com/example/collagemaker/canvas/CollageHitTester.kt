package com.example.collagemaker.canvas

import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import com.example.collagemaker.layout.DividerHandle
import com.example.collagemaker.layout.NormPoint
import com.example.collagemaker.layout.PolygonEdgeHandle
import com.example.collagemaker.layout.ResolvedLayout
import com.example.collagemaker.layout.SplitAxis
import com.example.collagemaker.layout.toAndroidPath
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

sealed interface CollageHit {
    data class Divider(val handle: DividerHandle, val isOnGrabPill: Boolean) : CollageHit
    data class PolygonEdge(val handle: PolygonEdgeHandle, val isOnGrabPill: Boolean) : CollageHit
    data class Cell(val slotIndex: Int) : CollageHit
    data object None : CollageHit
}

/**
 * Priority hit-tester built from a [ResolvedLayout]:
 * 1. Closest split-tree `DividerHandle` (breaking ties by distance to center line)
 * 2. Closest shared internal `PolygonEdgeHandle`
 * 3. Exact polygon / rounded-rect cell region via `android.graphics.Region`
 */
class CollageHitTester(val layout: ResolvedLayout) {

    private data class CellEntry(
        val slotIndex: Int,
        val path: Path,
        val region: Region
    )

    private val entries: List<CellEntry> = buildList(layout.cells.size) {
        val boundsF = RectF()
        val clip = Region()
        for (cell in layout.cells) {
            val path = cell.shape.toAndroidPath()
            path.computeBounds(boundsF, true)
            clip.set(
                floor(boundsF.left).toInt(),
                floor(boundsF.top).toInt(),
                ceil(boundsF.right).toInt(),
                ceil(boundsF.bottom).toInt()
            )
            val region = Region()
            region.setPath(path, clip)
            add(CellEntry(cell.slotIndex, path, region))
        }
    }

    fun pathForSlot(slotIndex: Int): Path? =
        entries.firstOrNull { it.slotIndex == slotIndex }?.path

    fun hitTest(x: Float, y: Float): CollageHit {
        // 1. Check split-tree dividers, preferring the closest center line at intersections.
        var bestDivider: DividerHandle? = null
        var bestDividerDist = Float.POSITIVE_INFINITY
        for (divider in layout.dividers) {
            if (!divider.hitRect.contains(x, y)) continue
            val dist = when (divider.axis) {
                SplitAxis.HORIZONTAL -> abs(x - divider.visualRect.centerX)
                SplitAxis.VERTICAL -> abs(y - divider.visualRect.centerY)
            }
            if (dist < bestDividerDist) {
                bestDividerDist = dist
                bestDivider = divider
            }
        }
        if (bestDivider != null) {
            val onPill = hypot(x - bestDivider.visualRect.centerX, y - bestDivider.visualRect.centerY) <= GRAB_PILL_HIT_RADIUS_PX
            return CollageHit.Divider(bestDivider, isOnGrabPill = onPill)
        }

        // 2. Check shared internal polygon edges.
        var bestEdge: PolygonEdgeHandle? = null
        var bestEdgeDist = Float.POSITIVE_INFINITY
        for (edge in layout.polygonEdges) {
            val halfHit = edge.hitThicknessPx * 0.5f
            val dist = pointToSegmentDistance(x, y, edge.startPx, edge.endPx)
            if (dist <= halfHit && dist < bestEdgeDist) {
                bestEdgeDist = dist
                bestEdge = edge
            }
        }
        if (bestEdge != null) {
            val onPill = hypot(x - bestEdge.midPx.x, y - bestEdge.midPx.y) <= GRAB_PILL_HIT_RADIUS_PX
            return CollageHit.PolygonEdge(bestEdge, isOnGrabPill = onPill)
        }

        // 3. Exact cell hit test.
        val cell = hitTestCellOnly(x, y)
        return if (cell != null) CollageHit.Cell(cell) else CollageHit.None
    }

    fun hitTestCellOnly(x: Float, y: Float): Int? {
        val ix = x.toInt()
        val iy = y.toInt()
        for (i in entries.lastIndex downTo 0) {
            if (entries[i].region.contains(ix, iy)) {
                return entries[i].slotIndex
            }
        }
        return null
    }

    private fun pointToSegmentDistance(
        px: Float,
        py: Float,
        a: NormPoint,
        b: NormPoint
    ): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-5f) return hypot(px - a.x, py - a.y)
        val t = (((px - a.x) * dx + (py - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = a.x + dx * t
        val projY = a.y + dy * t
        return hypot(px - projX, py - projY)
    }

    companion object {
        private const val GRAB_PILL_HIT_RADIUS_PX = 56f
    }
}
