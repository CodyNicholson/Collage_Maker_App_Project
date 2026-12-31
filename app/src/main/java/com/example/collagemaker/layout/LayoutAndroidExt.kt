package com.example.collagemaker.layout

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.hypot
import kotlin.math.min

fun CellRect.toRectF(out: RectF = RectF()): RectF {
    out.set(left, top, right, bottom)
    return out
}

fun CellShape.toAndroidPath(out: Path = Path()): Path {
    out.reset()
    when (this) {
        is CellShape.RoundedRectShape -> {
            val r = min(cornerRadiusPx, min(rect.width, rect.height) * 0.5f).coerceAtLeast(0f)
            out.addRoundRect(rect.left, rect.top, rect.right, rect.bottom, r, r, Path.Direction.CW)
        }

        is CellShape.RoundedPolygonShape -> {
            val verts = vertices
            val n = verts.size
            if (n < 3) return out

            if (cornerRadiusPx <= 0.1f) {
                out.moveTo(verts[0].x, verts[0].y)
                for (i in 1 until n) {
                    out.lineTo(verts[i].x, verts[i].y)
                }
                out.close()
                return out
            }

            // Clamp quadratic Bézier corner pullback to 45% of each adjacent edge.
            for (i in 0 until n) {
                val prev = verts[(i - 1 + n) % n]
                val curr = verts[i]
                val next = verts[(i + 1) % n]

                val dxPrev = prev.x - curr.x
                val dyPrev = prev.y - curr.y
                val lenPrev = hypot(dxPrev, dyPrev)

                val dxNext = next.x - curr.x
                val dyNext = next.y - curr.y
                val lenNext = hypot(dxNext, dyNext)

                val pullback = min(cornerRadiusPx, min(lenPrev, lenNext) * 0.45f).coerceAtLeast(0f)

                val entryX = if (lenPrev > 1e-4f) curr.x + (dxPrev / lenPrev) * pullback else curr.x
                val entryY = if (lenPrev > 1e-4f) curr.y + (dyPrev / lenPrev) * pullback else curr.y
                val exitX = if (lenNext > 1e-4f) curr.x + (dxNext / lenNext) * pullback else curr.x
                val exitY = if (lenNext > 1e-4f) curr.y + (dyNext / lenNext) * pullback else curr.y

                if (i == 0) {
                    out.moveTo(entryX, entryY)
                } else {
                    out.lineTo(entryX, entryY)
                }
                out.quadTo(curr.x, curr.y, exitX, exitY)
            }
            out.close()
        }
    }
    return out
}
