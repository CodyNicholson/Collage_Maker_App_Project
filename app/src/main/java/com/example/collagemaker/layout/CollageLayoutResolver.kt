package com.example.collagemaker.layout

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

sealed interface CellShape {
    data class RoundedRectShape(
        val rect: CellRect,
        val cornerRadiusPx: Float
    ) : CellShape

    data class RoundedPolygonShape(
        val vertices: List<NormPoint>,
        val cornerRadiusPx: Float
    ) : CellShape
}

data class ResolvedCell(
    val slotIndex: Int,
    val bounds: CellRect,
    val shape: CellShape
)

data class DividerHandle(
    val splitId: String,
    val dividerIndex: Int,
    val axis: SplitAxis,
    val hitRect: CellRect,
    val visualRect: CellRect,
    val parentSpanPx: Float,
    val availableSpanPx: Float,
    val minWeightFraction: Float,
    val currentWeights: List<Float>,
    val defaultWeights: List<Float> = currentWeights
)

data class PolygonEdgeHandle(
    val edgeId: String,
    val vertexKeyA: String,
    val vertexKeyB: String,
    val startPx: NormPoint,
    val endPx: NormPoint,
    val midPx: NormPoint,
    val normalPx: NormPoint,
    val hitThicknessPx: Float,
    val contentRect: CellRect
)

data class DividerAdjustResult(
    val weights: List<Float>,
    val snappedToEqual: Boolean
)

data class ResolvedLayout(
    val canvasWidth: Float,
    val canvasHeight: Float,
    val outerMarginPx: Float,
    val innerGutterPx: Float,
    val cornerRadiusPx: Float,
    val cells: List<ResolvedCell>,
    val dividers: List<DividerHandle>,
    val polygonEdges: List<PolygonEdgeHandle> = emptyList()
) {
    fun cellForSlot(slotIndex: Int): ResolvedCell? =
        cells.firstOrNull { it.slotIndex == slotIndex }
}

object CollageLayoutResolver {

    const val DEFAULT_MIN_HIT_THICKNESS_PX = 48f
    private const val BOUNDARY_EPSILON = 1e-4f
    private const val PARALLEL_EPSILON = 1e-5f
    private const val SNAP_TO_EQUAL_THRESHOLD = 0.015f
    private const val MIN_POLY_COORD = 0.12f
    private const val MAX_POLY_COORD = 0.88f
    private const val MIN_POLY_EDGE_LENGTH = 0.06f
    private const val MIN_POLY_SIGNED_AREA = 0.015f
    private const val MIN_POLY_CELL_PX = 20f

    fun vertexKey(pt: NormPoint): String =
        String.format(Locale.US, "%.4f,%.4f", pt.x, pt.y)

    /**
     * Computes the signed shoelace sum in Y-down screen coordinates:
     * `sum((next.x - curr.x) * (next.y + curr.y))`.
     * Negative values indicate clockwise winding in Y-down coordinates.
     */
    fun shoelaceSignedSum(vertices: List<NormPoint>): Float {
        if (vertices.size < 3) return 0f
        var sum = 0f
        for (i in vertices.indices) {
            val curr = vertices[i]
            val next = vertices[(i + 1) % vertices.size]
            sum += (next.x - curr.x) * (next.y + curr.y)
        }
        return sum
    }

