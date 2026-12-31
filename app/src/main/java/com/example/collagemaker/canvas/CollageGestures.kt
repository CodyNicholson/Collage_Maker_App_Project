package com.example.collagemaker.canvas

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import com.example.collagemaker.layout.CollageLayoutResolver
import com.example.collagemaker.layout.DividerHandle
import com.example.collagemaker.layout.NormPoint
import com.example.collagemaker.layout.PolygonEdgeHandle
import com.example.collagemaker.layout.SplitAxis
import kotlin.math.abs
import kotlin.math.hypot

private const val LONG_PRESS_TIMEOUT_MS = 300L
private const val ROTATION_DEADZONE_DEGREES = 4.5f
private const val PARALLEL_FALLTHROUGH_RATIO = 1.8f

private sealed interface GestureMode {
    data object Idle : GestureMode
    data class PendingDown(
        val downX: Float,
        val downY: Float,
        val hit: CollageHit,
        val downTimeMillis: Long
    ) : GestureMode

    data class DraggingDivider(
        val handle: DividerHandle,
        val startPos: Float,
        val startWeights: List<Float>,
        val wasSnapped: Boolean = false
    ) : GestureMode

    data class DraggingPolygonEdge(
        val handle: PolygonEdgeHandle,
        val startX: Float,
        val startY: Float,
        val startOverrides: Map<String, NormPoint>
    ) : GestureMode

    data class TransformingCell(
        val slotIndex: Int,
        val accumulatedRotation: Float = 0f,
        val rotationUnlocked: Boolean = false
    ) : GestureMode

    data class SwappingCell(
        val sourceSlot: Int,
        val targetSlot: Int?
    ) : GestureMode
}

/**
 * Unified gesture state machine:
 * `Idle -> PendingDown (300ms long-press) -> DraggingDivider | DraggingPolygonEdge | TransformingCell | SwappingCell`
 */
