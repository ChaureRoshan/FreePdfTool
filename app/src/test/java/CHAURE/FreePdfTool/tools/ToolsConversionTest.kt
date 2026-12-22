package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

// JVM tests for the pure document engines behind the "Convert" tools.
class ToolsConversionTest {

    private fun render(blocks: List<DocBlock>, title: String = "Test", landscape: Boolean = false): ByteArray =
        DocRender.renderDocument(blocks, FontSources.STANDARD, title = title, landscape = landscape, pageNumbers = true)

    private fun text(pdf: ByteArray): String = PdfOps.extractText(pdf)

    private fun pages(pdf: ByteArray): Int = PDDocument.load(pdf).use { it.numberOfPages }

    @Test
    fun markdownRendersHeadingsListsTablesQuotesAndCode() {
        val md = """
            # Quarterly Report

            This is **bold** and *italic* with a [link](https://example.com).

            ## Highlights
            - Revenue grew 18%
            - Costs reduced

            1. First step
            2. Second step

            | Item | Qty | Price |
            |------|-----|-------|
            | Pen  | 10  | 50    |
            | Book | 2   | 300   |

            > A quoted line

            ```kotlin
            val x = 42
            ```
        """.trimIndent()
        val blocks = MarkdownParser.parse(md)
        assertTrue(blocks.any { it is DocBlock.Heading && it.text.contains("Quarterly Report") })
        assertTrue(blocks.any { it is DocBlock.Heading && it.level == 2 })
        assertTrue(blocks.any { it is DocBlock.ListBlock && !it.ordered })
        assertTrue(blocks.any { it is DocBlock.ListBlock && it.ordered })
        assertTrue(blocks.any { it is DocBlock.TableBlock })
        assertTrue(blocks.any { it is DocBlock.Quote })
        assertTrue(blocks.any { it is DocBlock.CodeBlock })
        val pdf = render(blocks, title = "")
        assertTrue(pdf.isNotEmpty())
        PDDocument.load(pdf).use { doc -> assertTrue(doc.numberOfPages >= 1) }
        val t = text(pdf)
        listOf("Quarterly Report", "Revenue grew 18%", "Pen", "Book", "quoted line", "val x = 42", "First step").forEach {
            assertTrue("missing '$it' in: ${t.take(600)}", t.contains(it))
        }
    }

    @Test
    fun markdownHandlesUnicodeAndEmptyInput() {
        assertTrue(MarkdownParser.parse("").isEmpty())
        assertTrue(MarkdownParser.parse("   \n\n  ").isEmpty())
        val pdf = render(MarkdownParser.parse("## Café ★\n\nПривет мир — ₹1,234.50"), title = "")
        assertTrue(pages(pdf) >= 1)
        // Should not throw for characters outside WinAnsi/embedded font.
        assertTrue(text(pdf).contains("1,234.50"))
    }

    @Test
    fun htmlParserSkipsScriptsStylesAndKeepsStructure() {
        val html = """
            <html><head><title>Web Doc</title><style>body{color:red}</style>
            <script>alert('xss')</script></head><body>
            <h1>Heading One</h1>
            <p>Hello <b>world</b> and &amp; friends.</p>
            <ul><li>Alpha</li><li>Beta</li></ul>
            <table><tr><th>Name</th><th>Score</th></tr><tr><td>Asha</td><td>91</td></tr></table>
            <img src="data:image/png;base64,AAAA" alt="Pixel">
            <script>evil()</script>
            </body></html>
        """.trimIndent()
        val blocks = HtmlBlocks.parse(html) { null }
        val plain = HtmlBlocks.blocksToPlainText(blocks)
        assertTrue(plain.contains("Heading One"))
        assertTrue(plain.contains("Hello world and & friends."))
        assertTrue(plain.contains("Asha"))
        assertTrue(plain.contains("Score"))
        assertFalse(plain.contains("alert"))
        assertFalse(plain.contains("evil"))
        assertFalse(plain.contains("color:red"))
        assertTrue(blocks.any { it is DocBlock.TableBlock })
        assertTrue(blocks.any { it is DocBlock.ListBlock })
        assertTrue(HtmlBlocks.toPlainText("<title>My Page</title><p>Body text</p>").contains("My Page"))

        val pdf = HtmlToPdf.convert(html, FontSources.STANDARD, "Web Doc") { null }
        assertTrue(pages(pdf) >= 1)
        val t = text(pdf)
        assertTrue(t.contains("Heading One"))
        assertTrue(t.contains("Asha"))
        assertFalse(t.contains("xss"))
    }

    @Test
    fun htmlResolvesRelativeAndDataImagesOnlyWhenValid() {
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val dataUri = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(pngHeader)
        val decoded = HtmlToPdf.resolveImageBytes(dataUri, null)
        assertNotNull(decoded)
        assertTrue(decoded!!.contentEquals(pngHeader))
        // A data URI that is not an image must be rejected for network sources; data: is accepted by decodeDataUri only.
        assertEquals(null, HtmlToPdf.resolveImageBytes("ftp://example.com/x.png", null))
        assertEquals(null, HtmlToPdf.resolveImageBytes("", null))
    }