    fun resolve(
        template: LayoutTemplate,
        canvasWidth: Float,
        canvasHeight: Float,
        style: LayoutStyle = template.defaultStyle,
        splitWeightOverrides: Map<String, List<Float>> = emptyMap(),
        polygonVertexOverrides: Map<String, NormPoint> = emptyMap(),
        minHitThicknessPx: Float = DEFAULT_MIN_HIT_THICKNESS_PX
    ): ResolvedLayout {
        val clampedStyle = style.clamped()
        val minDim = min(canvasWidth, canvasHeight).coerceAtLeast(1f)
        val outerMarginPx = clampedStyle.outerMarginFactor * minDim
        val innerGutterPx = clampedStyle.innerGutterFactor * minDim
        val cornerRadiusPx = clampedStyle.cornerRadiusFactor * minDim

        val contentRect = CellRect(
            left = outerMarginPx,
            top = outerMarginPx,
            right = (canvasWidth - outerMarginPx).coerceAtLeast(outerMarginPx + 1f),
            bottom = (canvasHeight - outerMarginPx).coerceAtLeast(outerMarginPx + 1f)
        )

        val cells = ArrayList<ResolvedCell>(template.slotCount)
        val dividers = ArrayList<DividerHandle>()
        val polygonEdges = ArrayList<PolygonEdgeHandle>()

        when (val geometry = template.geometry) {
            is LayoutGeometry.SplitTree -> {
                resolveSplitNode(
                    node = geometry.root,
                    rect = contentRect,
                    gutterPx = innerGutterPx,
                    cornerRadiusPx = cornerRadiusPx,
                    splitWeightOverrides = splitWeightOverrides,
                    minHitThicknessPx = minHitThicknessPx,
                    outCells = cells,
                    outDividers = dividers
                )
            }

            is LayoutGeometry.PolygonSet -> {
                val resolvedVertexSets = ArrayList<Pair<PolygonSlot, List<NormPoint>>>(geometry.cells.size)
                for (slot in geometry.cells) {
                    val deformedVerts = slot.vertices.map { orig ->
                        polygonVertexOverrides[vertexKey(orig)] ?: orig
                    }
                    resolvedVertexSets.add(slot to deformedVerts)

                    val pixelPoly = offsetPolygonInPixelSpace(
                        origNormalizedVertices = slot.vertices,
                        normalizedVertices = deformedVerts,
                        contentRect = contentRect,
                        gutterPx = innerGutterPx
                    )
                    val bounds = computeBounds(pixelPoly)
                    cells.add(
                        ResolvedCell(
                            slotIndex = slot.slotIndex,
                            bounds = bounds,
                            shape = CellShape.RoundedPolygonShape(
                                vertices = pixelPoly,
                                cornerRadiusPx = cornerRadiusPx
                            )
                        )
                    )
                }

                // Auto-detect shared internal edges between distinct polygon cells for dragging.
                detectSharedPolygonEdges(
                    resolvedVertexSets = resolvedVertexSets,
                    contentRect = contentRect,
                    hitThicknessPx = maxOf(innerGutterPx, minHitThicknessPx),
                    outEdges = polygonEdges
                )
            }
        }

        cells.sortBy { it.slotIndex }

        return ResolvedLayout(
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            outerMarginPx = outerMarginPx,
            innerGutterPx = innerGutterPx,
            cornerRadiusPx = cornerRadiusPx,
            cells = cells,
            dividers = dividers,
            polygonEdges = polygonEdges
        )
    }

