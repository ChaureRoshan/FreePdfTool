package CHAURE.FreePdfTool.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class SemanticGroupsTest {

    @Test
    fun expandGroupsAddsWholeGroupTransitively() {
        val groups = listOf(
            setOf("a", "b"),
            setOf("c", "d"),
            setOf("b", "c"),
            setOf("x", "y"),
        )
        assertEquals(setOf("a", "b", "c", "d"), expandGroups(listOf("a"), groups))
        assertEquals(setOf("b", "c", "d"), expandGroups(listOf("c"), groups).intersect(setOf("b", "c", "d")))
        assertEquals(setOf("a", "b", "c", "d"), expandGroups(listOf("a", "d"), groups))
    }

    @Test
    fun expandGroupsLeavesUngroupedIdsAlone() {
        val groups = listOf(setOf("a", "b"))
        assertEquals(setOf("z"), expandGroups(listOf("z"), groups))
        assertEquals(emptySet<String>(), expandGroups(emptyList(), groups))
        assertEquals(setOf("q", "a", "b"), expandGroups(listOf("q", "a"), groups))
        assertEquals(setOf("a"), expandGroups(listOf("a"), emptyList()))
    }
}
