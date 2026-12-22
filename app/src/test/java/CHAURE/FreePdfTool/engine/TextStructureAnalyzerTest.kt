package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TextStructureAnalyzerTest {

    private fun analyze(pages: List<String>, index: Int = 0): Pair<PDDocument, SemanticPage> {
        val doc = PdfTestKit.load(pages)
        val parsed = ContentStreamEngine.parse(doc.getPage(index))
        return doc to TextStructureAnalyzer.analyze(parsed)
    }

    @Test
    fun groupsWordsIntoLinesAndParagraphs() {
        val content = buildString {
            append(PdfTestKit.line(72f, 720f, "First paragraph line"))
            append(PdfTestKit.line(72f, 704f, "second line here"))
            append(PdfTestKit.line(72f, 650f, "Another block starts"))
            append(PdfTestKit.line(72f, 634f, "and ends now"))
        }
        val (doc, sem) = analyze(listOf(content))
        val wordTexts = sem.words.map { it.text }
        listOf("First", "paragraph", "line", "second", "here", "Another", "block", "starts", "and", "ends", "now")
            .forEach { assertTrue("word $it missing from $wordTexts", wordTexts.contains(it)) }
        assertEquals(12, sem.words.size)
        assertEquals(4, sem.lines.size)
        assertEquals(2, sem.blocks.size)
        val firstBlock = sem.blocks.first { it.text.startsWith("First") }
        assertEquals("First paragraph line\nsecond line here", firstBlock.text)
        assertNotNull("word slices point at a real run", sem.words.first().slices.firstOrNull())
        assertEquals(TextAlignment.LEFT, firstBlock.style!!.alignment)
        // A tap at the block picks the top-level object at this granularity.
        val hit = sem.hit(Granularity.BLOCK, firstBlock.bounds.minX + 4f, firstBlock.bounds.minY + 4f)
        assertEquals(SemanticKind.BLOCK, hit?.kind)
        doc.close()
    }

    @Test
    fun detectsTableRowsCellsAndRowHits() {
        val rows = listOf(
            Triple("Name", "Qty", "Price"),
            Triple("Apple", "3", "$1.50"),
            Triple("Banana", "12", "$3.00"),
        )
        val content = buildString {
            rows.forEachIndexed { i, (a, b, c) ->
                val y = 700f - i * 16f
                append(PdfTestKit.line(72f, y, a))
                append(PdfTestKit.line(220f, y, b))
                append(PdfTestKit.line(340f, y, c))
            }
        }
        val (doc, sem) = analyze(listOf(content))
        assertEquals("one table expected", 1, sem.tables.size)
        val table = sem.tables[0]
        assertEquals(3, table.rows.size)
        assertEquals(3, table.columnBounds.size)
        assertEquals(listOf("Name", "Qty", "Price"), table.rows[0].cells.map { it.text })
        assertEquals(listOf("Apple", "3", "$1.50"), table.rows[1].cells.map { it.text })
        assertEquals(listOf("Banana", "12", "$3.00"), table.rows[2].cells.map { it.text })
        assertTrue("table bounds cover all columns", table.bounds.minX <= 72.5f && table.bounds.maxX >= 360f)
        assertEquals("three column bounds", 3, table.columnBounds.size)
        // Row granularity picks the row even when tapping in an empty cell gap.
        val midRow = table.rows[1]
        val hit = sem.hit(Granularity.ROW, 300f, 683f)
        assertNotNull(hit)
        assertEquals(SemanticKind.TABLE_ROW, hit!!.kind)
        assertEquals(1, hit.rowIndex)
        assertTrue(hit.text.contains("Apple"))
        // Word granularity inside a cell picks just that word.
        val wordHit = sem.hit(Granularity.WORD, 76f, 689f)
        assertEquals("Apple", wordHit?.text)
        // Cells are included as TABLE_CELL objects and line objects are tagged.
        val cells = sem.objects.filter { it.kind == SemanticKind.TABLE_CELL }
        assertEquals(9, cells.size)
        assertTrue(sem.lines.all { it.tableId == table.id && it.kind == SemanticKind.LINE })
        assertEquals(table.rows[1].objectId, hit?.id)
        doc.close()
    }

    @Test
    fun twoColumnProseIsNotMistakenForATable() {
        val col1 = listOf(
            "alpha beta gamma delta epsilon",
            "zeta eta theta iota kappa",
            "lambda mu nu xi omicron",
            "pi rho sigma tau upsilon",
        )
        val col2 = listOf(
            "one two three four five",
            "six seven eight nine ten",
            "eleven twelve thirteen fourteen",
            "fifteen sixteen seventeen eighteen",
        )
        val content = buildString {
            for (i in 0 until 4) {
                val y = 700f - i * 16f
                append(PdfTestKit.line(72f, y, col1[i]))
                append(PdfTestKit.line(330f, y, col2[i]))
            }
        }
        val (doc, sem) = analyze(listOf(content))
        assertTrue("prose columns must not be reported as a table", sem.tables.isEmpty())
        assertTrue(sem.lines.none { it.tableId != null })
        assertTrue("all lines are still detected", sem.lines.size >= 8)
        doc.close()
    }

    private fun widthsOf(texts: List<String>): List<Float> {
        val probe = PdfTestKit.load(listOf(texts.withIndex().joinToString("") { (i, t) ->
            PdfTestKit.line(72f, 700f - i * 16f, t)
        }))
        val sem = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(probe.getPage(0)))
        val result = texts.map { t -> sem.lines.first { it.text == t }.bounds.width }
        probe.close()
        return result
    }

    @Test
    fun paragraphAlignmentDetection() {
        // Probe natural widths, then position the lines for each alignment.
        val centerTexts = listOf("Center Title Here", "Middle Line", "Another Middle", "End")
        val centerW = widthsOf(centerTexts)
        val centerContent = centerTexts.withIndex().joinToString("") { (i, t) ->
            PdfTestKit.line(306f - centerW[i] / 2f, 700f - i * 16f, t)
        }
        val (docC, semC) = analyze(listOf(centerContent))
        assertEquals("one centred paragraph", 1, semC.blocks.size)
        assertEquals(TextAlignment.CENTER, semC.blocks[0].style!!.alignment)
        docC.close()

        val rightTexts = listOf("Right aligned heading", "A second line", "Third line here", "End")
        val rightW = widthsOf(rightTexts)
        val rightContent = rightTexts.withIndex().joinToString("") { (i, t) ->
            PdfTestKit.line(500f - rightW[i], 700f - i * 16f, t)
        }
        val (docR, semR) = analyze(listOf(rightContent))
        assertEquals("one right-aligned paragraph", 1, semR.blocks.size)
        assertEquals(TextAlignment.RIGHT, semR.blocks[0].style!!.alignment)
        docR.close()

        val leftTexts = listOf("Left aligned heading", "A second line", "Third line here", "End")
        val leftContent = leftTexts.withIndex().joinToString("") { (i, t) ->
            PdfTestKit.line(72f, 700f - i * 16f, t)
        }
        val (docL, semL) = analyze(listOf(leftContent))
        assertEquals(TextAlignment.LEFT, semL.blocks[0].style!!.alignment)
        docL.close()
    }

    @Test
    fun justifiedParagraphIsDetected() {
        val body = listOf(
            "This body line is stretched wide",
            "Another stretched body line",
            "Third stretched body line",
        )
        val natural = widthsOf(body)
        val target = 360f
        val content = buildString {
            body.forEachIndexed { i, t ->
                val pct = target / natural[i] * 100f
                append(PdfTestKit.scaledLine(72f, 700f - i * 16f, t, pct))
            }
            append(PdfTestKit.line(72f, 652f, "Short final line."))
        }
        val doc = PdfTestKit.load(listOf(content))
        val sem = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(doc.getPage(0)))
        assertEquals("one justified paragraph", 1, sem.blocks.size)
        assertEquals(TextAlignment.JUSTIFY, sem.blocks[0].style!!.alignment)
        doc.close()
    }

    @Test
    fun reconcilerFollowsMovedWordToItsNewId() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val before = TextStructureAnalyzer.analyze(parsed)
        val helloOld = PdfTestKit.word(before, "Hello")!!
        val result = DirectEditEngine.transformSlices(
            doc, page, parsed, helloOld.slices, Affine.translate(40f, 60f),
        )
        assertTrue(result is DirectResult.Applied)
        val after = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val helloNew = PdfTestKit.word(after, "Hello")!!

        val rec = SemanticReconciler(before, after)
        assertEquals(helloNew.id, rec.map(helloOld.id))
        val mappedSet = rec.mapAll(listOf(helloOld.id, PdfTestKit.word(before, "World")!!.id))
        assertTrue(mappedSet.contains(helloNew.id))
        assertTrue(mappedSet.contains(PdfTestKit.word(after, "World")!!.id))
    }

    @Test
    fun reconcilerDropsSelectionWhenObjectWasDeleted() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val before = TextStructureAnalyzer.analyze(parsed)
        val worldOld = PdfTestKit.word(before, "World")!!
        val result = DirectEditEngine.deleteSlices(doc, page, parsed, worldOld.slices)
        assertTrue(result is DirectResult.Applied)
        val after = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val rec = SemanticReconciler(before, after)
        assertNull("deleted word no longer resolves", rec.map(worldOld.id))
        val helloNew = PdfTestKit.word(after, "Hello")!!
        assertEquals(helloNew.id, rec.map(PdfTestKit.word(before, "Hello")!!.id))
    }
}