fun Modifier.collageGestures(
    gestureKey: Any?,
    hitTesterProvider: () -> CollageHitTester?,
    polygonOverridesProvider: () -> Map<String, NormPoint>,
    hapticFeedback: HapticFeedback,
    onCellTap: (Int?) -> Unit,
    onGestureStart: () -> Unit,
    onActiveEdgeChange: (ActiveEdgeState?) -> Unit,
    onDividerDrag: (splitId: String, newWeights: List<Float>) -> Unit,
    onPolygonEdgeDrag: (
        handle: PolygonEdgeHandle,
        startOverrides: Map<String, NormPoint>,
        deltaNormX: Float,
        deltaNormY: Float
    ) -> Unit,
    onCellTransformDelta: (
        slotIndex: Int,
        focalX: Float,
        focalY: Float,
        zoomFactor: Float,
        panDeltaX: Float,
        panDeltaY: Float,
        rotationDeltaDegrees: Float
    ) -> Unit,
    onSwapOverlayChange: (SwapOverlayState?) -> Unit,
    onSwapCommit: (sourceSlot: Int, targetSlot: Int) -> Unit,
    onGestureCommit: () -> Unit
): Modifier = pointerInput(gestureKey) {
    val touchSlop = viewConfiguration.touchSlop

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val tester = hitTesterProvider() ?: return@awaitEachGesture
        val initialHit = tester.hitTest(down.position.x, down.position.y)

        var mode: GestureMode = GestureMode.PendingDown(
            downX = down.position.x,
            downY = down.position.y,
            hit = initialHit,
            downTimeMillis = down.uptimeMillis
        )
        var gestureStarted = false
        var lastPointerX = down.position.x
        var lastPointerY = down.position.y
        var lastEventTime = down.uptimeMillis

        while (true) {
            val event = if (mode is GestureMode.PendingDown && initialHit is CollageHit.Cell) {
                val pending = mode
                val remaining = (LONG_PRESS_TIMEOUT_MS - (lastEventTime - pending.downTimeMillis))
                    .coerceAtLeast(1L)
                withTimeoutOrNull(remaining) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }

            if (event == null) {
                val pending = mode as? GestureMode.PendingDown ?: break
                val cellHit = pending.hit as? CollageHit.Cell ?: break
                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                mode = GestureMode.SwappingCell(sourceSlot = cellHit.slotIndex, targetSlot = null)
                onSwapOverlayChange(
                    SwapOverlayState(
                        sourceSlot = cellHit.slotIndex,
                        targetSlot = null,
                        pointerX = lastPointerX,
                        pointerY = lastPointerY
                    )
                )
                continue
            }

            event.changes.firstOrNull()?.uptimeMillis?.let { lastEventTime = it }

            val pressedChanges = event.changes.filter { it.pressed }
            if (pressedChanges.isEmpty()) {
                when (val finalMode = mode) {
                    is GestureMode.PendingDown -> {
                        val slot = when (finalMode.hit) {
                            is CollageHit.Cell -> finalMode.hit.slotIndex
                            else -> tester.hitTestCellOnly(finalMode.downX, finalMode.downY)
                        }
                        onCellTap(slot)
                    }

                    is GestureMode.SwappingCell -> {
                        val target = finalMode.targetSlot
                        onSwapOverlayChange(null)
                        if (target != null && target != finalMode.sourceSlot) {
                            onSwapCommit(finalMode.sourceSlot, target)
                        }
                    }

                    is GestureMode.DraggingDivider,
                    is GestureMode.DraggingPolygonEdge -> {
                        onActiveEdgeChange(null)
                        if (gestureStarted) {
                            onGestureCommit()
                        }
                    }

                    is GestureMode.TransformingCell -> {
                        if (gestureStarted) {
                            onGestureCommit()
                        }
                    }

                    GestureMode.Idle -> Unit
                }
                break
            }

            val centroid = event.calculateCentroid(useCurrent = true)
            if (!centroid.x.isNaN() && !centroid.y.isNaN()) {
                lastPointerX = centroid.x
                lastPointerY = centroid.y
            }

            when (val m = mode) {
                is GestureMode.PendingDown -> {
                    val pointerCount = pressedChanges.size
                    val moveX = lastPointerX - m.downX
                    val moveY = lastPointerY - m.downY
                    val dist = hypot(moveX, moveY)
                    val elapsed = lastEventTime - m.downTimeMillis

                    when {
                        // Two fingers anywhere near an edge zooms the cell underneath instead of dragging edge.
                        pointerCount >= 2 -> {
                            val cellSlot = (m.hit as? CollageHit.Cell)?.slotIndex
                                ?: tester.hitTestCellOnly(m.downX, m.downY)
                            if (cellSlot != null) {
                                if (!gestureStarted) {
                                    onGestureStart()
                                    gestureStarted = true
                                }
                                mode = GestureMode.TransformingCell(slotIndex = cellSlot)
                            }
                        }

                        m.hit is CollageHit.Divider && dist > touchSlop -> {
                            val perp = if (m.hit.handle.axis == SplitAxis.HORIZONTAL) abs(moveX) else abs(moveY)
                            val parallel = if (m.hit.handle.axis == SplitAxis.HORIZONTAL) abs(moveY) else abs(moveX)
                            val fallThroughToCell = !m.hit.isOnGrabPill && parallel > perp * PARALLEL_FALLTHROUGH_RATIO
                            val cellUnderDown = if (fallThroughToCell) tester.hitTestCellOnly(m.downX, m.downY) else null

                            if (cellUnderDown != null) {
                                if (!gestureStarted) {
                                    onGestureStart()
                                    gestureStarted = true
                                }
                                mode = GestureMode.TransformingCell(slotIndex = cellUnderDown)
                                val pan = event.calculatePan()
                                onCellTransformDelta(cellUnderDown, lastPointerX, lastPointerY, 1f, pan.x, pan.y, 0f)
                            } else {
                                if (!gestureStarted) {
                                    onGestureStart()
                                    gestureStarted = true
                                }
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onActiveEdgeChange(
                                    ActiveEdgeState.SplitDivider(m.hit.handle.splitId, m.hit.handle.dividerIndex)
                                )
                                val startCoord = if (m.hit.handle.axis == SplitAxis.HORIZONTAL) m.downX else m.downY
                                mode = GestureMode.DraggingDivider(
                                    handle = m.hit.handle,
                                    startPos = startCoord,
                                    startWeights = m.hit.handle.currentWeights
                                )
                            }
                        }

                        m.hit is CollageHit.PolygonEdge && dist > touchSlop -> {
                            val nx = m.hit.handle.normalPx.x
                            val ny = m.hit.handle.normalPx.y
                            val tx = -ny
                            val ty = nx
                            val perp = abs(moveX * nx + moveY * ny)
                            val parallel = abs(moveX * tx + moveY * ty)
                            val fallThroughToCell = !m.hit.isOnGrabPill && parallel > perp * PARALLEL_FALLTHROUGH_RATIO
                            val cellUnderDown = if (fallThroughToCell) tester.hitTestCellOnly(m.downX, m.downY) else null

                            if (cellUnderDown != null) {
                                if (!gestureStarted) {
                                    onGestureStart()
                                    gestureStarted = true
                                }
                                mode = GestureMode.TransformingCell(slotIndex = cellUnderDown)
                                val pan = event.calculatePan()
                                onCellTransformDelta(cellUnderDown, lastPointerX, lastPointerY, 1f, pan.x, pan.y, 0f)
                            } else {
                                if (!gestureStarted) {
                                    onGestureStart()
                                    gestureStarted = true
                                }
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onActiveEdgeChange(ActiveEdgeState.PolygonEdge(m.hit.handle.edgeId))
                                mode = GestureMode.DraggingPolygonEdge(
                                    handle = m.hit.handle,
                                    startX = m.downX,
                                    startY = m.downY,
                                    startOverrides = polygonOverridesProvider()
                                )
                            }
                        }

                        m.hit is CollageHit.Cell && elapsed >= LONG_PRESS_TIMEOUT_MS && dist <= touchSlop -> {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            mode = GestureMode.SwappingCell(sourceSlot = m.hit.slotIndex, targetSlot = null)
                            onSwapOverlayChange(
                                SwapOverlayState(m.hit.slotIndex, null, lastPointerX, lastPointerY)
                            )
                        }

                        m.hit is CollageHit.Cell && dist > touchSlop -> {
                            if (!gestureStarted) {
                                onGestureStart()
                                gestureStarted = true
                            }
                            mode = GestureMode.TransformingCell(slotIndex = m.hit.slotIndex)
                            val pan = event.calculatePan()
                            onCellTransformDelta(m.hit.slotIndex, lastPointerX, lastPointerY, 1f, pan.x, pan.y, 0f)
                        }

                        else -> Unit
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }

                is GestureMode.DraggingDivider -> {
                    val currCoord = if (m.handle.axis == SplitAxis.HORIZONTAL) lastPointerX else lastPointerY
                    val deltaPx = currCoord - m.startPos
                    val span = m.handle.availableSpanPx.coerceAtLeast(1f)
                    val adjustResult = CollageLayoutResolver.adjustDividerWeightsWithSnap(
                        currentWeights = m.startWeights,
                        dividerIndex = m.handle.dividerIndex,
                        deltaFraction = deltaPx / span,
                        minWeightFraction = m.handle.minWeightFraction,
                        enableSnap = true
                    )
                    if (adjustResult.snappedToEqual && !m.wasSnapped) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    mode = m.copy(wasSnapped = adjustResult.snappedToEqual)
                    onDividerDrag(m.handle.splitId, adjustResult.weights)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }

                is GestureMode.DraggingPolygonEdge -> {
                    val contentW = m.handle.contentRect.width.coerceAtLeast(1f)
                    val contentH = m.handle.contentRect.height.coerceAtLeast(1f)
                    val deltaNormX = (lastPointerX - m.startX) / contentW
                    val deltaNormY = (lastPointerY - m.startY) / contentH
                    onPolygonEdgeDrag(m.handle, m.startOverrides, deltaNormX, deltaNormY)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }

                is GestureMode.TransformingCell -> {
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    val rawRot = if (pressedChanges.size >= 2) event.calculateRotation() else 0f

                    var unlocked = m.rotationUnlocked
                    var accumRot = m.accumulatedRotation
                    val appliedRot = if (unlocked) {
                        rawRot
                    } else {
                        accumRot += rawRot
                        if (abs(accumRot) >= ROTATION_DEADZONE_DEGREES) {
                            unlocked = true
                            accumRot - (if (accumRot > 0f) ROTATION_DEADZONE_DEGREES else -ROTATION_DEADZONE_DEGREES)
                        } else {
                            0f
                        }
                    }

                    mode = m.copy(
                        accumulatedRotation = accumRot,
                        rotationUnlocked = unlocked
                    )

                    onCellTransformDelta(
                        m.slotIndex,
                        lastPointerX,
                        lastPointerY,
                        zoom,
                        pan.x,
                        pan.y,
                        appliedRot
                    )
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }

                is GestureMode.SwappingCell -> {
                    val hitSlot = tester.hitTestCellOnly(lastPointerX, lastPointerY)
                    val newTarget = hitSlot?.takeIf { it != m.sourceSlot }
                    if (newTarget != m.targetSlot) {
                        if (newTarget != null) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        mode = m.copy(targetSlot = newTarget)
                    }
                    onSwapOverlayChange(
                        SwapOverlayState(
                            sourceSlot = m.sourceSlot,
                            targetSlot = newTarget,
                            pointerX = lastPointerX,
                            pointerY = lastPointerY
                        )
                    )
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }

                GestureMode.Idle -> break
            }
        }
    }
}
