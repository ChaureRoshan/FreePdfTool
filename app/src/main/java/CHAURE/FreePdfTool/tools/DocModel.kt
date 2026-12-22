package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayOutputStream

// Shared block model for every document -> PDF / document conversion tool.
sealed class DocBlock {
    data class Heading(val level: Int, val text: String, val align: FlowAlign = FlowAlign.LEFT) : DocBlock()
    data class Paragraph(val spans: List<Span>, val align: FlowAlign = FlowAlign.LEFT) : DocBlock() {
        constructor(text: String, align: FlowAlign = FlowAlign.LEFT) : this(listOf(Span(text)), align)
    }
    data class ListBlock(val items: List<List<Span>>, val ordered: Boolean = false, val start: Int = 1, val depth: Int = 0) : DocBlock()
    data class TableBlock(
        val rows: List<List<FlowCell>>,
        val headerRow: Boolean = true,
        val fontSize: Float = 9.2f,
    ) : DocBlock()
    data class ImageBlock(
        val bytes: ByteArray,
        val caption: String? = null,
        val widthFraction: Float = 0.85f,
        val source: String? = null,
    ) : DocBlock() {
        override fun equals(other: Any?): Boolean = other is ImageBlock && bytes.contentEquals(other.bytes) && source == other.source
        override fun hashCode(): Int = bytes.contentHashCode() * 31 + (source?.hashCode() ?: 0)
    }
    data class CodeBlock(val text: String, val language: String = "") : DocBlock()
    data class Quote(val spans: List<Span>) : DocBlock() {
        constructor(text: String) : this(listOf(Span(text)))
    }
    object Rule : DocBlock()
    object PageBreak : DocBlock()
}

data class StyledDoc(
    val title: String = "",
    val author: String = "",
    val blocks: List<DocBlock>,
)

object DocRender {

    private val headingSizes = floatArrayOf(22f, 17f, 14f, 12.5f, 11.5f, 10.8f)

    fun toDocument(
        doc: PDDocument,
        blocks: List<DocBlock>,
        fonts: DocFonts,
        title: String = "",
        landscape: Boolean = false,
        pageNumbers: Boolean = true,
        marginTop: Float = 50f,
        marginBottom: Float = 50f,
        marginLeft: Float = 50f,
        marginRight: Float = 50f,
    ): RichDocWriter {
        val w = if (landscape) PDRectangle.A4.height else PDRectangle.A4.width
        val h = if (landscape) PDRectangle.A4.width else PDRectangle.A4.height
        val writer = RichDocWriter(
            doc = doc,
            fonts = fonts,
            pageWidth = w,
            pageHeight = h,
            marginTop = marginTop,
            marginBottom = marginBottom,
            marginLeft = marginLeft,
            marginRight = marginRight,
            showPageNumbers = pageNumbers,
        )
        // Cover/title metadata handled by caller.
        for (block in blocks) {
            when (block) {
                is DocBlock.Heading -> {
                    val level = block.level.coerceIn(1, 6)
                    val size = headingSizes[level - 1]
                    writer.addSpans(
                        listOf(Span(block.text, bold = true, colorArgb = 0xFF111827.toInt())),
                        ParaStyle(size = size, bold = true, align = block.align, spaceBefore = if (level <= 2) 10f else 6f, spaceAfter = if (level <= 2) 7f else 4f, lineHeightFactor = 1.28f),
                    )
                }
                is DocBlock.Paragraph -> {
                    if (block.spans.all { it.text.isBlank() }) {
                        writer.addSpacer(6f)
                    } else {
                        writer.addSpans(block.spans, ParaStyle(size = 10.8f, spaceAfter = 7f, align = block.align))
                    }
                }
                is DocBlock.ListBlock -> {
                    if (block.items.isEmpty()) continue
                    for ((i, item) in block.items.withIndex()) {
                        val marker = if (block.ordered) "${block.start + i}." else "•"
                        writer.addSpans(
                            item,
                            ParaStyle(
                                size = 10.8f,
                                bullet = marker,
                                indentLeft = 6f + block.depth * 16f,
                                spaceAfter = 2.5f,
                            ),
                        )
                        // Bullet column is 16pt wide; longer ordered markers need extra indent so text never overlaps.
                        if (block.ordered && marker.length > 2) writer.addSpacer(0.1f)
                    }
                    writer.addSpacer(3f)
                }
                is DocBlock.TableBlock -> {
                    val rows = block.rows.map { row -> row.map { FlowCell(safeCell(it.text), it.bold, it.italic, it.mono, it.align, it.colorArgb, it.fillArgb) } }
                    if (rows.isNotEmpty()) {
                        writer.addTable(rows, fontSize = block.fontSize.coerceIn(6.5f, 14f), headerRow = block.headerRow)
                    }
                }
                is DocBlock.ImageBlock -> {
                    val img = runCatching { PDImageXObject.createFromByteArray(doc, block.bytes, "img") }.getOrNull()
                    if (img != null) {
                        val maxW = writer.contentWidth * block.widthFraction.coerceIn(0.2f, 1f)
                        writer.addImage(img, maxWidth = maxW)
                        if (!block.caption.isNullOrBlank()) {
                            writer.addSpans(
                                listOf(Span(block.caption, italic = true, colorArgb = 0xFF6B7280.toInt())),
                                ParaStyle(size = 9f, align = FlowAlign.CENTER, spaceAfter = 10f),
                            )
                        }
                    }
                }
                is DocBlock.CodeBlock -> {
                    val clean = block.text.replace("\r\n", "\n").replace('\r', '\n').trimEnd()
                    if (clean.isNotEmpty()) {
                        writer.addSpans(
                            listOf(Span(clean, mono = true, colorArgb = 0xFF0F172A.toInt())),
                            ParaStyle(size = 8.6f, mono = true, backgroundArgb = 0xFFF1F5F9.toInt(), lineHeightFactor = 1.32f, spaceBefore = 4f, spaceAfter = 10f),
                        )
                    }
                }
                is DocBlock.Quote -> {
                    writer.addSpans(
                        block.spans,
                        ParaStyle(size = 10.5f, italic = true, indentLeft = 12f, leftBarArgb = 0xFF6366F1.toInt(), colorArgb = 0xFF374151.toInt(), spaceBefore = 4f, spaceAfter = 10f),
                    )
                }
                DocBlock.Rule -> writer.addHorizontalRule(spaceBefore = 4f, spaceAfter = 10f)
                DocBlock.PageBreak -> writer.pageBreak()
            }
        }
        return writer
    }

