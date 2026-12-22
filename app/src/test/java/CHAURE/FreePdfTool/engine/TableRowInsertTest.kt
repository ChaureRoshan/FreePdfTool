package CHAURE.FreePdfTool.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TableRowInsertTest {

    private fun tableContent(rows: List<Triple<String, String, String>>): String = buildString {
        rows.forEachIndexed { i, (a, b, c) ->
            val y = 700f - i * 16f
            append(PdfTestKit.line(72f, y, a))
            append(PdfTestKit.line(220f, y, b))
            append(PdfTestKit.line(340f, y, c))
        }
    }

    private val rows = listOf(
        Triple("Name", "Qty", "Price"),
        Triple("Apple", "3", "\$1.50"),
        Triple("Banana", "12", "\$3.00"),
    )

    @Test
    fun insertBelowAddsTypedRowAndShiftsRowsBelow() {
        val doc = PdfTestKit.load(listOf(tableContent(rows)))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()
        val bananaBefore = table.rows[2].cells[0].bounds.copy()

        val result = TableRowEditor.insertRow(
            doc, page, parsed, sem, table.id, 1, above = false,
            newCells = listOf("Cherry", "5", "\$2.00"),
        )
        assertTrue("insert below applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val t2 = sem2.tables.single()
        assertEquals(4, t2.rows.size)
        assertEquals(listOf("Name", "Qty", "Price"), t2.rows[0].cells.map { it.text })
        assertEquals(listOf("Apple", "3", "\$1.50"), t2.rows[1].cells.map { it.text })
        assertEquals(listOf("Cherry", "5", "\$2.00"), t2.rows[2].cells.map { it.text })
        assertEquals(listOf("Banana", "12", "\$3.00"), t2.rows[3].cells.map { it.text })
        val bananaAfter = t2.rows[3].cells[0].bounds
        assertTrue("Banana pushed down one pitch", bananaAfter.maxY < bananaBefore.maxY - 10f)
        val cherry = t2.rows[2].cells[0].bounds
        assertEquals(bananaBefore.minX, cherry.minX, 0.8f)
        doc.close()
    }

    @Test
    fun insertAboveAndBelowLastCoverAllPositions() {
        val doc = PdfTestKit.load(listOf(tableContent(rows)))
        val page = doc.getPage(0)

        // Above the first row.
        var parsed = ContentStreamEngine.parse(page)
        var sem = TextStructureAnalyzer.analyze(parsed)
        var table = sem.tables.single()
        var r = TableRowEditor.insertRow(
            doc, page, parsed, sem, table.id, 0, above = true,
            newCells = listOf("Top", "0", "\$0"),
        )
        assertTrue("insert above first: ${(r as? DirectResult.Failed)?.message}", r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        sem = TextStructureAnalyzer.analyze(parsed)
        table = sem.tables.single()
        assertEquals(
            listOf(
                listOf("Top", "0", "\$0"),
                listOf("Name", "Qty", "Price"),
                listOf("Apple", "3", "\$1.50"),
                listOf("Banana", "12", "\$3.00"),
            ),
            table.rows.map { row -> row.cells.map { it.text } },
        )

        // Below the last row.
        r = TableRowEditor.insertRow(
            doc, page, parsed, sem, table.id, table.rows.lastIndex, above = false,
            newCells = listOf("Last", "9", "\$9.00"),
        )
        assertTrue("insert below last: ${(r as? DirectResult.Failed)?.message}", r is DirectResult.Applied)
        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val t2 = sem2.tables.single()
        assertEquals(5, t2.rows.size)
        assertEquals(listOf("Last", "9", "\$9.00"), t2.rows.last().cells.map { it.text })
        doc.close()
    }

    @Test
    fun insertAboveMiddlePutsRowBetweenAndMovesOthers() {
        val doc = PdfTestKit.load(listOf(tableContent(rows)))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()
        val r = TableRowEditor.insertRow(
            doc, page, parsed, sem, table.id, 1, above = true,
            newCells = listOf("Apricot", "4", "\$2.25"),
        )
        assertTrue("insert above middle: ${(r as? DirectResult.Failed)?.message}", r is DirectResult.Applied)
        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val texts = sem2.tables.single().rows.map { row -> row.cells.map { it.text } }
        assertEquals(
            listOf(
                listOf("Name", "Qty", "Price"),
                listOf("Apricot", "4", "\$2.25"),
                listOf("Apple", "3", "\$1.50"),
                listOf("Banana", "12", "\$3.00"),
            ),
            texts,
        )
        doc.close()
    }

    @Test
    fun insertMovesHorizontalRulesBelowAndRejectsBlankRow() {
        val rule = "0 0 0 RG 1 w 72 676 m 380 676 l S\n"
        val doc = PdfTestKit.load(listOf(tableContent(rows) + rule))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()
        val blank = TableRowEditor.insertRow(
            doc, page, parsed, sem, table.id, 1, above = false,
            newCells = listOf("", " ", ""),
        )
        assertTrue("blank row is rejected", blank is DirectResult.Failed)

        val r = TableRowEditor.insertRow(
            doc, page, parsed, sem, table.id, 1, above = false,
            newCells = listOf("Cherry", "", ""),
        )
        assertTrue("insert with one cell applies", r is DirectResult.Applied)
        val reparsed = ContentStreamEngine.parse(page)
        val sem2 = TextStructureAnalyzer.analyze(reparsed)
        val newRow = sem2.tables.single().rows[2]
        assertEquals("Cherry", newRow.cells.single { it.colIndex == 0 }.text)
        val ruleLeaf = reparsed.leaves.single { it.kind == NodeKind.PATH }
        assertTrue("rule moved down", ruleLeaf.bounds!!.maxY < 670f)
        assertNotNull(PdfTestKit.word(sem2, "Banana"))
        doc.close()
    }
}