    private fun resolveSplitNode(
        node: SplitNode,
        rect: CellRect,
        gutterPx: Float,
        cornerRadiusPx: Float,
        splitWeightOverrides: Map<String, List<Float>>,
        minHitThicknessPx: Float,
        outCells: MutableList<ResolvedCell>,
        outDividers: MutableList<DividerHandle>
    ) {
        when (node) {
            is SplitNode.Leaf -> {
                outCells.add(
                    ResolvedCell(
                        slotIndex = node.slotIndex,
                        bounds = rect,
                        shape = CellShape.RoundedRectShape(
                            rect = rect,
                            cornerRadiusPx = cornerRadiusPx
                        )
                    )
                )
            }

            is SplitNode.Split -> {
                val count = node.children.size
                if (count == 0) return
                if (count == 1) {
                    resolveSplitNode(
                        node = node.children.first(),
                        rect = rect,
                        gutterPx = gutterPx,
                        cornerRadiusPx = cornerRadiusPx,
                        splitWeightOverrides = splitWeightOverrides,
                        minHitThicknessPx = minHitThicknessPx,
                        outCells = outCells,
                        outDividers = outDividers
                    )
                    return
                }

                val defaultWeights = normalizeWeights(node.weights, count)
                val override = splitWeightOverrides[node.id]
                val rawWeights = if (override != null && override.size == count && override.all { it > 0f && it.isFinite() }) {
                    override
                } else {
                    node.weights
                }
                val weights = normalizeWeights(rawWeights, count)

                val totalGutter = gutterPx * (count - 1)
                val parentSpan = when (node.axis) {
                    SplitAxis.HORIZONTAL -> rect.width
                    SplitAxis.VERTICAL -> rect.height
                }
                val availableSpan = (parentSpan - totalGutter).coerceAtLeast(count.toFloat())
                val effectiveGutter = if (parentSpan > count.toFloat()) {
                    ((parentSpan - availableSpan) / (count - 1)).coerceAtLeast(0f)
                } else {
                    0f
                }

                var cursor = when (node.axis) {
                    SplitAxis.HORIZONTAL -> rect.left
                    SplitAxis.VERTICAL -> rect.top
                }

                for (i in 0 until count) {
                    val childSpan = availableSpan * weights[i]
                    val childRect = when (node.axis) {
                        SplitAxis.HORIZONTAL -> CellRect(
                            left = cursor,
                            top = rect.top,
                            right = if (i == count - 1) rect.right else cursor + childSpan,
                            bottom = rect.bottom
                        )

                        SplitAxis.VERTICAL -> CellRect(
                            left = rect.left,
                            top = cursor,
                            right = rect.right,
                            bottom = if (i == count - 1) rect.bottom else cursor + childSpan
                        )
                    }

                    resolveSplitNode(
                        node = node.children[i],
                        rect = childRect,
                        gutterPx = gutterPx,
                        cornerRadiusPx = cornerRadiusPx,
                        splitWeightOverrides = splitWeightOverrides,
                        minHitThicknessPx = minHitThicknessPx,
                        outCells = outCells,
                        outDividers = outDividers
                    )

                    if (i < count - 1) {
                        val gapStart = cursor + childSpan
                        val gapEnd = gapStart + effectiveGutter
                        val gapCenter = (gapStart + gapEnd) * 0.5f
                        val hitThickness = maxOf(effectiveGutter, minHitThicknessPx)
                        val halfHit = hitThickness * 0.5f

                        val (visualRect, hitRect) = when (node.axis) {
                            SplitAxis.HORIZONTAL -> {
                                CellRect(gapStart, rect.top, gapEnd, rect.bottom) to
                                    CellRect(gapCenter - halfHit, rect.top, gapCenter + halfHit, rect.bottom)
                            }

                            SplitAxis.VERTICAL -> {
                                CellRect(rect.left, gapStart, rect.right, gapEnd) to
                                    CellRect(rect.left, gapCenter - halfHit, rect.right, gapCenter + halfHit)
                            }
                        }

                        outDividers.add(
                            DividerHandle(
                                splitId = node.id,
                                dividerIndex = i,
                                axis = node.axis,
                                hitRect = hitRect,
                                visualRect = visualRect,
                                parentSpanPx = parentSpan,
                                availableSpanPx = availableSpan,
                                minWeightFraction = node.minWeightFraction,
                                currentWeights = weights,
                                defaultWeights = defaultWeights
                            )
                        )
                    }

                    cursor += childSpan + effectiveGutter
                }
            }
        }
    }

    /**
     * Adjusts the adjacent weight pair `[dividerIndex, dividerIndex + 1]` by [deltaFraction]
     * while respecting `minWeightFraction` and keeping the total weight sum invariant.
     */
    fun adjustDividerWeights(
        currentWeights: List<Float>,
        dividerIndex: Int,
        deltaFraction: Float,
        minWeightFraction: Float
    ): List<Float> = adjustDividerWeightsWithSnap(
        currentWeights = currentWeights,
        dividerIndex = dividerIndex,
        deltaFraction = deltaFraction,
        minWeightFraction = minWeightFraction,
        enableSnap = false
    ).weights

    fun adjustDividerWeightsWithSnap(
        currentWeights: List<Float>,
        dividerIndex: Int,
        deltaFraction: Float,
        minWeightFraction: Float,
        enableSnap: Boolean = true
    ): DividerAdjustResult {
        if (dividerIndex !in 0 until currentWeights.lastIndex) {
            return DividerAdjustResult(currentWeights, false)
        }
        val normalized = normalizeWeights(currentWeights, currentWeights.size).toMutableList()
        val pairSum = normalized[dividerIndex] + normalized[dividerIndex + 1]
        val clampedMin = minOf(minWeightFraction, pairSum * 0.5f)
        var newLeft = (normalized[dividerIndex] + deltaFraction)
            .coerceIn(clampedMin, pairSum - clampedMin)

        var snapped = false
        val equalPoint = pairSum * 0.5f
        if (enableSnap && abs(newLeft - equalPoint) <= SNAP_TO_EQUAL_THRESHOLD) {
            newLeft = equalPoint
            snapped = true
        }
        normalized[dividerIndex] = newLeft
        normalized[dividerIndex + 1] = pairSum - newLeft
        return DividerAdjustResult(normalized, snapped)
    }

