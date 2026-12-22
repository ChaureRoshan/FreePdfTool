package CHAURE.FreePdfTool.engine

import org.junit.Assert.*
import org.junit.Test

class ObjectTreeTest {
    @Test fun deepGroupsKeepSelectionAndOrder() {
        fun group(id: Int, items: List<DrawNode>) =
            DrawNode(id, NodeKind.GROUP, "", "", 0, 0, null, null, "", items)
        val first = group(0, emptyList())
        var tree = first
        for (n in 1..12000) tree = group(n, listOf(tree))
        assertSame(first, findNode(tree, 0))
        assertEquals(12001, collectGroupIds(tree).size)
        assertNull(findNode(tree, -1))
    }

    @Test fun reflectedBoundsIgnoreEmptyObjects() {
        val input = Bounds.of(1f, 2f, 3f, 4f).union(Bounds.empty())
        val transform = Affine(-2f, 1f, 3f, 2f, 4f, -1f)
        val result = transform.mapBounds(input)
        assertEquals(2f, result.minX, .001f)
        assertEquals(20f, result.maxX, .001f)
        assertEquals(4f, result.minY, .001f)
        assertEquals(15f, result.maxY, .001f)
        assertFalse(transform.mapBounds(Bounds.empty()).isValid)
    }
}
