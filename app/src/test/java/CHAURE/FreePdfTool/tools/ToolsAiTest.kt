package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import CHAURE.FreePdfTool.engine.PdfTestKit

// JVM tests for the offline AI-ish engines: extractive Summarizer, retrieval
// "Chat with PDF" and the text comparison engine.
class ToolsAiTest {

    private val page1 = """
        Employee Handbook 2026

        The probation period for new employees is six months from the joining date. During probation, either party may end the employment with fifteen days written notice.

        Every full-time employee is entitled to 24 days of paid annual leave and 12 days of sick leave per calendar year. Leave requests must be submitted through the HR portal at least three days in advance.
    """.trimIndent()

    private val page2 = """
        Remote Work Policy

        Employees may work from home up to two days per week with approval from their reporting manager. The company provides a one-time home office allowance of Rs 15000 for a chair and desk.

        Reimbursement claims must be submitted within 30 days of the expense with original bills attached. The finance team processes approved claims on the last Friday of every month.
    """.trimIndent()

    private val page3 = """
        Travel Guidelines

        Economy class air travel is allowed for journeys longer than 500 km. Hotel expenses are reimbursed up to Rs 4500 per night in metro cities and Rs 3000 per night in other cities.

        All travel must be approved in advance. Employees should submit their travel request at least seven days before departure.
    """.trimIndent()

    private fun pages(): List<String> = listOf(page1, page2, page3)

