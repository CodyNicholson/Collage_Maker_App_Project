package com.example.collagemaker.canvas

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.core.graphics.withSave
import com.example.collagemaker.export.CollageBackground
import com.example.collagemaker.history.SlotMedia
import com.example.collagemaker.layout.CellRect
import com.example.collagemaker.layout.ResolvedLayout
import com.example.collagemaker.layout.SplitAxis
import com.example.collagemaker.layout.toAndroidPath
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private const val SWAP_SOURCE_DIM_ALPHA = 90
private const val GHOST_ALPHA = 215
private const val SELECTION_ACCENT = 0xFF7EB6FF.toInt()
private const val DROP_TARGET_ACCENT = 0xFF7CE0C3.toInt()
private const val PLACEHOLDER_FILL = 0xFF282A30.toInt()
private const val HANDLE_IDLE_FILL = 0xCCF5F7FA.toInt()
private const val HANDLE_IDLE_HALO = 0x80111214.toInt()
private const val ACTIVE_EDGE_GUIDE = 0xFF8AB4FF.toInt()

/**
 * Single-Canvas collage renderer with zero-recomposition lambda providers.
 * Draws 4 layers:
 * 1. Backdrop (solid or linear gradient)
 * 2. Clipped photo cells (swap source dimmed to alpha 90)
 * 3. Selection / drop-target rings & interactive edge grab pills
 * 4. Unclipped floating swap ghost thumbnail
 */
