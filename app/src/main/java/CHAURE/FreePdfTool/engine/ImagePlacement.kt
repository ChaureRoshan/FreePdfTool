package CHAURE.FreePdfTool.engine

import kotlin.math.max
import kotlin.math.min

// Pure placement math for the "Add image" tool.
object ImagePlacement {
    const val MIN_PT = 1f
    const val MAX_PT = 5000f

    // Default box for an image with pxW×pxH pixels, centred on the tapped point
    // (clamped inside the page with an 8 pt margin). The aspect ratio is always
    // preserved; the long side defaults to min(38% of the page's long side, 240 pt).
    fun defaultBounds(tapX: Float, tapY: Float, page: Bounds, pxW: Int, pxH: Int): Bounds {
        val pw = page.width.coerceAtLeast(1f)
        val ph = page.height.coerceAtLeast(1f)
        val aspect = if (pxW > 0 && pxH > 0) pxW.toFloat() / pxH.toFloat() else 1f
        var w = min(max(pw, ph) * 0.38f, 240f)
        var h = w / aspect
        val maxW = pw * 0.8f
        val maxH = ph * 0.8f
        if (w > maxW) {
            w = maxW
            h = w / aspect
        }
        if (h > maxH) {
            h = maxH
            w = h * aspect
        }
        val margin = 8f
        val fitW = pw - 2f * margin - w
        val fitH = ph - 2f * margin - h
        val cx = if (fitW >= 0f) tapX.coerceIn(page.minX + margin + w * 0.5f, page.maxX - margin - w * 0.5f)
        else page.centerX
        val cy = if (fitH >= 0f) tapY.coerceIn(page.minY + margin + h * 0.5f, page.maxY - margin - h * 0.5f)
        else page.centerY
        return Bounds(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
    }

    // When the aspect lock is on, recompute the other side from the edited side.
    fun lockedHeight(width: Float, aspect: Float): Float = if (aspect > 1e-4f) width / aspect else width

    fun lockedWidth(height: Float, aspect: Float): Float = if (aspect > 1e-4f) height * aspect else height

    fun validBounds(x: Float, y: Float, w: Float, h: Float): Boolean =
        x.isFinite() && y.isFinite() && w.isFinite() && h.isFinite() &&
            w in MIN_PT..MAX_PT && h in MIN_PT..MAX_PT
}
