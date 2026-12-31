package com.example.collagemaker.canvas

import com.example.collagemaker.layout.CellRect
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

data class Point2D(
    val x: Float,
    val y: Float
)

/**
 * Pure-Kotlin 2x3 affine matrix:
 * | a  c  tx |
 * | b  d  ty |
 * | 0  0  1  |
 */
data class Matrix2D(
    val a: Float = 1f,
    val b: Float = 0f,
    val c: Float = 0f,
    val d: Float = 1f,
    val tx: Float = 0f,
    val ty: Float = 0f
) {
    fun mapPoint(x: Float, y: Float): Point2D = Point2D(
        x = a * x + c * y + tx,
        y = b * x + d * y + ty
    )

    fun invert(): Matrix2D? {
        val det = a * d - b * c
        if (abs(det) < 1e-12f || !det.isFinite()) return null
        val invDet = 1f / det
        val ia = d * invDet
        val ib = -b * invDet
        val ic = -c * invDet
        val id = a * invDet
        val itx = -(ia * tx + ic * ty)
        val ity = -(ib * tx + id * ty)
        return Matrix2D(ia, ib, ic, id, itx, ity)
    }

    /**
     * Returns values in `android.graphics.Matrix.setValues` row-major 3x3 order.
     */
    fun toRowMajor3x3(): FloatArray = floatArrayOf(
        a, c, tx,
        b, d, ty,
        0f, 0f, 1f
    )
}

data class FillMetrics(
    val reqWidth: Float,
    val reqHeight: Float,
    val baseScale: Float,
    val totalScale: Float,
    val cosTheta: Float,
    val sinTheta: Float
)

object CellMatrixEngine {

    fun normalizeRotation(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        var normalized = degrees % 360f
        if (normalized < 0f) normalized += 360f
        return normalized
    }

    fun computeFillMetrics(
        cellWidth: Float,
        cellHeight: Float,
        bitmapWidth: Float,
        bitmapHeight: Float,
        rotationDegrees: Float,
        scale: Float
    ): FillMetrics {
        val safeCellW = cellWidth.coerceAtLeast(1f)
        val safeCellH = cellHeight.coerceAtLeast(1f)
        val safeBmpW = bitmapWidth.coerceAtLeast(1f)
        val safeBmpH = bitmapHeight.coerceAtLeast(1f)

        val rad = Math.toRadians(rotationDegrees.toDouble())
        val cosTheta = cos(rad).toFloat()
        val sinTheta = sin(rad).toFloat()
        val absCos = abs(cosTheta)
        val absSin = abs(sinTheta)

        val reqW = safeCellW * absCos + safeCellH * absSin
        val reqH = safeCellW * absSin + safeCellH * absCos
        val baseScale = max(reqW / safeBmpW, reqH / safeBmpH)
        val clampedScale = scale.coerceIn(CellTransform.MIN_SCALE, CellTransform.MAX_SCALE)
        val totalScale = baseScale * clampedScale

        return FillMetrics(
            reqWidth = reqW,
            reqHeight = reqH,
            baseScale = baseScale,
            totalScale = totalScale,
            cosTheta = cosTheta,
            sinTheta = sinTheta
        )
    }

    /**
     * Clamps zoom scale to `[MIN_SCALE, MAX_SCALE]` and pan offsets in bitmap-local
     * rotated space (`-theta -> clamp -> +theta`) so no cell corner ever exposes empty background.
     */
    fun clampTransform(
        transform: CellTransform,
        cellWidth: Float,
        cellHeight: Float,
        bitmapWidth: Float,
        bitmapHeight: Float
    ): CellTransform {
        val safeCellW = cellWidth.coerceAtLeast(1f)
        val safeCellH = cellHeight.coerceAtLeast(1f)
        val safeBmpW = bitmapWidth.coerceAtLeast(1f)
        val safeBmpH = bitmapHeight.coerceAtLeast(1f)

        val clampedScale = if (transform.scale.isFinite()) {
            transform.scale.coerceIn(CellTransform.MIN_SCALE, CellTransform.MAX_SCALE)
        } else {
            CellTransform.MIN_SCALE
        }
        val normRotation = normalizeRotation(transform.rotationDegrees)

        val metrics = computeFillMetrics(
            cellWidth = safeCellW,
            cellHeight = safeCellH,
            bitmapWidth = safeBmpW,
            bitmapHeight = safeBmpH,
            rotationDegrees = normRotation,
            scale = clampedScale
        )

        val panX = (if (transform.offsetX.isFinite()) transform.offsetX else 0f) * safeCellW
        val panY = (if (transform.offsetY.isFinite()) transform.offsetY else 0f) * safeCellH

        // Rotate pan by -theta into bitmap-local axis-aligned space.
        val localPanX = panX * metrics.cosTheta + panY * metrics.sinTheta
        val localPanY = -panX * metrics.sinTheta + panY * metrics.cosTheta

        val maxLocalPanX = max(0f, (safeBmpW * metrics.totalScale - metrics.reqWidth) * 0.5f)
        val maxLocalPanY = max(0f, (safeBmpH * metrics.totalScale - metrics.reqHeight) * 0.5f)

        val clampedLocalX = localPanX.coerceIn(-maxLocalPanX, maxLocalPanX)
        val clampedLocalY = localPanY.coerceIn(-maxLocalPanY, maxLocalPanY)

        // Rotate clamped pan back by +theta into cell space.
        val clampedPanX = clampedLocalX * metrics.cosTheta - clampedLocalY * metrics.sinTheta
        val clampedPanY = clampedLocalX * metrics.sinTheta + clampedLocalY * metrics.cosTheta

        return transform.copy(
            scale = clampedScale,
            offsetX = clampedPanX / safeCellW,
            offsetY = clampedPanY / safeCellH,
            rotationDegrees = normRotation
        )
    }

