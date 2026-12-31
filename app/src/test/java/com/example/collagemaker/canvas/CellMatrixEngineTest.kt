package com.example.collagemaker.canvas

import com.example.collagemaker.layout.CellRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CellMatrixEngineTest {

    @Test
    fun cardinalPanClampingPreventsOverflow() {
        val cell = CellRect(0f, 0f, 400f, 400f)
        val bmpW = 1600f
        val bmpH = 800f

        // At scale=1, baseScale fits height: 400/800 = 0.5 -> scaled bmp is 800x400.
        // Max X pan is (800 - 400)/2 = 200px = 0.5 fraction. Max Y pan is 0.
        val clamped = CellMatrixEngine.clampTransform(
            transform = CellTransform(scale = 1f, offsetX = 10f, offsetY = -10f),
            cellWidth = cell.width,
            cellHeight = cell.height,
            bitmapWidth = bmpW,
            bitmapHeight = bmpH
        )
        assertEquals(0.5f, clamped.offsetX, 1e-3f)
        assertEquals(0f, clamped.offsetY, 1e-3f)

        val clampedNeg = CellMatrixEngine.clampTransform(
            transform = CellTransform(scale = 1f, offsetX = -10f, offsetY = 10f),
            cellWidth = cell.width,
            cellHeight = cell.height,
            bitmapWidth = bmpW,
            bitmapHeight = bmpH
        )
        assertEquals(-0.5f, clampedNeg.offsetX, 1e-3f)
        assertEquals(0f, clampedNeg.offsetY, 1e-3f)
    }

    @Test
    fun zoomScaleIsClampedToBounds() {
        val cell = CellRect(0f, 0f, 300f, 500f)
        val low = CellMatrixEngine.clampTransform(
            CellTransform(scale = 0.1f),
            cell.width,
            cell.height,
            1000f,
            1000f
        )
        assertEquals(CellTransform.MIN_SCALE, low.scale, 1e-5f)

        val high = CellMatrixEngine.clampTransform(
            CellTransform(scale = 15f),
            cell.width,
            cell.height,
            1000f,
            1000f
        )
        assertEquals(CellTransform.MAX_SCALE, high.scale, 1e-5f)
    }

    @Test
    fun focalPointZoomAnchorsBitmapCoordinate() {
        val cell = CellRect(100f, 200f, 600f, 900f) // 500x700
        val bmpW = 2000f
        val bmpH = 1500f
        val initial = CellTransform(scale = 2.0f, offsetX = 0.05f, offsetY = -0.04f, rotationDegrees = 17f)

        val focalX = cell.centerX + 80f
        val focalY = cell.centerY - 95f

        val mBefore = CellMatrixEngine.buildMatrix(initial, cell, bmpW, bmpH)
        val invBefore = mBefore.invert()
        assertNotNull(invBefore)
        val bmpPointBefore = invBefore!!.mapPoint(focalX, focalY)

        val updated = CellMatrixEngine.applyFocalZoomAndPan(
            current = initial,
            cellRect = cell,
            bitmapWidth = bmpW,
            bitmapHeight = bmpH,
            focalX = focalX,
            focalY = focalY,
            zoomFactor = 1.4f,
            panDeltaX = 0f,
            panDeltaY = 0f,
            rotationDeltaDegrees = 0f
        )

        val mAfter = CellMatrixEngine.buildMatrix(updated, cell, bmpW, bmpH)
        val invAfter = mAfter.invert()
        assertNotNull(invAfter)
        val bmpPointAfter = invAfter!!.mapPoint(focalX, focalY)

        assertEquals(bmpPointBefore.x, bmpPointAfter.x, 1e-2f)
        assertEquals(bmpPointBefore.y, bmpPointAfter.y, 1e-2f)
    }

    @Test
    fun zeroGapInverseCornerProjectionAcrossAllRotationsAndRatios() {
        val cells = listOf(
            CellRect(0f, 0f, 400f, 400f),      // 1:1
            CellRect(50f, 20f, 350f, 660f),    // ~9:16
            CellRect(10f, 40f, 810f, 490f)     // 16:9
        )
        val bitmaps = listOf(
            1200f to 900f,
            900f to 1600f,
            1000f to 1000f
        )
        val extremeOffsets = listOf(
            -5f to -5f,
            5f to -5f,
            -5f to 5f,
            5f to 5f,
            0f to 0f
        )
        val flips = listOf(
            false to false,
            true to false,
            false to true,
            true to true
        )
        val angles = buildList {
            var a = 0f
            while (a <= 359.5f) {
                add(a)
                a += 1.5f
            }
            if (last() < 359.5f) add(359.5f)
        }
        val tol = 0.05f

        for (cell in cells) {
            val corners = listOf(
                cell.left to cell.top,
                cell.right to cell.top,
                cell.right to cell.bottom,
                cell.left to cell.bottom
            )
            for ((bmpW, bmpH) in bitmaps) {
                for ((ox, oy) in extremeOffsets) {
                    for ((fx, fy) in flips) {
                        for (angle in angles) {
                            val scale = if (ox == 0f && oy == 0f) 1f else 2.2f
                            val transform = CellTransform(
                                scale = scale,
                                offsetX = ox,
                                offsetY = oy,
                                rotationDegrees = angle,
                                flipHorizontal = fx,
                                flipVertical = fy
                            )
                            val matrix = CellMatrixEngine.buildMatrix(transform, cell, bmpW, bmpH)
                            val inv = matrix.invert()
                            assertNotNull(inv)

                            for ((cx, cy) in corners) {
                                val pt = inv!!.mapPoint(cx, cy)
                                assertTrue(
                                    pt.x >= -tol && pt.x <= bmpW + tol &&
                                        pt.y >= -tol && pt.y <= bmpH + tol,
                                    "Gap exposed for cell=$cell bmp=${bmpW}x$bmpH angle=$angle " +
                                        "offset=($ox,$oy) flip=($fx,$fy) corner=($cx,$cy) -> mapped=$pt"
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun aspectRatioSwitchReclampsWithoutExposingGaps() {
        val wideCell = CellRect(0f, 0f, 1000f, 562.5f)
        val tallCell = CellRect(0f, 0f, 562.5f, 1000f)
        val bmpW = 2000f
        val bmpH = 1500f

        val pannedInWide = CellMatrixEngine.clampTransform(
            CellTransform(scale = 1.5f, offsetX = 0.8f, offsetY = 0.8f, rotationDegrees = 33f),
            wideCell.width,
            wideCell.height,
            bmpW,
            bmpH
        )
        val matrixInTall = CellMatrixEngine.buildMatrix(pannedInWide, tallCell, bmpW, bmpH)
        val inv = matrixInTall.invert()!!
        val corners = listOf(
            tallCell.left to tallCell.top,
            tallCell.right to tallCell.top,
            tallCell.right to tallCell.bottom,
            tallCell.left to tallCell.bottom
        )
        for ((cx, cy) in corners) {
            val pt = inv.mapPoint(cx, cy)
            assertTrue(pt.x in -0.05f..(bmpW + 0.05f) && pt.y in -0.05f..(bmpH + 0.05f))
        }
    }
}