    // Wraps text into short Helvetica lines and places them on a real PDF page,
    // mirroring how text comes out of an ordinary document PDF.
    private fun wrapText(line: String, maxChars: Int = 84): List<String> {
        val out = ArrayList<String>()
        val words = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val cur = StringBuilder()
        for (w in words) {
            if (cur.isNotEmpty() && cur.length + 1 + w.length > maxChars) { out.add(cur.toString()); cur.setLength(0) }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(w)
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    private fun pdfOf(vararg textPages: String): ByteArray {
        val contents = textPages.map { page ->
            val lines = page.lines().flatMap { if (it.isBlank()) emptyList() else wrapText(it) }
            lines.mapIndexed { i, l -> PdfTestKit.line(72f, 740f - i * 14f, l) }.joinToString("")
        }
        return PdfTestKit.pdf(contents)
    }

    @Test
    fun summarizerMakesQuickBulletAndDetailedSummaries() {
        val quick = Summarizer.summarize(pages(), SummaryStyle.QUICK, "Benefits Guide")
        assertEquals(SummaryStyle.QUICK, quick.style)
        assertEquals(3, quick.sourcePages)
        assertTrue("words: ${quick.wordCount}", quick.wordCount > 50)
        assertTrue("lines: ${quick.lines}", quick.lines.isNotEmpty())
        assertTrue(quick.lines.size <= 3)
        assertTrue(quick.keywords.isNotEmpty())
        assertTrue(quick.readingMinutes >= 1)

        val bullets = Summarizer.summarize(pages(), SummaryStyle.BULLETS, "Benefits Guide")
        assertTrue(bullets.lines.isNotEmpty())

        val detailed = Summarizer.summarize(pages(), SummaryStyle.DETAILED)
        assertTrue(detailed.lines.isNotEmpty())
        // Every summary sentence is taken verbatim from the source pages (extractive, not generative).
        val combined = pages().joinToString(" ")
        for (s in quick.lines + bullets.lines + detailed.lines) {
            assertTrue("not found in source: $s", combined.contains(s))
        }

        val text = Summarizer.toText(bullets)
        assertTrue(text.contains("Key points"))
        assertTrue(text.contains("Benefits Guide"))
        assertTrue(text.contains("• "))
        assertTrue(text.contains("extractive"))

        val blocks = Summarizer.toBlocks(quick)
        assertTrue(blocks.any { it is DocBlock.Heading })
        assertTrue(blocks.any { it is DocBlock.Paragraph })
        val blocksB = Summarizer.toBlocks(detailed)
        assertTrue(blocksB.any { it is DocBlock.Heading })
        // Detailed style is prose paragraphs (no bullet list), unlike Key points.
        assertTrue(blocksB.count { it is DocBlock.Paragraph } > blocks.count { it is DocBlock.Paragraph })
        assertTrue(blocksB.none { it is DocBlock.ListBlock })
        // The summary renders to a real multi-block PDF.
        val pdf = DocRender.renderDocument(blocks, FontSources.STANDARD, "Summary")
        val extracted = PdfOps.extractText(pdf)
        assertTrue(extracted.contains("Benefits Guide"))
        assertTrue(extracted.contains("Quick summary"))
    }

    @Test
    fun summarizerHandlesEmptyAndTinyDocuments() {
        val empty = Summarizer.summarize(emptyList(), SummaryStyle.QUICK)
        assertEquals(0, empty.sourcePages)
        assertTrue(empty.lines.isEmpty() || empty.lines.all { it.isNotBlank() })
        assertEquals(0, empty.wordCount)
        val tiny = Summarizer.summarize(listOf("Hi there."), SummaryStyle.BULLETS)
        assertEquals(1, tiny.sourcePages)
        assertNotNull(Summarizer.toText(tiny))
        assertNotNull(Summarizer.toBlocks(tiny))
    }

    @Test
    fun summarizerWorksOnTextExtractedFromPdfPages() {
        val pdf = pdfOf(page1, page2)
        val extracted = PdfOps.extractPagesText(pdf)
        assertEquals(2, extracted.size)
        val res = Summarizer.summarize(extracted, SummaryStyle.BULLETS, "Handbook")
        assertEquals(2, res.sourcePages)
        assertTrue("summary lines: ${res.lines}", res.lines.isNotEmpty())
        val joined = extracted.joinToString(" ").replace(Regex("\\s+"), " ")
        for (line in res.lines) {
            assertTrue("summary line is not from the PDF: $line", joined.contains(line.replace(Regex("\\s+"), " ")))
        }
        assertTrue(res.wordCount > 35)
    }

    @Test
    fun chatIndexAnswersFromTheDocumentWithCitations() {
        val idx = ChatIndex(pages())
        assertEquals(3, idx.pageCount)
        assertTrue("indexed sentences: ${idx.sentenceCount}", idx.sentenceCount >= 8)

        val leave = idx.ask("How many days of annual leave do employees get?")
        assertTrue(leave.matched)
        assertTrue("answer was: ${leave.text}", leave.text.contains("24 days"))
        assertTrue(leave.citations.isNotEmpty())
        assertEquals(1, leave.citations.first().page)
        assertEquals("extractive", leave.mode)

        val home = idx.ask("How many days can employees work from home?")
        assertTrue(home.matched)
        assertTrue("answer: "+home.text, home.text.contains("two days") || home.text.contains("home"))
        assertTrue(home.citations.any { it.page == 2 })

        val hotel = idx.ask("What is the hotel expense limit in metro cities?")
        assertTrue(hotel.matched)
        assertTrue("answer: "+hotel.text, hotel.text.contains("4500"))
        assertTrue(hotel.citations.any { it.page == 3 })

        val travel = idx.ask("How long before departure should a travel request be submitted?")
        assertTrue(travel.matched)
        assertTrue("answer: "+travel.text, travel.text.contains("seven days") || travel.text.contains("advance"))
    }

    @Test
    fun chatIndexSummarizeAndUnknownQuestions() {
        val idx = ChatIndex(pages())
        val summary = idx.ask("Summarize this PDF")
        assertTrue(summary.matched)
        assertEquals("summary", summary.mode)
        assertTrue(summary.citations.isNotEmpty())

        val empty = idx.ask("   ")
        assertFalse(empty.matched)
        assertEquals("empty", empty.mode)

        val unknown = idx.ask("quantum photosynthesis banana submarine")
        assertFalse("should not match unrelated words: ${unknown.text}", unknown.matched)
        assertTrue(unknown.citations.isEmpty())

        val noText = ChatIndex(listOf("", "   "))
        assertEquals(0, noText.sentenceCount)
        val ans = noText.ask("What is the leave policy?")
        assertFalse(ans.matched)
        assertEquals("no-text", ans.mode)
        assertTrue(ans.text.contains("OCR"))
    }

    @Test
    fun compareIdenticalDocuments() {
        val a = pages()
        val res = CompareEngine.compare(a, a)
        assertTrue(res.identical)
        assertEquals(0, res.added + res.removed + res.changed)
        assertTrue(res.unchanged > 0)
        assertEquals(3, res.leftPages)
        assertEquals(3, res.rightPages)
        assertEquals("No differences found", res.headline)
        assertTrue(CompareEngine.toText(res).contains("No differences found"))
        val blocks = CompareEngine.toBlocks(res)
        assertTrue(blocks.any { it is DocBlock.Heading && it.text == "PDF Comparison" })
    }

    @Test
    fun compareDetectsAddedRemovedAndChangedLines() {
        val left = listOf("Alpha line one\nBeta line two\nGamma line three\nDelta line four")
        val right = listOf("Alpha line one\nBeta line TWO changed\nGamma line three\nEpsilon added line\nDelta line four")
        val res = CompareEngine.compare(left, right)
        assertFalse(res.identical)
        assertTrue("added=${res.added} removed=${res.removed} changed=${res.changed}", res.changed >= 1)
        assertTrue("added=${res.added} removed=${res.removed} changed=${res.changed}", res.added >= 1)
        assertTrue(res.changeRatio > 0f)
        assertTrue(res.headline.contains("difference"))
        val changed = res.lines.firstOrNull { it.kind == DiffKind.CHANGED }
        assertNotNull(changed)
        // text = document A (old), other = document B (new).
        assertTrue(changed!!.text.contains("Beta line two"))
        assertTrue(changed.other.orEmpty().contains("Beta line TWO changed"))
        assertTrue(res.lines.any { it.kind == DiffKind.ADDED && it.text.contains("Epsilon") })

        val text = CompareEngine.toText(res)
        assertTrue(text.contains("~ Beta line two"))
        assertTrue(text.contains("→ Beta line TWO changed"))
        assertTrue(text.contains("+ Epsilon added line"))
        val blocks = CompareEngine.toBlocks(res, "old.pdf", "new.pdf")
        assertTrue(blocks.any { it is DocBlock.TableBlock })
        val pdf = DocRender.renderDocument(blocks, FontSources.STANDARD, "Compare")
        val extracted = PdfOps.extractText(pdf)
        assertTrue(extracted.contains("PDF Comparison"))
        assertTrue(extracted.contains("Epsilon added line"))
    }

    @Test
    fun compareAcrossRealPdfsAndPageCountDifference() {
        val a = PdfTestKit.pdf(listOf(PdfTestKit.line(72f, 700f, "Invoice number 1001"), PdfTestKit.line(72f, 700f, "Total amount 5000")))
        val b = PdfTestKit.pdf(listOf(PdfTestKit.line(72f, 700f, "Invoice number 1001"), PdfTestKit.line(72f, 700f, "Total amount 6500"), PdfTestKit.line(72f, 700f, "Late fee 100")))
        val res = CompareEngine.compare(PdfOps.extractPagesText(a), PdfOps.extractPagesText(b))
        assertFalse(res.identical)
        assertEquals(2, res.leftPages)
        assertEquals(3, res.rightPages)
        assertTrue(res.lines.any { it.kind == DiffKind.CHANGED || it.kind == DiffKind.REMOVED || it.kind == DiffKind.ADDED })
        // Similarity helper is symmetric and bounded.
        assertEquals(CompareEngine.similarity("hello world", "hello world"), 1.0, 0.0001)
        assertEquals(0.0, CompareEngine.similarity("", "hello"), 0.0001)
        assertTrue(CompareEngine.similarity("hello world", "hello there") in 0.0..1.0)
    }

    @Test
    fun pdfStructureExtractsBlocksTablesAndBuildsHtmlAndEpub() {
        val doc = PDDocument.load(pdfOf(page1))
        val blocks = PdfStructure.toBlocks(doc)
        doc.close()
        assertTrue(blocks.any { it is DocBlock.Heading || it is DocBlock.Paragraph })
        val plainSource = HtmlBlocks.blocksToPlainText(blocks).replace(Regex("\\s+"), " ")
        assertTrue("structure plain: ${plainSource.take(400)}", plainSource.contains("24 days") || plainSource.contains("probation period"))
        val html = PdfStructure.toHtml(blocks, "Handbook")
        assertTrue(html.contains("<html"))
        assertTrue(html.contains("Handbook"))
        val epub = PdfStructure.toEpub("Handbook", "HR Team", blocks)
        assertEquals("PK", String(epub, 0, 2, Charsets.ISO_8859_1))
        val parsed = EpubParser.parse(epub)
        assertEquals("Handbook", parsed.title)
        assertEquals("HR Team", parsed.author)
        assertTrue(HtmlBlocks.blocksToPlainText(parsed.blocks).replace(Regex("\\s+"), " ").contains("probation period"))
    }
}
