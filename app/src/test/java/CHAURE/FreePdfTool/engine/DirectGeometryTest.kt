package CHAURE.FreePdfTool.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DirectGeometryTest {

    private val page = Bounds(0f, 0f, 612f, 792f)

    private fun assertNear(expected: Float, actual: Float, eps: Float = 0.001f, msg: String = "") {
        assertEquals(msg, expected, actual, eps)
    }

    @Test
    fun snapMoveSnapsEdgeToNeighbourAndGridsTheFreeAxis() {
        val start = Bounds(100f, 200f, 150f, 220f)
        val other = Bounds(203f, 300f, 300f, 400f)
        // rawDx 50 puts the right edge at 200, 3 pt short of the neighbour's
        // left edge. rawDy 1 is not near any target so Y falls back to the grid.
        val s = DirectGeometry.snapMove(start, 50f, 1f, listOf(other), page, grid = 8f)
        assertNear(53f, s.dx, msg = "edge snap should add +3")
        assertNear(203f, s.guideX!!)
        assertNear(0f, s.dy, msg = "minY 201 grids back to 200")
        assertNull(s.guideY)
    }

    @Test
    fun snapMoveSnapsCentresAndPageEdges() {
        // Centre 150 -> 200 after dx 50; other's centre is at 202.
        val start = Bounds(100f, 300f, 200f, 320f)
        val other = Bounds(100f, 100f, 304f, 600f)
        val cx = DirectGeometry.snapMove(start, 50f, 0f, listOf(other), page)
        assertNear(52f, cx.dx, msg = "centre to centre")
        assertNear(202f, cx.guideX!!)
        assertNear(0f, cx.dy)
        assertNull(cx.guideY)

        // Page left edge acts as a snap target even with no other objects.
        val edge = DirectGeometry.snapMove(Bounds(50f, 50f, 100f, 80f), -47f, 0f, emptyList(), page)
        assertNear(-50f, edge.dx)
        assertNear(0f, edge.guideX!!)
        assertEquals(0f, edge.dy, 0f)
    }

    @Test
    fun snapMoveWithoutGridOrTargetsKeepsRawDelta() {
        val start = Bounds(100f, 200f, 150f, 220f)
        val s = DirectGeometry.snapMove(start, 13.37f, -4.2f, emptyList(), Bounds(0f, 0f, 0f, 0f))
        assertNear(13.37f, s.dx)
        assertNear(-4.2f, s.dy)
        assertNull(s.guideX)
        assertNull(s.guideY)
    }

    @Test
    fun snapMoveThresholdIsExclusiveBeyondLimit() {
        val start = Bounds(100f, 200f, 150f, 220f)
        val other = Bounds(205f, 100f, 300f, 300f)
        // moved maxX with rawDx 50 is 200 -> 5 pt from 205, within threshold.
        val within = DirectGeometry.snapMove(start, 50f, 0f, listOf(other), page, threshold = 5f)
        assertNear(55f, within.dx)
        assertNotNull(within.guideX)
        // Threshold 4.9 excludes it.
        val outside = DirectGeometry.snapMove(start, 50f, 0f, listOf(other), page, threshold = 4.9f)
        assertNear(50f, outside.dx)
        assertNull(outside.guideX)
    }

    @Test
    fun resizeCornerKeepsOppositeCornerAndScalesProportionally() {
        val start = Bounds(100f, 100f, 200f, 150f)
        // BR is the bottom-right corner in PDF space (y grows up): dragging it
        // right and down (negative dy) grows the box, anchored top-left.
        val r = DirectGeometry.resize(start, HandleId.BR, 30f, -10f, emptyList(), page)
        assertNear(100f, r.anchorX)
        assertNear(150f, r.anchorY)
        assertNear(1.3f, r.sx)
        assertNear(1.2f, r.sy)
        assertNear(230f, r.bounds.maxX)
        assertNear(150f, r.bounds.maxY)
        assertNear(100f, r.bounds.minX)
        assertNear(90f, r.bounds.minY)
        assertNull(r.guideX)
        assertNull(r.guideY)

        // Dragging BR up (positive dy) shrinks the height while the top stays.
        val shrink = DirectGeometry.resize(start, HandleId.BR, 0f, 10f, emptyList(), page)
        assertNear(110f, shrink.bounds.minY)
        assertNear(150f, shrink.bounds.maxY)
        assertNear(0.8f, shrink.sy)

        // Dragging the top-left handle: anchor is the bottom-right corner.
        val tl = DirectGeometry.resize(start, HandleId.TL, -20f, 10f, emptyList(), page)
        assertNear(200f, tl.anchorX)
        assertNear(100f, tl.anchorY)
        assertNear(80f, tl.bounds.minX)
        assertNear(160f, tl.bounds.maxY)
        assertNear(1.2f, tl.sx)
        assertNear(1.2f, tl.sy)
    }

    @Test
    fun resizeEdgeHandleOnlyChangesOneAxis() {
        val start = Bounds(100f, 100f, 200f, 150f)
        val r = DirectGeometry.resize(start, HandleId.R, 48f, 99f, emptyList(), page, grid = 8f)
        assertNear(1.48f, r.sx)
        assertNear(1f, r.sy)
        assertNear(100f, r.anchorX)
        assertNear(125f, r.anchorY)
        assertNear(248f, r.bounds.maxX)
        assertNear(150f, r.bounds.maxY)
    }

    @Test
    fun resizeSnapsMovingEdgeToNeighbourOrGrid() {
        val start = Bounds(100f, 100f, 200f, 150f)
        val other = Bounds(250f, 300f, 400f, 400f)
        val snapped = DirectGeometry.resize(start, HandleId.R, 48f, 0f, listOf(other), page, grid = 8f)
        assertNear(250f, snapped.bounds.maxX, msg = "snapped to neighbour left edge")
        assertNear(250f, snapped.guideX!!)
        assertNear(1.5f, snapped.sx)

        // TL free edge 99 grids to 96.
        val grid = DirectGeometry.resize(start, HandleId.TL, -1f, 0f, emptyList(), page, grid = 8f)
        assertNear(96f, grid.bounds.minX)
        assertNear(1.04f, grid.sx)
        assertNull(grid.guideX)
    }

    @Test
    fun resizeClampsToMinimumSize() {
        val start = Bounds(100f, 100f, 200f, 150f)
        val tl = DirectGeometry.resize(start, HandleId.TL, 500f, 500f, emptyList(), page)
        assertNear(196f, tl.bounds.minX)
        assertNear(4f, tl.bounds.width)
        assertNear(100f, tl.bounds.minY)
        assertNear(550f, tl.bounds.height)
        assertNear(200f, tl.anchorX)
        assertNear(100f, tl.anchorY)
        assertNear(0.04f, tl.sx)
        assertNear(11f, tl.sy)

        // BR pushed far left and far up shrinks to the 4 pt minimum, top-left
        // anchor (100, 150) unchanged.
        val br = DirectGeometry.resize(start, HandleId.BR, -500f, 500f, emptyList(), page)
        assertNear(104f, br.bounds.maxX)
        assertNear(146f, br.bounds.minY)
        assertNear(150f, br.bounds.maxY)
        assertNear(4f, br.bounds.width)
        assertNear(4f, br.bounds.height)
        assertNear(100f, br.anchorX)
        assertNear(150f, br.anchorY)
    }

    @Test
    fun rotationMagnetSnapsOnlyNearStepMultiples() {
        assertEquals(15f, DirectGeometry.rotationMagnet(13f), 0f)
        assertEquals(15f, DirectGeometry.rotationMagnet(11f), 0f)
        assertEquals(10.9f, DirectGeometry.rotationMagnet(10.9f), 0f)
        assertEquals(-30f, DirectGeometry.rotationMagnet(-28.5f), 0f)
        assertEquals(45f, DirectGeometry.rotationMagnet(46f), 0f)
        assertEquals(0f, DirectGeometry.rotationMagnet(1.5f), 0f)
        assertEquals(100f, DirectGeometry.rotationMagnet(100f), 0f)
        assertEquals(30f, DirectGeometry.rotationMagnet(28f, step = 10f, threshold = 2f), 0f)
    }

    @Test
    fun shiftTranslatesBounds() {
        val b = DirectGeometry.shift(Bounds(1f, 2f, 3f, 4f), 10f, -5f)
        assertNear(11f, b.minX)
        assertNear(-3f, b.minY)
        assertNear(13f, b.maxX)
        assertNear(-1f, b.maxY)
    }
}