    /**
     * Safely drags a shared internal polygon edge by `(deltaNormX, deltaNormY)` starting from
     * [startOverrides]. Uses boundary constraints and binary search to prevent cell collapse or inversion.
     */
    fun adjustPolygonEdge(
        template: LayoutTemplate,
        startOverrides: Map<String, NormPoint>,
        handle: PolygonEdgeHandle,
        deltaNormX: Float,
        deltaNormY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        style: LayoutStyle = template.defaultStyle
    ): Map<String, NormPoint> {
        val polySet = template.geometry as? LayoutGeometry.PolygonSet ?: return startOverrides
        val origByKey = HashMap<String, NormPoint>()
        for (slot in polySet.cells) {
            for (v in slot.vertices) {
                origByKey.putIfAbsent(vertexKey(v), v)
            }
        }
        val origA = origByKey[handle.vertexKeyA] ?: return startOverrides
        val origB = origByKey[handle.vertexKeyB] ?: return startOverrides
        val startA = startOverrides[handle.vertexKeyA] ?: origA
        val startB = startOverrides[handle.vertexKeyB] ?: origB

        fun buildCandidate(t: Float): Map<String, NormPoint> {
            val next = startOverrides.toMutableMap()
            next[handle.vertexKeyA] = movePolygonVertex(origA, startA, deltaNormX * t, deltaNormY * t)
            next[handle.vertexKeyB] = movePolygonVertex(origB, startB, deltaNormX * t, deltaNormY * t)
            return next
        }

        val fullCandidate = buildCandidate(1f)
        if (isValidPolygonOverrides(polySet, fullCandidate, canvasWidth, canvasHeight, style)) {
            return fullCandidate
        }

        // Binary-search largest valid fraction t in [0, 1]
        var lo = 0f
        var hi = 1f
        var best = startOverrides
        repeat(8) {
            val mid = (lo + hi) * 0.5f
            val cand = buildCandidate(mid)
            if (isValidPolygonOverrides(polySet, cand, canvasWidth, canvasHeight, style)) {
                best = cand
                lo = mid
            } else {
                hi = mid
            }
        }
        return best
    }

    private fun movePolygonVertex(
        orig: NormPoint,
        start: NormPoint,
        dx: Float,
        dy: Float
    ): NormPoint {
        val onLeft = abs(orig.x) <= BOUNDARY_EPSILON
        val onRight = abs(orig.x - 1f) <= BOUNDARY_EPSILON
        val onTop = abs(orig.y) <= BOUNDARY_EPSILON
        val onBottom = abs(orig.y - 1f) <= BOUNDARY_EPSILON

        val onXBoundary = onLeft || onRight
        val onYBoundary = onTop || onBottom

        return when {
            onXBoundary && onYBoundary -> orig // Outer corner stays pinned
            onXBoundary -> NormPoint(orig.x, (start.y + dy).coerceIn(MIN_POLY_COORD, MAX_POLY_COORD))
            onYBoundary -> NormPoint((start.x + dx).coerceIn(MIN_POLY_COORD, MAX_POLY_COORD), orig.y)
            else -> NormPoint(
                (start.x + dx).coerceIn(MIN_POLY_COORD, MAX_POLY_COORD),
                (start.y + dy).coerceIn(MIN_POLY_COORD, MAX_POLY_COORD)
            )
        }
    }

