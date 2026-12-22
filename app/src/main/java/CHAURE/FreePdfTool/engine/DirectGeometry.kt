package CHAURE.FreePdfTool.engine

import kotlin.math.abs
import kotlin.math.roundToInt

// Which handle of the blue selection box a drag started on. TL/T/TR/R/BR/B/BL/L
// are corner/edge handles in PDF user space (y grows up); ROTATE is the handle
// above the box.
enum class HandleId { TL, T, TR, R, BR, B, BL, L, ROTATE }

// Pure geometry for direct manipulation: snapping, resize math and the
// rotation magnet. Kept free of Android so JVM tests can cover every case.
object DirectGeometry {
    const val DEFAULT_GRID = 8f
    const val SNAP_THRESHOLD = 5f
    const val MIN_SIZE = 4f
    const val ROTATE_STEP = 15f
    const val ROTATE_MAGNET = 4f

    // Result of snapping a move: total deltas including the snap fix and the
    // guide coordinates to draw (null when that axis is not snapped).
    data class MoveSnap(val dx: Float, val dy: Float, val guideX: Float?, val guideY: Float?)

    data class ResizeSnap(
        val sx: Float,
        val sy: Float,
        val anchorX: Float,
        val anchorY: Float,
        val bounds: Bounds,
        val guideX: Float?,
        val guideY: Float?,
    )

    // Snaps the moved box to other objects' edges/centres and the page edges
    // within `threshold` points. Axes without an object snap fall back to the
    // grid (when enabled). Returns the final deltas so the caller's preview and
    // the committed transform agree exactly.
    fun snapMove(
        start: Bounds,
        rawDx: Float,
        rawDy: Float,
        others: List<Bounds>,
        page: Bounds,
        grid: Float? = null,
        threshold: Float = SNAP_THRESHOLD,
    ): MoveSnap {
        val moved = Bounds(start.minX + rawDx, start.minY + rawDy, start.maxX + rawDx, start.maxY + rawDy)
        val targets = if (page.width > 0f && page.height > 0f) others + page else others

        var fixX = 0f
        var guideX: Float? = null
        var bestX = Float.MAX_VALUE
        val movingXs = floatArrayOf(moved.minX, moved.centerX, moved.maxX)
        for (t in targets) {
            for (tx in floatArrayOf(t.minX, t.centerX, t.maxX)) {
                for (mx in movingXs) {
                    val d = tx - mx
                    val ad = abs(d)
                    if (ad <= threshold && ad < bestX) {
                        bestX = ad
                        fixX = d
                        guideX = tx
                    }
                }
            }
        }

        var fixY = 0f
        var guideY: Float? = null
        var bestY = Float.MAX_VALUE
        val movingYs = floatArrayOf(moved.minY, moved.centerY, moved.maxY)
        for (t in targets) {
            for (ty in floatArrayOf(t.minY, t.centerY, t.maxY)) {
                for (my in movingYs) {
                    val d = ty - my
                    val ad = abs(d)
                    if (ad <= threshold && ad < bestY) {
                        bestY = ad
                        fixY = d
                        guideY = ty
                    }
                }
            }
        }

        var outDx = rawDx + fixX
        var outDy = rawDy + fixY
        if (guideX == null && grid != null && grid > 0f) {
            val snapped = (moved.minX / grid).roundToInt() * grid
            outDx = rawDx + (snapped - moved.minX)
        }
        if (guideY == null && grid != null && grid > 0f) {
            val snapped = (moved.minY / grid).roundToInt() * grid
            outDy = rawDy + (snapped - moved.minY)
        }
        return MoveSnap(outDx, outDy, guideX, guideY)
    }

