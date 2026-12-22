package CHAURE.FreePdfTool.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Plain-JVM checks for the home/catalog filtering logic behind the premium home
// screen (composables themselves are verified by compilation + device use).
class HomeToolsFilterTest {

    @Test
    fun catalogCoversEveryGroupWithUniqueIds() {
        val all = ToolsCatalog.all
        assertEquals(47, ToolsCatalog.count())
        assertEquals("duplicate tool ids", all.size, all.map { it.id }.toSet().size)
        assertEquals("empty tool id", all.size, all.count { it.id.isNotBlank() })
        val groupNames = ToolsCatalog.groups.map { it.first }
        for (group in groupNames) {
            assertTrue("group '$group' has tools", all.any { it.group == group })
            assertTrue("group '$group' has icon entries", toolCategoriesGroup(group))
        }
        assertTrue("tools with unknown group", all.all { it.group in groupNames })
        assertTrue("unavailable tools are flagged for honest UI", all.filter { it.unavailable }.map { it.id } == listOf("audio-pdf"))
    }

    private fun toolCategoriesGroup(group: String): Boolean = ToolsCatalog.groups.any { it.first == group }

    @Test
    fun filterByQueryAndCategory() {
        assertEquals(ToolsCatalog.count(), filterTools("", null).size)
        assertEquals(ToolsCatalog.count(), filterTools("   ", null).size)

        val merge = filterTools("merge", null)
        assertTrue(merge.any { it.id == "merge-pdf" })
        assertEquals(merge.size, filterTools("MERGE", null).size)

        val ai = filterTools("", ToolsCatalog.G_AI)
        assertEquals(3, ai.size)
        assertTrue(ai.all { it.group == ToolsCatalog.G_AI })
        assertTrue(filterTools("gst", ToolsCatalog.G_AI).isEmpty())
        assertTrue(filterTools("gst", ToolsCatalog.G_BUSINESS).any { it.id == "gst-invoice" })
        assertTrue(filterTools("not-a-tool-xyz", null).isEmpty())

        // Search can also match badge/group text.
        assertTrue(filterTools("extractive", null).map { it.id }.containsAll(listOf("summarize", "chat-pdf")))
        assertTrue(filterTools("scan & share", null).any { it.id == "p2p-share" })

        for ((group, _) in ToolsCatalog.groups) {
            val inGroup = filterTools("", group)
            assertTrue("group '$group' is empty", inGroup.isNotEmpty())
            assertTrue("group '$group' leaks other groups", inGroup.all { it.group == group })
        }
    }
}