    private fun isValidPolygonOverrides(
        polySet: LayoutGeometry.PolygonSet,
        overrides: Map<String, NormPoint>,
        canvasWidth: Float,
        canvasHeight: Float,
        style: LayoutStyle
    ): Boolean {
        val clamped = style.clamped()
        val minDim = min(canvasWidth, canvasHeight).coerceAtLeast(1f)
        val margin = clamped.outerMarginFactor * minDim
        val contentW = (canvasWidth - margin * 2f).coerceAtLeast(1f)
        val contentH = (canvasHeight - margin * 2f).coerceAtLeast(1f)

        for (cell in polySet.cells) {
            val verts = cell.vertices.map { overrides[vertexKey(it)] ?: it }
            if (verts.size < 3) return false
            if (verts.any { it.x !in 0f..1f || it.y !in 0f..1f }) return false
            if (shoelaceSignedSum(verts) > -MIN_POLY_SIGNED_AREA) return false

            for (i in verts.indices) {
                val a = verts[i]
                val b = verts[(i + 1) % verts.size]
                if (hypot(b.x - a.x, b.y - a.y) < MIN_POLY_EDGE_LENGTH) return false
            }

            val bounds = computeBounds(verts)
            if (bounds.width * contentW < MIN_POLY_CELL_PX || bounds.height * contentH < MIN_POLY_CELL_PX) {
                return false
            }
        }
        return true
    }

    private fun detectSharedPolygonEdges(
        resolvedVertexSets: List<Pair<PolygonSlot, List<NormPoint>>>,
        contentRect: CellRect,
        hitThicknessPx: Float,
        outEdges: MutableList<PolygonEdgeHandle>
    ) {
        data class EdgeRef(
            val slotIndex: Int,
            val keyA: String,
            val keyB: String,
            val posA: NormPoint,
            val posB: NormPoint
        )

        val byUnorderedPair = LinkedHashMap<String, MutableList<EdgeRef>>()

        for ((slot, deformed) in resolvedVertexSets) {
            val origVerts = slot.vertices
            val n = origVerts.size
            for (i in 0 until n) {
                val j = (i + 1) % n
                val oA = origVerts[i]
                val oB = origVerts[j]
                if (isOuterBoundaryEdge(oA, oB)) continue

                val kA = vertexKey(oA)
                val kB = vertexKey(oB)
                val pairId = if (kA <= kB) "$kA|$kB" else "$kB|$kA"

                val list = byUnorderedPair.getOrPut(pairId) { mutableListOf() }
                list.add(EdgeRef(slot.slotIndex, kA, kB, deformed[i], deformed[j]))
            }
        }

        for ((pairId, refs) in byUnorderedPair) {
            val distinctSlots = refs.map { it.slotIndex }.toSet()
            if (distinctSlots.size < 2) continue

            val first = refs.first()
            val startPx = NormPoint(
                x = contentRect.left + first.posA.x * contentRect.width,
                y = contentRect.top + first.posA.y * contentRect.height
            )
            val endPx = NormPoint(
                x = contentRect.left + first.posB.x * contentRect.width,
                y = contentRect.top + first.posB.y * contentRect.height
            )
            val dx = endPx.x - startPx.x
            val dy = endPx.y - startPx.y
            val len = hypot(dx, dy)
            if (len <= PARALLEL_EPSILON) continue

            val midPx = NormPoint((startPx.x + endPx.x) * 0.5f, (startPx.y + endPx.y) * 0.5f)
            val normalPx = NormPoint(-dy / len, dx / len)

            outEdges.add(
                PolygonEdgeHandle(
                    edgeId = pairId,
                    vertexKeyA = first.keyA,
                    vertexKeyB = first.keyB,
                    startPx = startPx,
                    endPx = endPx,
                    midPx = midPx,
                    normalPx = normalPx,
                    hitThicknessPx = hitThicknessPx,
                    contentRect = contentRect
                )
            )
        }
    }

    private fun normalizeWeights(weights: List<Float>, expectedSize: Int): List<Float> {
        if (weights.size != expectedSize) return List(expectedSize) { 1f / expectedSize }
        val sum = weights.sum()
        if (!sum.isFinite() || sum <= 0f) return List(expectedSize) { 1f / expectedSize }
        return weights.map { it / sum }
    }

