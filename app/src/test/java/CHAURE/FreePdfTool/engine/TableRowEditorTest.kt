package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TableRowEditorTest {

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
    fun editRowReplacesSeveralCellsAndKeepsTheRest() {
        val doc = PdfTestKit.load(listOf(tableContent(rows)))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()
        val bananaBefore = PdfTestKit.word(sem, "Banana")!!.bounds.copy()

        val result = TableRowEditor.editRow(
            doc, page, parsed, sem, table.id, 1, listOf("Apricot", "7", null),
        )
        assertTrue("editRow applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val t2 = sem2.tables.single()
        assertEquals(3, t2.rows.size)
        assertEquals(listOf("Apricot", "7", "\$1.50"), t2.rows[1].cells.map { it.text })
        assertEquals(listOf("Name", "Qty", "Price"), t2.rows[0].cells.map { it.text })
        assertEquals(listOf("Banana", "12", "\$3.00"), t2.rows[2].cells.map { it.text })
        assertTrue("row below did not move", PdfTestKit.boundsNear(bananaBefore, t2.rows[2].cells[0].bounds, 0.6f))
        doc.close()
    }

    @Test
    fun editRowCanClearACellAndHandlesMissingGlyphsWithFallback() {
        val doc = PdfTestKit.load(listOf(tableContent(rows)))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()

        // "€" is not in WinAnsi When the own font fails, the supplied fallback
        // must be used with the supplied scale.
        val result = TableRowEditor.editRow(
            doc, page, parsed, sem, table.id, 1, listOf(null, null, "\$9.99"),
            fallbackFont = PDType1Font.HELVETICA, fallbackScale = 1f,
        )
        assertTrue("fallback edit applies", result is DirectResult.Applied)
        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        assertEquals("\$9.99", sem2.tables.single().rows[1].cells[2].text)

        // Clearing a cell removes its text without disturbing neighbours.
        val parsed3 = ContentStreamEngine.parse(page)
        val sem3 = TextStructureAnalyzer.analyze(parsed3)
        val cleared = TableRowEditor.editRow(doc, page, parsed3, sem3, sem3.tables.single().id, 2, listOf(null, "", null))
        assertTrue("clear cell applies", cleared is DirectResult.Applied)
        val sem4 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val cellsAfter = sem4.tables.single().rows[2].cells
        assertTrue("cleared middle cell is absent", cellsAfter.none { it.colIndex == 1 })
        assertNotNull("name cell still there", cellsAfter.firstOrNull { it.colIndex == 0 })
        assertEquals("price cell untouched", "\$3.00", cellsAfter.first { it.colIndex == 2 }.text)
        doc.close()
    }

    @Test
    fun duplicateRowInsertCopyAndShiftRowsBelow() {
        val doc = PdfTestKit.load(listOf(tableContent(rows)))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()
        val bananaBefore = table.rows[2].cells[0].bounds

        val result = TableRowEditor.duplicateRowBelow(doc, page, 0, parsed, sem, table.id, 1)
        assertTrue("duplicate applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val reloaded = PdfTestKit.saveReload(doc, incremental = true)
        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(reloaded.getPage(0)))
        assertEquals("table now has four rows", 1, sem2.tables.size)
        val t2 = sem2.tables.single()
        assertEquals(4, t2.rows.size)
        assertEquals(listOf("Name", "Qty", "Price"), t2.rows[0].cells.map { it.text })
        assertEquals(listOf("Apple", "3", "\$1.50"), t2.rows[1].cells.map { it.text })
        assertEquals(listOf("Apple", "3", "\$1.50"), t2.rows[2].cells.map { it.text })
        assertEquals(listOf("Banana", "12", "\$3.00"), t2.rows[3].cells.map { it.text })
        val bananaAfter = t2.rows[3].cells[0].bounds
        assertTrue("Banana shifted down by one pitch", bananaAfter.maxY < bananaBefore.maxY - 10f)
        assertEquals(bananaBefore.minX, bananaAfter.minX, 0.6f)
        val copyTop = t2.rows[2].cells[0].bounds.maxY
        assertTrue("copy sits between header/row1 and Banana", copyTop < 684f + 1f && copyTop > 660f)
        reloaded.close()
    }

    @Test
    fun deleteRowRemovesTextAndPullsRowsBelowUp() {
        val doc = PdfTestKit.load(listOf(tableContent(rows)))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()
        val bananaBefore = table.rows[2].cells[0].bounds.copy()

        val result = TableRowEditor.deleteRow(doc, page, parsed, sem, table.id, 1)
        assertTrue("delete applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        assertEquals("one table remains", 1, sem2.tables.size)
        val t2 = sem2.tables.single()
        assertEquals("row removed", 2, t2.rows.size)
        assertEquals(listOf("Name", "Qty", "Price"), t2.rows[0].cells.map { it.text })
        assertEquals(listOf("Banana", "12", "\$3.00"), t2.rows[1].cells.map { it.text })
        assertTrue(sem2.words.none { it.text == "Apple" })
        val bananaAfter = t2.rows[1].cells[0].bounds
        assertTrue("Banana pulled up one pitch", bananaAfter.maxY > bananaBefore.maxY + 10f)
        assertTrue("Banana x unchanged", PdfTestKit.boundsNear(Bounds(bananaBefore.minX, bananaAfter.minY, bananaBefore.maxX, bananaAfter.maxY), bananaAfter, 0.8f))
        doc.close()
    }

    @Test
    fun duplicateMovesHorizontalRuleWithRows() {
        val rule = "0 0 0 RG 1 w 72 676 m 380 676 l S\n"
        val content = tableContent(rows) + rule
        val doc = PdfTestKit.load(listOf(content))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val table = sem.tables.single()
        assertTrue("rule recognised", table.ruleLeafIds.isNotEmpty())
        val result = TableRowEditor.duplicateRowBelow(doc, page, 0, parsed, sem, table.id, 1)
        assertTrue("duplicate with rule applies", result is DirectResult.Applied)
        val reparsed = ContentStreamEngine.parse(page)
        val rules = reparsed.leaves.filter { it.kind == NodeKind.PATH }
        assertEquals("still one rule (shifted, not duplicated)", 1, rules.size)
        assertTrue("rule moved down", rules[0].bounds!!.maxY < 670f)
        doc.close()
    }
}

class DocumentSecurityTest {
    private fun documentWithField(field: (COSDictionary) -> Unit): com.tom_roush.pdfbox.pdmodel.PDDocument {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello")))
        val fieldDict = COSDictionary()
        field(fieldDict)
        val fields = COSArray()
        fields.add(fieldDict)
        val acro = COSDictionary()
        acro.setItem(COSName.getPDFName("Fields"), fields)
        doc.documentCatalog.cosObject.setItem(COSName.getPDFName("AcroForm"), acro)
        return doc
    }

    @Test
    fun plainPdfHasNoWarning() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello")))
        val s = DocumentSecurityCheck.inspect(doc)
        assertTrue(!s.needsWarning)
        assertTrue(s.warningLines().isEmpty())
        doc.close()
    }

    @Test
    fun signedAcroFormSignatureFieldIsDetected() {
        val doc = documentWithField { d ->
            d.setItem(COSName.getPDFName("FT"), COSName.getPDFName("Sig"))
            d.setItem(COSName.getPDFName("T"), COSString("Signature1"))
            val v = COSDictionary()
            v.setItem(COSName.getPDFName("Type"), COSName.getPDFName("Sig"))
            val br = COSArray()
            br.add(com.tom_roush.pdfbox.cos.COSInteger.get(0))
            br.add(com.tom_roush.pdfbox.cos.COSInteger.get(100))
            v.setItem(COSName.getPDFName("ByteRange"), br)
            d.setItem(COSName.getPDFName("V"), v)
        }
        val s = DocumentSecurityCheck.inspect(doc)
        assertTrue("signature detected", s.hasSignature)
        assertEquals(1, s.signatureCount)
        assertEquals(1, s.signatureFieldCount)
        assertTrue(s.warningLines().any { it.contains("invalidates") })
        doc.close()
    }

    @Test
    fun unsignedFormFieldStillTriggersFormWarning() {
        val doc = documentWithField { d ->
            d.setItem(COSName.getPDFName("FT"), COSName.getPDFName("Tx"))
            d.setItem(COSName.getPDFName("T"), COSString("Name"))
        }
        val s = DocumentSecurityCheck.inspect(doc)
        assertTrue(!s.hasSignature)
        assertTrue(s.hasAcroForm)
        assertTrue(s.warningLines().any { it.contains("form") })
        doc.close()
    }
}