@Composable
fun CollageCanvas(
    layout: ResolvedLayout,
    background: CollageBackground,
    bitmapsProvider: () -> Map<Int, Bitmap>,
    transformsProvider: () -> Map<Int, CellTransform>,
    selectedSlotProvider: () -> Int?,
    swapOverlayProvider: () -> SwapOverlayState?,
    activeEdgeProvider: () -> ActiveEdgeState? = { null },
    slotMediaProvider: () -> List<SlotMedia> = { emptyList() },
    showEdgeHandles: Boolean = true,
    modifier: Modifier = Modifier
) {
    val bitmapMatrix = remember { Matrix() }
    val backdropPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val cellPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val placeholderPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PLACEHOLDER_FILL } }
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
    }
    val handleFillPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    val handleHaloPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = HANDLE_IDLE_HALO
        }
    }
    val badgeBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 17, 18, 20)
        }
    }
    val badgeTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 24f
            isFakeBoldText = true
        }
    }
    val ghostPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = GHOST_ALPHA
        }
    }
    val ghostBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 28, 30, 35)
            setShadowLayer(18f, 0f, 8f, Color.argb(140, 0, 0, 0))
        }
    }
    val pillRect = remember { RectF() }
    val ghostRect = remember { RectF() }
    val ghostPath = remember { Path() }
    val cachedPaths = remember(layout) {
        layout.cells.associate { cell -> cell.slotIndex to cell.shape.toAndroidPath() }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val bitmaps = bitmapsProvider()
        val transforms = transformsProvider()
        val selectedSlot = selectedSlotProvider()
        val swapOverlay = swapOverlayProvider()
        val activeEdge = activeEdgeProvider()
        val slotMedia = slotMediaProvider()

        drawIntoCanvas { composeCanvas ->
            val canvas = composeCanvas.nativeCanvas

            // Layer 1: Backdrop
            backdropPaint.shader = null
            when (background) {
                is CollageBackground.Solid -> {
                    backdropPaint.color = background.argb.toInt()
                }

                is CollageBackground.LinearGradient -> {
                    val rad = Math.toRadians(background.angleDegrees.toDouble())
                    val dx = cos(rad).toFloat()
                    val dy = sin(rad).toFloat()
                    val halfDiag = hypot(w, h) * 0.5f
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    backdropPaint.shader = LinearGradient(
                        cx - dx * halfDiag,
                        cy - dy * halfDiag,
                        cx + dx * halfDiag,
                        cy + dy * halfDiag,
                        background.startArgb.toInt(),
                        background.endArgb.toInt(),
                        Shader.TileMode.CLAMP
                    )
                }
            }
            canvas.drawRect(0f, 0f, w, h, backdropPaint)

            // Layer 2: Clipped photo cells
            for (cell in layout.cells) {
                val clipPath = cachedPaths[cell.slotIndex] ?: continue
                val bitmap = bitmaps[cell.slotIndex]
                val isSwapSource = swapOverlay?.sourceSlot == cell.slotIndex

                canvas.withSave {
                    clipPath(clipPath)
                    if (bitmap != null && !bitmap.isRecycled) {
                        val m2d = CellMatrixEngine.buildMatrix(
                            transform = transforms[cell.slotIndex] ?: CellTransform.IDENTITY,
                            cellRect = cell.bounds,
                            bitmapWidth = bitmap.width.toFloat(),
                            bitmapHeight = bitmap.height.toFloat()
                        )
                        m2d.toAndroidMatrix(bitmapMatrix)
                        cellPaint.alpha = if (isSwapSource) SWAP_SOURCE_DIM_ALPHA else 255
                        drawBitmap(bitmap, bitmapMatrix, cellPaint)
                    } else {
                        placeholderPaint.alpha = if (isSwapSource) SWAP_SOURCE_DIM_ALPHA else 255
                        drawRect(
                            cell.bounds.left,
                            cell.bounds.top,
                            cell.bounds.right,
                            cell.bounds.bottom,
                            placeholderPaint
                        )
                    }
                }
            }

            // Layer 3: Interactive selection / drop-target rings
            val minDim = min(w, h)
            val ringStrokePx = (minDim * 0.008f).coerceIn(3f, 8f)
            strokePaint.strokeWidth = ringStrokePx

            if (swapOverlay != null) {
                val targetSlot = swapOverlay.targetSlot
                if (targetSlot != null) {
                    cachedPaths[targetSlot]?.let { targetPath ->
                        strokePaint.color = DROP_TARGET_ACCENT
                        canvas.drawPath(targetPath, strokePaint)
                    }
                }
            } else if (selectedSlot != null) {
                cachedPaths[selectedSlot]?.let { selPath ->
                    strokePaint.color = SELECTION_ACCENT
                    canvas.drawPath(selPath, strokePaint)
                }
            }

            // Layer 3b: Draggable edge grab pills & active seam guide lines (preview only)
            if (showEdgeHandles && swapOverlay == null) {
                // Compact preview-only video badges (duration + mute marker).
                if (slotMedia.isNotEmpty()) {
                    badgeTextPaint.textSize = (minDim * 0.026f).coerceIn(18f, 28f)
                    val padH = badgeTextPaint.textSize * 0.5f
                    val padV = badgeTextPaint.textSize * 0.25f
                    for (cell in layout.cells) {
                        val media = slotMedia.getOrNull(cell.slotIndex) ?: continue
                        if (!media.isVideo) continue
                        val label = buildString {
                            append(if (media.hasAudio && media.isMuted) "🔇 " else "▶ ")
                            append(formatShortDuration(media.effectiveDurationMs))
                        }
                        val tw = badgeTextPaint.measureText(label)
                        val bx = cell.bounds.left + 12f
                        val by = cell.bounds.top + 12f
                        val bw = tw + padH * 2f
                        val bh = badgeTextPaint.textSize + padV * 2f
                        if (bw < cell.bounds.width * 0.9f && bh < cell.bounds.height * 0.45f) {
                            pillRect.set(bx, by, bx + bw, by + bh)
                            canvas.drawRoundRect(pillRect, bh * 0.5f, bh * 0.5f, badgeBgPaint)
                            val baseline = by + padV + badgeTextPaint.textSize * 0.85f
                            canvas.drawText(label, bx + padH, baseline, badgeTextPaint)
                        }
                    }
                }

                val compactScale = if (layout.cells.size >= 10) 0.72f else 1f
                val basePillLen = (minDim * 0.075f * compactScale).coerceIn(22f, 54f)
                val basePillThick = (minDim * 0.011f).coerceIn(6f, 10f)
                handleHaloPaint.strokeWidth = (minDim * 0.003f).coerceIn(1.5f, 3f)

                for (divider in layout.dividers) {
                    val isActive = activeEdge is ActiveEdgeState.SplitDivider &&
                        activeEdge.splitId == divider.splitId &&
                        activeEdge.dividerIndex == divider.dividerIndex
                    val cx = divider.visualRect.centerX
                    val cy = divider.visualRect.centerY
                    val pillLen = if (isActive) basePillLen * 1.35f else basePillLen
                    val pillThick = if (isActive) basePillThick * 1.25f else basePillThick
                    val spanLen = when (divider.axis) {
                        SplitAxis.HORIZONTAL -> divider.visualRect.height
                        SplitAxis.VERTICAL -> divider.visualRect.width
                    }
                    val clampedLen = min(pillLen, spanLen * 0.6f).coerceAtLeast(14f)

                    if (isActive) {
                        strokePaint.color = ACTIVE_EDGE_GUIDE
                        strokePaint.strokeWidth = (minDim * 0.0055f).coerceIn(3f, 6f)
                        when (divider.axis) {
                            SplitAxis.HORIZONTAL -> canvas.drawLine(cx, divider.visualRect.top, cx, divider.visualRect.bottom, strokePaint)
                            SplitAxis.VERTICAL -> canvas.drawLine(divider.visualRect.left, cy, divider.visualRect.right, cy, strokePaint)
                        }
                    }

                    when (divider.axis) {
                        SplitAxis.HORIZONTAL -> pillRect.set(
                            cx - pillThick * 0.5f,
                            cy - clampedLen * 0.5f,
                            cx + pillThick * 0.5f,
                            cy + clampedLen * 0.5f
                        )
                        SplitAxis.VERTICAL -> pillRect.set(
                            cx - clampedLen * 0.5f,
                            cy - pillThick * 0.5f,
                            cx + clampedLen * 0.5f,
                            cy + pillThick * 0.5f
                        )
                    }
                    val corner = pillThick * 0.5f
                    handleFillPaint.color = if (isActive) ACTIVE_EDGE_GUIDE else HANDLE_IDLE_FILL
                    canvas.drawRoundRect(pillRect, corner, corner, handleFillPaint)
                    canvas.drawRoundRect(pillRect, corner, corner, handleHaloPaint)
                }

                for (edge in layout.polygonEdges) {
                    val isActive = activeEdge is ActiveEdgeState.PolygonEdge &&
                        activeEdge.edgeId == edge.edgeId
                    val segLen = hypot(edge.endPx.x - edge.startPx.x, edge.endPx.y - edge.startPx.y)
                    val angleDeg = Math.toDegrees(
                        atan2((edge.endPx.y - edge.startPx.y).toDouble(), (edge.endPx.x - edge.startPx.x).toDouble())
                    ).toFloat()

                    if (isActive) {
                        strokePaint.color = ACTIVE_EDGE_GUIDE
                        strokePaint.strokeWidth = (minDim * 0.0055f).coerceIn(3f, 6f)
                        canvas.drawLine(edge.startPx.x, edge.startPx.y, edge.endPx.x, edge.endPx.y, strokePaint)
                    }

                    val pillLen = min(if (isActive) basePillLen * 1.35f else basePillLen, segLen * 0.55f)
                        .coerceAtLeast(14f)
                    val pillThick = if (isActive) basePillThick * 1.25f else basePillThick
                    val corner = pillThick * 0.5f

                    canvas.withSave {
                        translate(edge.midPx.x, edge.midPx.y)
                        rotate(angleDeg)
                        pillRect.set(
                            -pillLen * 0.5f,
                            -pillThick * 0.5f,
                            pillLen * 0.5f,
                            pillThick * 0.5f
                        )
                        handleFillPaint.color = if (isActive) ACTIVE_EDGE_GUIDE else HANDLE_IDLE_FILL
                        drawRoundRect(pillRect, corner, corner, handleFillPaint)
                        drawRoundRect(pillRect, corner, corner, handleHaloPaint)
                    }
                }
            }

            // Layer 4: Unclipped floating swap ghost thumbnail
            if (swapOverlay != null) {
                val ghostBitmap = bitmaps[swapOverlay.sourceSlot]
                if (ghostBitmap != null && !ghostBitmap.isRecycled) {
                    val ghostSize = (minDim * 0.24f).coerceIn(88f, 180f)
                    val half = ghostSize * 0.5f
                    val gx = swapOverlay.pointerX
                    val gy = swapOverlay.pointerY
                    ghostRect.set(gx - half, gy - half, gx + half, gy + half)
                    val corner = ghostSize * 0.12f
                    canvas.drawRoundRect(ghostRect, corner, corner, ghostBgPaint)

                    val inset = 6f
                    ghostRect.inset(inset, inset)
                    ghostPath.reset()
                    ghostPath.addRoundRect(ghostRect, corner * 0.8f, corner * 0.8f, Path.Direction.CW)

                    val ghostCell = CellRect(
                        ghostRect.left,
                        ghostRect.top,
                        ghostRect.right,
                        ghostRect.bottom
                    )
                    val ghostM2d = CellMatrixEngine.buildMatrix(
                        transform = CellTransform.IDENTITY,
                        cellRect = ghostCell,
                        bitmapWidth = ghostBitmap.width.toFloat(),
                        bitmapHeight = ghostBitmap.height.toFloat()
                    )
                    ghostM2d.toAndroidMatrix(bitmapMatrix)

                    canvas.withSave {
                        clipPath(ghostPath)
                        drawBitmap(ghostBitmap, bitmapMatrix, ghostPaint)
                    }
                }
            }
        }
    }
}

private fun formatShortDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}