    private fun offsetPolygonInPixelSpace(
        origNormalizedVertices: List<NormPoint>,
        normalizedVertices: List<NormPoint>,
        contentRect: CellRect,
        gutterPx: Float
    ): List<NormPoint> {
        val n = normalizedVertices.size
        if (n < 3) return emptyList()

        val pixelVerts = normalizedVertices.map { pt ->
            NormPoint(
                x = contentRect.left + pt.x * contentRect.width,
                y = contentRect.top + pt.y * contentRect.height
            )
        }

        if (gutterPx <= 0.01f) {
            return pixelVerts
        }

        // Compute shifted lines for each edge. Only internal edges shift inward by gutterPx / 2.
        val halfGutter = gutterPx * 0.5f
        val linePoints = ArrayList<NormPoint>(n)
        val lineDirs = ArrayList<NormPoint>(n)

        for (i in 0 until n) {
            val j = (i + 1) % n
            val nA = origNormalizedVertices[i]
            val nB = origNormalizedVertices[j]
            val pA = pixelVerts[i]
            val pB = pixelVerts[j]

            val dx = pB.x - pA.x
            val dy = pB.y - pA.y
            val len = hypot(dx, dy)
            if (len <= PARALLEL_EPSILON) {
                linePoints.add(pA)
                lineDirs.add(NormPoint(1f, 0f))
                continue
            }

            val isOuterBoundary = isOuterBoundaryEdge(nA, nB)
            val offset = if (isOuterBoundary) 0f else halfGutter

            // Inward normal for clockwise Y-down polygon: (-dy / len, dx / len)
            val nx = -dy / len
            val ny = dx / len

            linePoints.add(NormPoint(pA.x + nx * offset, pA.y + ny * offset))
            lineDirs.add(NormPoint(dx / len, dy / len))
        }

        val result = ArrayList<NormPoint>(n)
        for (i in 0 until n) {
            val prev = (i - 1 + n) % n
            val intersected = intersectLines(
                p1 = linePoints[prev],
                d1 = lineDirs[prev],
                p2 = linePoints[i],
                d2 = lineDirs[i]
            )
            result.add(intersected ?: linePoints[i])
        }

        // Guard against extreme gutter inversion on very tiny triangles/cells
        val origSigned = shoelaceSignedSum(pixelVerts)
        val offsetSigned = shoelaceSignedSum(result)
        return if (origSigned < 0f && offsetSigned < -1f) {
            result
        } else {
            // Fall back to shrinking gently toward centroid so bounds stay valid and non-inverted
            val cx = pixelVerts.map { it.x }.average().toFloat()
            val cy = pixelVerts.map { it.y }.average().toFloat()
            val shrink = 0.85f
            pixelVerts.map { v -> NormPoint(cx + (v.x - cx) * shrink, cy + (v.y - cy) * shrink) }
        }
    }

    private fun isOuterBoundaryEdge(a: NormPoint, b: NormPoint): Boolean {
        val onLeft = abs(a.x) <= BOUNDARY_EPSILON && abs(b.x) <= BOUNDARY_EPSILON
        val onRight = abs(a.x - 1f) <= BOUNDARY_EPSILON && abs(b.x - 1f) <= BOUNDARY_EPSILON
        val onTop = abs(a.y) <= BOUNDARY_EPSILON && abs(b.y) <= BOUNDARY_EPSILON
        val onBottom = abs(a.y - 1f) <= BOUNDARY_EPSILON && abs(b.y - 1f) <= BOUNDARY_EPSILON
        return onLeft || onRight || onTop || onBottom
    }

    private fun intersectLines(
        p1: NormPoint,
        d1: NormPoint,
        p2: NormPoint,
        d2: NormPoint
    ): NormPoint? {
        val denom = d1.x * d2.y - d1.y * d2.x
        if (abs(denom) <= PARALLEL_EPSILON) return null
        val diffX = p2.x - p1.x
        val diffY = p2.y - p1.y
        val t = (diffX * d2.y - diffY * d2.x) / denom
        if (!t.isFinite()) return null
        return NormPoint(p1.x + d1.x * t, p1.y + d1.y * t)
    }

    private fun computeBounds(vertices: List<NormPoint>): CellRect {
        if (vertices.isEmpty()) return CellRect(0f, 0f, 0f, 0f)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (v in vertices) {
            if (v.x < minX) minX = v.x
            if (v.y < minY) minY = v.y
            if (v.x > maxX) maxX = v.x
            if (v.y > maxY) maxY = v.y
        }
        return CellRect(minX, minY, maxX, maxY)
    }
}