    @Test
    fun docxRoundTripPreservesStructureAndRendersToPdf() {
        val blocks = listOf(
            DocBlock.Heading(1, "Offer Letter"),
            DocBlock.Paragraph(listOf(Span("Dear "), Span("Rahul", bold = true), Span(", welcome aboard."))),
            DocBlock.Paragraph("Plain paragraph with Unicode: café."),
            DocBlock.ListBlock(listOf(listOf(Span("Salary")), listOf(Span("Joining bonus"))), ordered = true),
            DocBlock.ListBlock(listOf(listOf(Span("Health insurance"))), ordered = false),
            DocBlock.TableBlock(
                listOf(listOf(FlowCell("Role"), FlowCell("Engineer")), listOf(FlowCell("Start"), FlowCell("1 Jan"))),
                headerRow = true,
            ),
            DocBlock.Quote("Great things ahead"),
        )
        val docx = DocxWriter.write("Offer Letter", "Acme HR", blocks)
        assertTrue(docx.size > 2000)
        assertEquals("PK", String(docx, 0, 2, Charsets.ISO_8859_1))
        val zip = ZipUtil.readMap(docx)
        assertTrue(zip.containsKey("word/document.xml"))
        assertTrue(zip.containsKey("[Content_Types].xml"))

        val parsed = DocxParser.parse(docx, includeImages = false)
        assertTrue(parsed.any { it is DocBlock.Heading && it.text.contains("Offer Letter") })
        assertTrue(parsed.any { it is DocBlock.TableBlock })
        assertTrue(parsed.any { it is DocBlock.ListBlock })
        val plain = DocxParser.plainText(docx)
        listOf("Offer Letter", "Rahul", "welcome aboard", "café", "Salary", "Joining bonus", "Engineer", "1 Jan", "Great things ahead").forEach {
            assertTrue("docx missing '$it'; got: ${plain.take(600)}", plain.contains(it))
        }

        val pdf = render(parsed, "Offer Letter")
        val t = text(pdf)
        listOf("Offer Letter", "Rahul", "Engineer", "Joining bonus").forEach { assertTrue("pdf missing '$it' in: ${t.take(600)}", t.contains(it)) }
        // Title should not be duplicated when the first heading already matches.
        assertEquals(1, Regex("Offer Letter").findAll(t).count())
    }