    // Resizes the box by dragging one handle. The opposite corner/edge stays
    // fixed (anchor), the size never drops below `minSize`, and the moving
    // edge snaps to other objects or the grid.
    fun resize(
        start: Bounds,
        handle: HandleId,
        rawDx: Float,
        rawDy: Float,
        others: List<Bounds>,
        page: Bounds,
        grid: Float? = null,
        threshold: Float = SNAP_THRESHOLD,
        minSize: Float = MIN_SIZE,
    ): ResizeSnap {
        val minX0 = start.minX
        val maxX0 = start.maxX
        val minY0 = start.minY
        val maxY0 = start.maxY
        val movesLeft = handle == HandleId.TL || handle == HandleId.L || handle == HandleId.BL
        val movesRight = handle == HandleId.TR || handle == HandleId.R || handle == HandleId.BR
        val movesTop = handle == HandleId.TL || handle == HandleId.T || handle == HandleId.TR
        val movesBottom = handle == HandleId.BL || handle == HandleId.B || handle == HandleId.BR
        val movesX = movesLeft || movesRight
        val movesY = movesTop || movesBottom
        val anchorX = if (movesLeft) maxX0 else if (movesRight) minX0 else start.centerX
        val anchorY = if (movesBottom) maxY0 else if (movesTop) minY0 else start.centerY

        var minX = minX0
        var maxX = maxX0
        var minY = minY0
        var maxY = maxY0
        if (movesLeft) minX = minOf(maxX0 - minSize, minX0 + rawDx)
        if (movesRight) maxX = maxOf(minX0 + minSize, maxX0 + rawDx)
        if (movesBottom) minY = minOf(maxY0 - minSize, minY0 + rawDy)
        if (movesTop) maxY = maxOf(minY0 + minSize, maxY0 + rawDy)

        val targets = if (page.width > 0f && page.height > 0f) others + page else others
        var guideX: Float? = null
        var guideY: Float? = null

        if (movesX) {
            val movingX = if (movesLeft) minX else maxX
            var best = Float.MAX_VALUE
            var fix = 0f
            for (t in targets) {
                for (tx in floatArrayOf(t.minX, t.maxX)) {
                    val d = tx - movingX
                    val ad = abs(d)
                    if (ad <= threshold && ad < best) {
                        best = ad
                        fix = d
                        guideX = tx
                    }
                }
            }
            if (guideX == null && grid != null && grid > 0f) {
                fix = (movingX / grid).roundToInt() * grid - movingX
            }
            if (movesLeft) minX = minOf(maxX0 - minSize, minX + fix) else maxX = maxOf(minX0 + minSize, maxX + fix)
        }
        if (movesY) {
            val movingY = if (movesBottom) minY else maxY
            var best = Float.MAX_VALUE
            var fix = 0f
            for (t in targets) {
                for (ty in floatArrayOf(t.minY, t.maxY)) {
                    val d = ty - movingY
                    val ad = abs(d)
                    if (ad <= threshold && ad < best) {
                        best = ad
                        fix = d
                        guideY = ty
                    }
                }
            }
            if (guideY == null && grid != null && grid > 0f) {
                fix = (movingY / grid).roundToInt() * grid - movingY
            }
            if (movesBottom) minY = minOf(maxY0 - minSize, minY + fix) else maxY = maxOf(minY0 + minSize, maxY + fix)
        }

        val nb = Bounds(minX, minY, maxX, maxY)
        val sx = if (movesX && start.width > 0.01f) (nb.width / start.width).coerceAtLeast(0.001f) else 1f
        val sy = if (movesY && start.height > 0.01f) (nb.height / start.height).coerceAtLeast(0.001f) else 1f
        return ResizeSnap(sx, sy, anchorX, anchorY, nb, guideX, guideY)
    }

    // Snaps a rotation delta to the nearest multiple of `step` degrees when it
    // is within `threshold` degrees of it.
    fun rotationMagnet(delta: Float, step: Float = ROTATE_STEP, threshold: Float = ROTATE_MAGNET): Float {
        val snapped = (delta / step).roundToInt() * step
        return if (abs(snapped - delta) <= threshold) snapped else delta
    }

    fun shift(b: Bounds, dx: Float, dy: Float): Bounds =
        Bounds(b.minX + dx, b.minY + dy, b.maxX + dx, b.maxY + dy)
}
