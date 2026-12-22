package CHAURE.FreePdfTool.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import CHAURE.FreePdfTool.engine.Bounds

/** The bitmap axes are signed PDF axes. Use their transpose for the inverse. */
class PageTransform(
    private val cropX: Float, private val cropY: Float,
    private val cropW: Float, private val cropH: Float,
    rotation: Int, val scale: Float,
) {
    private val angle = Math.floorMod(rotation, 360)
    private val swapped = angle == 90 || angle == 270
    private val xSign = if (angle == 180 || angle == 270) -1f else 1f
    private val ySign = if (angle == 90 || angle == 180) 1f else -1f
    private val originX = if (xSign < 0) cropX + cropW else cropX
    private val originY = if (ySign < 0) cropY + cropH else cropY

    fun cropBounds() = Bounds.of(cropX, cropY, cropW, cropH)

    fun toBitmap(x: Float, y: Float): Offset {
        val horizontal = (x - originX) * xSign * scale
        val vertical = (y - originY) * ySign * scale
        return if (swapped) Offset(vertical, horizontal) else Offset(horizontal, vertical)
    }

    fun deltaFromBitmap(dxPx: Float, dyPx: Float) = Offset(
        (if (swapped) dyPx else dxPx) * xSign / scale,
        (if (swapped) dxPx else dyPx) * ySign / scale,
    )

    fun fromBitmap(bx: Float, by: Float) = Offset(originX, originY) + deltaFromBitmap(bx, by)

    fun toRect(b: Bounds): Rect {
        // Quarter turns preserve axis alignment, so opposite corners suffice.
        val start = toBitmap(b.minX, b.minY)
        val end = toBitmap(b.maxX, b.maxY)
        return Rect(minOf(start.x, end.x), minOf(start.y, end.y),
            maxOf(start.x, end.x), maxOf(start.y, end.y))
    }
}