    @Test
    fun docxRejectsNonZipGracefully() {
        val err = runCatching { DocxParser.parse("not a zip".toByteArray()) }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err is Exception)
    }

    @Test
    fun xlsxRoundTripAndRender() {
        val sheets = listOf(
            SheetData("Sales", listOf(listOf("Month", "Units", "Revenue"), listOf("Jan", "12", "1500"), listOf("Feb", "18", "2400"))),
            SheetData("Notes", listOf(listOf("Prepared by"), listOf("Riya & Co."))),
        )
        val xlsx = XlsxWriter.write(sheets)
        assertEquals("PK", String(xlsx, 0, 2, Charsets.ISO_8859_1))
        val parsed = XlsxParser.parse(xlsx)
        assertEquals(2, parsed.size)
        assertEquals("Sales", parsed[0].name)
        assertEquals(sheets[0].rows, parsed[0].rows)
        assertEquals(sheets[1].rows, parsed[1].rows)

        val blocks = ArrayList<DocBlock>()
        for ((i, sh) in parsed.withIndex()) {
            if (i > 0) blocks.add(DocBlock.PageBreak)
            blocks.add(DocBlock.Heading(2, sh.name))
            blocks.add(DocBlock.TableBlock(sh.rows.map { r -> r.map { FlowCell(it) } }, headerRow = false))
        }
        val pdf = render(blocks, "Workbook", landscape = true)
        val doc = PDDocument.load(pdf).use { d ->
            val size = d.getPage(0).mediaBox
            assertTrue("landscape width > height", size.width > size.height)
            d.numberOfPages
        }
        assertTrue(doc >= 1)
        val t = text(pdf)
        listOf("Sales", "Month", "Revenue", "2400", "Riya & Co.").forEach { assertTrue("xlsx pdf missing '$it'", t.contains(it)) }
    }

    @Test
    fun xlsxHandlesSpecialCharactersAndSparseSheets() {
        val xlsx = XlsxWriter.write(listOf(SheetData("S1", listOf(listOf("<tag>", "a & b", "\"quoted\"", "line1\nline2", "12345678901234567890")))))
        val parsed = XlsxParser.parse(xlsx)
        assertEquals(1, parsed.size)
        assertEquals(listOf("<tag>", "a & b", "\"quoted\"", "line1\nline2", "12345678901234567890"), parsed[0].rows[0])
    }

    @Test
    fun pptxParserReadsRealSlidesAndImageSlideWriter() {
        // Build a text slide via the parser's own expectations: create a pptx with PptxWriter image slides.
        val fakeJpeg = ByteArray(64) { (it + 1).toByte() }
        val slides = listOf(SlideImage(fakeJpeg, 1280, 720), SlideImage(fakeJpeg + 1, 800, 600))
        val pptx = PptxWriter.writeSlides(slides, "Deck")
        assertEquals("PK", String(pptx, 0, 2, Charsets.ISO_8859_1))
        val zip = ZipUtil.readMap(pptx)
        assertTrue(zip.keys.any { it == "ppt/slides/slide1.xml" })
        assertTrue(zip.keys.any { it == "ppt/slides/slide2.xml" })
        assertTrue(zip.keys.any { it.startsWith("ppt/media/") })
        val blocks = PptxParser.parse(pptx)
        assertEquals(2, blocks.count { it is DocBlock.ImageBlock })
        assertTrue(blocks.any { it == DocBlock.PageBreak })
    }

    @Test
    fun epubRoundTrip() {
        val chapters = listOf(
            listOf(
                DocBlock.Heading(1, "Chapter One"),
                DocBlock.Paragraph("It was a bright cold day in April, and the clocks were striking thirteen."),
                DocBlock.Paragraph(listOf(Span("Bold "), Span("word", bold = true), Span(" and "), Span("italic", italic = true))),
                DocBlock.Quote("Quoted wisdom"),
                DocBlock.ListBlock(listOf(listOf(Span("First point")), listOf(Span("Second point"))), ordered = true),
                DocBlock.TableBlock(listOf(listOf(FlowCell("Key"), FlowCell("Value")), listOf(FlowCell("A"), FlowCell("1"))), headerRow = true),
            ),
            listOf(
                DocBlock.Heading(1, "Chapter Two"),
                DocBlock.Paragraph("The second chapter begins here with more text."),
            ),
        )
        val epub = EpubWriter.write("Test Book", "Asha Writer", chapters)
        assertEquals("PK", String(epub, 0, 2, Charsets.ISO_8859_1))
        val zip = ZipUtil.readMap(epub)
        assertEquals("application/epub+zip", zip["mimetype"]?.toString(Charsets.US_ASCII))
        assertTrue(zip.containsKey("OEBPS/content.opf"))
        // Mimetype must be first and stored (EPUB requirement).
        val firstLocal = String(epub, 30, 8, Charsets.ISO_8859_1)
        assertEquals("mimetype", firstLocal)

        val book = EpubParser.parse(epub)
        assertEquals("Test Book", book.title)
        assertEquals("Asha Writer", book.author)
        assertTrue(book.blocks.any { it == DocBlock.PageBreak })
        val plain = HtmlBlocks.blocksToPlainText(book.blocks)
        listOf("Chapter One", "bright cold day", "Bold word and italic", "Quoted wisdom", "First point", "Chapter Two").forEach {
            assertTrue("epub missing '$it' in: ${plain.take(600)}", plain.contains(it))
        }
        val pdf = render(book.blocks, book.title)
        assertTrue(pages(pdf) >= 2)
        val t = text(pdf)
        assertTrue(t.contains("Chapter Two"))
        assertTrue(t.contains("Quoted wisdom"))
    }

    @Test
    fun csvParserAndHtmlFromBlocks() {
        val rows = CsvParser.parse("Name;Qty;Price\nPen;10;\"5,00\"\nBook;2;300\n")
        assertEquals(';', CsvParser.detectDelimiter("a;b;c\n1;2;3"))
        assertEquals(3, rows.size)
        assertEquals(listOf("Name", "Qty", "Price"), rows[0])
        assertEquals(listOf("Pen", "10", "5,00"), rows[1])
        // Quoted field with embedded separator.
        val comma = CsvParser.parse("a,b\n\"x,y\",2")
        assertEquals(listOf("x,y", "2"), comma[1])

        val blocks = listOf(
            DocBlock.Heading(1, "A & B <Title>"),
            DocBlock.Paragraph("Text with <tags> & ampersand"),
            DocBlock.TableBlock(listOf(listOf(FlowCell("H1"), FlowCell("H2")), listOf(FlowCell("v1"), FlowCell("v2")))),
        )
        val html = PdfStructure.toHtml(blocks, "A & B <Title>")
        assertTrue(html.contains("<!DOCTYPE html>") || html.contains("<html"))
        assertTrue(html.contains("&lt;Title&gt;"))
        assertTrue(html.contains("&amp;"))
        assertTrue(html.contains("<table"))
        assertTrue(html.contains("v2"))
    }

    @Test
    fun docRenderPaginatesLongDocuments() {
        val longText = (1..160).joinToString("\n\n") { i -> "Paragraph $i. " + "This sentence is repeated to fill lines and force multiple pages in the generated PDF document. ".repeat(3) }
        val pdf = render(MarkdownParser.parse(longText), "Long Doc")
        assertTrue("expected several pages", pages(pdf) >= 4)
        val t = text(pdf)
        assertTrue(t.contains("Paragraph 1."))
        assertTrue(t.contains("Paragraph 160."))
    }
}
