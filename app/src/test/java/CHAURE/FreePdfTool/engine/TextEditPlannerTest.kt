package CHAURE.FreePdfTool.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TextEditPlannerTest {

    private fun obj(
        id: String,
        kind: SemanticKind,
        text: String,
        bounds: Bounds,
        slices: List<TextSlice>,
    ) = SemanticObject(id, kind, text, bounds, slices = slices)

    private fun slice(run: Int, start: Int, end: Int, text: String = "x") =
        TextSlice(run, start, end, text)

    private fun page(
        objects: List<SemanticObject>,
        lines: List<SemanticObject> = emptyList(),
    ) = SemanticPage(
        objects = objects,
        words = emptyList(),
        lines = lines,
        blocks = emptyList(),
        tables = emptyList(),
    )

    @Test
    fun dedupeSlicesDropsNestedAndEmptySlicesPerRun() {
        val raw = listOf(
            slice(1, 10, 40),
            slice(1, 12, 20), // nested word
            slice(1, 20, 30), // nested word
            slice(1, 45, 50), // disjoint sibling
            slice(1, 50, 50), // empty
            slice(2, 0, 5),
            slice(2, 3, 9), // partial overlap is kept (not contained)
        )
        val out = TextEditPlanner.dedupeSlices(raw)
        assertEquals(
            listOf(1 to 10 to 40, 1 to 45 to 50, 2 to 0 to 5, 2 to 3 to 9),
            out.map { it.runId to it.startByte to it.endByte },
        )
    }

    @Test
    fun dedupeSlicesIsOrderIndependent() {
        val a = DirectTestSlices.run1
        val out = TextEditPlanner.dedupeSlices(a.reversed())
        assertEquals(listOf(5 to 25), out.map { it.startByte to it.endByte })
    }

    @Test
    fun linesForSplitsMultiLineBlockTopDown() {
        val blockSlice = slice(1, 0, 30)
        val block = obj("b", SemanticKind.BLOCK, "Top\nBottom", Bounds(72f, 600f, 300f, 720f), listOf(blockSlice))
        val low = obj(
            "low", SemanticKind.LINE, "Bottom", Bounds(72f, 600f, 200f, 615f),
            listOf(slice(1, 15, 30)),
        )
        val high = obj(
            "high", SemanticKind.LINE, "Top", Bounds(72f, 700f, 200f, 715f),
            listOf(slice(1, 0, 15)),
        )
        val unrelated = obj(
            "other", SemanticKind.LINE, "Elsewhere", Bounds(400f, 100f, 500f, 115f),
            listOf(slice(2, 0, 9)),
        )
        val sem = page(listOf(block, low, high, unrelated), listOf(low, high, unrelated))
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 700f, "Top") + PdfTestKit.line(72f, 600f, "Bottom")))
        val parsed = ContentStreamEngine.parse(doc.getPage(0))
        val lines = TextEditPlanner.linesFor(sem, block, parsed)
        assertEquals(listOf("high", "low"), lines.map { it.id })
        doc.close()
    }

    @Test
    fun linesForNonBlockAndSingleLineBlocksReturnObject() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 700f, "Top")))
        val parsed = ContentStreamEngine.parse(doc.getPage(0))
        val block = obj("b", SemanticKind.BLOCK, "Top", Bounds(72f, 700f, 100f, 712f), listOf(slice(1, 0, 3)))
        val word = obj("w", SemanticKind.WORD, "Top", Bounds(72f, 700f, 100f, 712f), listOf(slice(1, 0, 3)))
        val onlyChild = obj("l", SemanticKind.LINE, "Top", Bounds(72f, 700f, 100f, 712f), listOf(slice(1, 0, 3)))
        val sem = page(listOf(block, word, onlyChild), listOf(onlyChild))
        assertSame(word, TextEditPlanner.linesFor(sem, word, parsed).single())
        assertSame(block, TextEditPlanner.linesFor(sem, block, parsed).single())
        doc.close()
    }

    private fun twoLineSetup(): Triple<SemanticPage, SemanticObject, ParsedPage> {
        val block = obj("b", SemanticKind.BLOCK, "Top\nBottom", Bounds(72f, 600f, 300f, 720f), listOf(slice(1, 0, 30)))
        val low = obj("low", SemanticKind.LINE, "Bottom", Bounds(72f, 600f, 200f, 615f), listOf(slice(1, 15, 30)))
        val high = obj("high", SemanticKind.LINE, "Top", Bounds(72f, 700f, 200f, 715f), listOf(slice(1, 0, 15)))
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 700f, "Top") + PdfTestKit.line(72f, 600f, "Bottom")))
        val parsed = ContentStreamEngine.parse(doc.getPage(0))
        doc.close()
        return Triple(page(listOf(block, low, high), listOf(high, low)), block, parsed)
    }

    @Test
    fun planSplitsLinesAndFoldsExtrasIntoLastLine() {
        val (sem, block, parsed) = twoLineSetup()
        val two = TextEditPlanner.plan(sem, block, parsed, "Hello\nWorld")
        assertEquals(listOf("Hello", "World"), two.texts)
        assertEquals(listOf("high", "low"), two.lines.map { it.id })

        // Extra lines fold into the last target separated by a space.
        val three = TextEditPlanner.plan(sem, block, parsed, "A\nB\nC\r\nD")
        assertEquals(listOf("A", "B C D"), three.texts)

        // Missing parts clear the remaining lines.
        val one = TextEditPlanner.plan(sem, block, parsed, "Only")
        assertEquals(listOf("Only", ""), one.texts)

        // Trailing newline leaves the last line empty.
        val trailing = TextEditPlanner.plan(sem, block, parsed, "First\n")
        assertEquals(listOf("First", ""), trailing.texts)
        assertTrue(trailing.lines.size == 2)
    }

    @Test
    fun planOnSingleTargetFoldsNewlinesIntoSpaces() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 700f, "Word")))
        val parsed = ContentStreamEngine.parse(doc.getPage(0))
        doc.close()
        val word = obj("w", SemanticKind.WORD, "Word", Bounds(72f, 700f, 100f, 712f), listOf(slice(1, 0, 4)))
        val plan = TextEditPlanner.plan(page(listOf(word)), word, parsed, " Alpha \n Beta ")
        assertEquals(listOf("Alpha  Beta"), plan.texts)
        assertEquals(1, plan.lines.size)
    }
}

// Helper fixtures kept outside the test class so the nested-slice case reads
// clearly.
private object DirectTestSlices {
    val run1 = listOf(
        TextSlice(0, 5, 25, "outer"),
        TextSlice(0, 20, 20, ""),
        TextSlice(0, 8, 12, "inner"),
    )
}