    /**
     * Builds the affine transform mapping bitmap pixel coordinates `(0..bitmapW, 0..bitmapH)`
     * into canvas pixel coordinates covering [cellRect] with zero gaps.
     */
    fun buildMatrix(
        transform: CellTransform,
        cellRect: CellRect,
        bitmapWidth: Float,
        bitmapHeight: Float
    ): Matrix2D {
        val safeCellW = cellRect.width.coerceAtLeast(1f)
        val safeCellH = cellRect.height.coerceAtLeast(1f)
        val safeBmpW = bitmapWidth.coerceAtLeast(1f)
        val safeBmpH = bitmapHeight.coerceAtLeast(1f)

        val clamped = clampTransform(
            transform = transform,
            cellWidth = safeCellW,
            cellHeight = safeCellH,
            bitmapWidth = safeBmpW,
            bitmapHeight = safeBmpH
        )
        val metrics = computeFillMetrics(
            cellWidth = safeCellW,
            cellHeight = safeCellH,
            bitmapWidth = safeBmpW,
            bitmapHeight = safeBmpH,
            rotationDegrees = clamped.rotationDegrees,
            scale = clamped.scale
        )

        val sx = (if (clamped.flipHorizontal) -1f else 1f) * metrics.totalScale
        val sy = (if (clamped.flipVertical) -1f else 1f) * metrics.totalScale

        val cosT = metrics.cosTheta
        val sinT = metrics.sinTheta

        // M = T(cellCenter + pan) * R(theta) * S(sx, sy) * T(-bmpCenter)
        val a = cosT * sx
        val b = sinT * sx
        val c = -sinT * sy
        val d = cosT * sy

        val panX = clamped.offsetX * safeCellW
        val panY = clamped.offsetY * safeCellH

        val bmpCx = safeBmpW * 0.5f
        val bmpCy = safeBmpH * 0.5f

        val tx = cellRect.centerX + panX - (a * bmpCx + c * bmpCy)
        val ty = cellRect.centerY + panY - (b * bmpCx + d * bmpCy)

        return Matrix2D(a, b, c, d, tx, ty)
    }

    /**
     * Applies incremental zoom, rotation, and pan around [focalX], [focalY] in canvas space,
     * keeping the bitmap point underneath the focal point anchored before clamping.
     */
    fun applyFocalZoomAndPan(
        current: CellTransform,
        cellRect: CellRect,
        bitmapWidth: Float,
        bitmapHeight: Float,
        focalX: Float,
        focalY: Float,
        zoomFactor: Float,
        panDeltaX: Float,
        panDeltaY: Float,
        rotationDeltaDegrees: Float = 0f
    ): CellTransform {
        val safeCellW = cellRect.width.coerceAtLeast(1f)
        val safeCellH = cellRect.height.coerceAtLeast(1f)
        val safeBmpW = bitmapWidth.coerceAtLeast(1f)
        val safeBmpH = bitmapHeight.coerceAtLeast(1f)

        val oldClamped = clampTransform(current, safeCellW, safeCellH, safeBmpW, safeBmpH)
        val oldMetrics = computeFillMetrics(
            cellWidth = safeCellW,
            cellHeight = safeCellH,
            bitmapWidth = safeBmpW,
            bitmapHeight = safeBmpH,
            rotationDegrees = oldClamped.rotationDegrees,
            scale = oldClamped.scale
        )

        val newScale = (oldClamped.scale * zoomFactor)
            .coerceIn(CellTransform.MIN_SCALE, CellTransform.MAX_SCALE)
        val newRotation = normalizeRotation(oldClamped.rotationDegrees + rotationDeltaDegrees)
        val newMetrics = computeFillMetrics(
            cellWidth = safeCellW,
            cellHeight = safeCellH,
            bitmapWidth = safeBmpW,
            bitmapHeight = safeBmpH,
            rotationDegrees = newRotation,
            scale = newScale
        )

        val fx = focalX - cellRect.centerX
        val fy = focalY - cellRect.centerY

        val oldPanX = oldClamped.offsetX * safeCellW
        val oldPanY = oldClamped.offsetY * safeCellH

        // Focal point relative to old bitmap center in un-rotated scaled bitmap space.
        val dfx = fx - oldPanX
        val dfy = fy - oldPanY
        val oldLocalX = dfx * oldMetrics.cosTheta + dfy * oldMetrics.sinTheta
        val oldLocalY = -dfx * oldMetrics.sinTheta + dfy * oldMetrics.cosTheta

        val scaleRatio = newMetrics.totalScale / oldMetrics.totalScale.coerceAtLeast(1e-6f)
        val newLocalX = oldLocalX * scaleRatio
        val newLocalY = oldLocalY * scaleRatio

        // Rotate scaled vector by newRotation and solve for newPan so point lands at focal + panDelta.
        val rotatedNewX = newLocalX * newMetrics.cosTheta - newLocalY * newMetrics.sinTheta
        val rotatedNewY = newLocalX * newMetrics.sinTheta + newLocalY * newMetrics.cosTheta

        val newPanX = (fx + panDeltaX) - rotatedNewX
        val newPanY = (fy + panDeltaY) - rotatedNewY

        return clampTransform(
            transform = oldClamped.copy(
                scale = newScale,
                offsetX = newPanX / safeCellW,
                offsetY = newPanY / safeCellH,
                rotationDegrees = newRotation
            ),
            cellWidth = safeCellW,
            cellHeight = safeCellH,
            bitmapWidth = safeBmpW,
            bitmapHeight = safeBmpH
        )
    }
}