    private fun safeCell(s: String): String {
        val t = s.replace("\r\n", "\n").replace('\r', '\n').trim()
        return if (t.length > 6000) t.take(6000) + "…" else t
    }

    // Renders blocks plus an automatic title heading when the caller passes one.
    fun renderDocument(
        blocks: List<DocBlock>,
        fonts: FontSources = FontSources.STANDARD,
        title: String = "",
        author: String = "",
        subject: String = "",
        landscape: Boolean = false,
        pageNumbers: Boolean = true,
        margins: Float = 50f,
    ): ByteArray {
        val withTitle = if (title.isBlank()) blocks else {
            val firstHeading = blocks.firstOrNull()
            if (firstHeading is DocBlock.Heading && firstHeading.text.trim().equals(title.trim(), ignoreCase = true)) blocks
            else listOf(DocBlock.Heading(1, title)) + blocks
        }
        PDDocument().use { doc ->
            val docFonts = DocFonts(doc, fonts)
            val w = toDocument(doc, withTitle, docFonts, title, landscape, pageNumbers, margins, margins + 4f, margins, margins)
            if (w.pages.isEmpty()) {
                w.addParagraph(title.ifBlank { "This document is empty." }, ParaStyle(size = 11f))
            }
            w.finish()
            val di = doc.documentInformation
            if (title.isNotBlank()) runCatching { di.title = title }
            if (author.isNotBlank()) runCatching { di.author = author }
            if (subject.isNotBlank()) runCatching { di.subject = subject }
            runCatching { di.creator = "FreePdfTool" }
            runCatching { di.producer = "FreePdfTool (pdfbox-android)" }
            return PdfOps.save(doc)
        }
    }

    // Smallest PDF with a single centered line: used by tests and placeholders.
    fun onePagePdf(text: String): ByteArray {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            val fonts = DocFonts(doc)
            val font = fonts.regular
            val size = 11f
            val lines = wrapPlain(font, size, text, PDRectangle.A4.width - 100f)
            com.tom_roush.pdfbox.pdmodel.PDPageContentStream(doc, page).use { cs ->
                var y = PDRectangle.A4.height - 60f
                for (line in lines.take(60)) {
                    cs.beginText()
                    cs.setFont(font, size)
                    cs.setNonStrokingColor(0.1f, 0.1f, 0.1f)
                    cs.setTextMatrix(com.tom_roush.pdfbox.util.Matrix.getTranslateInstance(50f, y))
                    cs.showText(PdfTextUtil.safe(font, line))
                    cs.endText()
                    y -= size * 1.4f
                }
            }
            return PdfOps.save(doc)
        }
    }

    fun wrapPlain(font: com.tom_roush.pdfbox.pdmodel.font.PDFont, size: Float, text: String, maxWidth: Float): List<String> {
        val out = ArrayList<String>()
        for (para in text.replace("\r\n", "\n").split('\n')) {
            val words = para.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                out.add("")
                continue
            }
            var line = StringBuilder()
            var lineW = 0f
            for (word in words) {
                val ww = PdfTextUtil.width(font, size, word)
                val spaceW = PdfTextUtil.width(font, size, " ")
                if (line.isNotEmpty() && lineW + spaceW + ww > maxWidth) {
                    out.add(line.toString())
                    line = StringBuilder(word)
                    lineW = ww
                } else {
                    if (line.isNotEmpty()) {
                        line.append(' ')
                        lineW += spaceW
                    }
                    line.append(word)
                    lineW += ww
                }
            }
            if (line.isNotEmpty()) out.add(line.toString())
        }
        return out
    }
}
