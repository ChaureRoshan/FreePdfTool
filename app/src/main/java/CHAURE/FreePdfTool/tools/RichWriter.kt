package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.util.Matrix

enum class FlowAlign { LEFT, CENTER, RIGHT }

// One styled inline run inside a paragraph.
data class Span(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val mono: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val colorArgb: Int? = null,
    val sizeScale: Float = 1f,
    val linkUrl: String? = null,
)

data class ParaStyle(
    val size: Float = 11f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val mono: Boolean = false,
    val colorArgb: Int = 0xFF1F2937.toInt(),
    val align: FlowAlign = FlowAlign.LEFT,
    val indentLeft: Float = 0f,
    val spaceBefore: Float = 0f,
    val spaceAfter: Float = 6f,
    val bullet: String? = null,
    val bulletColorArgb: Int? = null,
    val lineHeightFactor: Float = 1.38f,
    val backgroundArgb: Int? = null,
    val leftBarArgb: Int? = null,
)

data class FlowCell(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val mono: Boolean = false,
    val align: FlowAlign = FlowAlign.LEFT,
    val colorArgb: Int? = null,
    val fillArgb: Int? = null,
)

// Flowing document writer used by every "document -> PDF" tool (Create PDF,
// Markdown, Word, CSV, Excel, PowerPoint, EPUB, chat export...). It handles
// page breaks, wrapped rich paragraphs, lists, tables, images and page numbers.
class RichDocWriter(
    val doc: PDDocument,
    val fonts: DocFonts,
    val pageWidth: Float = PDRectangle.A4.width,
    val pageHeight: Float = PDRectangle.A4.height,
    val marginLeft: Float = 50f,
    val marginRight: Float = 50f,
    val marginTop: Float = 50f,
    val marginBottom: Float = 54f,
    val showPageNumbers: Boolean = true,
    val pageNumberPrefix: String = "Page",
) {
    val pages = ArrayList<PDPage>()
    val contentWidth: Float get() = pageWidth - marginLeft - marginRight

    private var stream: PDPageContentStream? = null
    private var y: Float = pageHeight - marginTop
    private var freshPage: Boolean = true
    private var finished: Boolean = false

    val currentPage: PDPage? get() = pages.lastOrNull()
    val currentStream: PDPageContentStream? get() = stream
    val cursorY: Float get() = y

    private val bottomLimit: Float
        get() = marginBottom + if (showPageNumbers) 14f else 0f

    private fun openPage() {
        val page = PDPage(PDRectangle(0f, 0f, pageWidth, pageHeight))
        doc.addPage(page)
        pages.add(page)
        stream = PDPageContentStream(doc, page)
        y = pageHeight - marginTop
        freshPage = true
    }

    private fun ensureOpen() {
        if (stream == null) openPage()
    }

    private fun nextPage() {
        stream?.close()
        openPage()
    }

    fun ensureSpace(height: Float) {
        ensureOpen()
        if (y - height < bottomLimit && !freshPage) nextPage()
        freshPage = false
    }

    fun pageBreak() {
        ensureOpen()
        if (freshPage && pages.size >= 1 && y >= pageHeight - marginTop - 0.01f) {
            // A break on an untouched page just adds a blank page.
        }
        nextPage()
    }

    fun addSpacer(height: Float) {
        ensureOpen()
        if (y - height < bottomLimit && !freshPage) nextPage() else y -= height
        freshPage = false
    }

    /* ======================= paragraph layout ======================= */

    private data class Proto(
        val text: String,
        val font: PDFont,
        val size: Float,
        val colorArgb: Int,
        val underline: Boolean,
        val strike: Boolean,
        val width: Float,
        val spaceWidth: Float,
        val link: String?,
        val leading: Boolean,
        val bullet: Boolean = false,
        val newline: Boolean = false,
    )

    private data class Placed(val proto: Proto, val x: Float)

    private data class Line(val words: List<Placed>, val width: Float, val maxSize: Float) {
        val height: Float get() = maxSize
    }

    private fun protosFor(spans: List<Span>, style: ParaStyle): List<Proto> {
        val out = ArrayList<Proto>()
        // Word spacing state must flow across spans, otherwise spaces that sit
        // at the boundary of bold/italic/link runs are lost ("This isbold").
        var hadSpace = false
        var hadWord = false
        for (span in spans) {
            val font = fonts.font(
                bold = span.bold || style.bold,
                italic = span.italic || style.italic,
                mono = span.mono || style.mono,
            )
            val size = style.size * span.sizeScale
            val color = span.colorArgb ?: style.colorArgb
            val spaceW = PdfTextUtil.width(font, size, " ")
            val text = span.text.replace("\r\n", "\n").replace('\r', '\n')
            val word = StringBuilder()
            fun flushWord() {
                if (word.isNotEmpty()) {
                    val s = word.toString()
                    out.add(
                        Proto(
                            text = s, font = font, size = size, colorArgb = color,
                            underline = span.underline, strike = span.strike,
                            width = PdfTextUtil.width(font, size, s), spaceWidth = spaceW,
                            link = span.linkUrl, leading = hadSpace && hadWord,
                        )
                    )
                    word.setLength(0)
                    hadSpace = false
                    hadWord = true
                }
            }
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when {
                    ch == '\n' -> {
                        flushWord()
                        out.add(newlineProto(font, size, spaceW))
                        hadSpace = false
                        hadWord = false
                    }
                    ch == ' ' || ch == '\t' -> {
                        flushWord()
                        hadSpace = true
                    }
                    else -> word.append(ch)
                }
                i++
            }
            flushWord()
        }
        return out
    }

    private fun newlineProto(font: PDFont, size: Float, spaceW: Float) = Proto(
        text = "", font = font, size = size, colorArgb = 0, underline = false, strike = false,
        width = 0f, spaceWidth = spaceW, link = null, leading = false, newline = true,
    )

    private fun wrap(protos: List<Proto>, avail: Float): List<Line> {
        val lines = ArrayList<Line>()
        var cur = ArrayList<Placed>()
        var curW = 0f
        var curMax = 1f

        fun flush() {
            lines.add(Line(cur, curW, if (cur.isEmpty()) 1f else curMax))
            cur = ArrayList()
            curW = 0f
            curMax = 1f
        }

        for (p in protos) {
            if (p.newline) {
                flush()
                continue
            }
            val leading = p.leading
            val addGap = if (cur.isNotEmpty() && leading) p.spaceWidth else 0f
            if (cur.isNotEmpty() && curW + addGap + p.width > avail + 0.01f) flush()
            val gap = if (cur.isNotEmpty() && leading) p.spaceWidth else 0f
            if (cur.isEmpty() && p.width > avail && p.width > 0f) {
                // Long unbreakable token: hard-split it across lines.
                var chunk = StringBuilder()
                for (ch in p.text) {
                    val trial = chunk.toString() + ch
                    if (chunk.isNotEmpty() && PdfTextUtil.width(p.font, p.size, trial) > avail) {
                        val s = chunk.toString()
                        val w = PdfTextUtil.width(p.font, p.size, s)
                        cur.add(Placed(p.copy(text = s, width = w, spaceWidth = p.spaceWidth), 0f))
                        curW = w
                        curMax = maxOf(curMax, p.size)
                        flush()
                        chunk = StringBuilder().append(ch)
                    } else {
                        chunk.append(ch)
                    }
                }
                if (chunk.isNotEmpty()) {
                    val s = chunk.toString()
                    val w = PdfTextUtil.width(p.font, p.size, s)
                    cur.add(Placed(p.copy(text = s, width = w), 0f))
                    curW = w
                    curMax = maxOf(curMax, p.size)
                }
                continue
            }
            val x = curW + gap
            cur.add(Placed(p, x))
            curW = x + p.width
            curMax = maxOf(curMax, p.size)
        }
        if (cur.isNotEmpty() || lines.isEmpty()) flush()
        return lines
    }

    private fun drawLine(line: Line, x0: Float, baseline: Float, styleColorOverride: Int? = null) {
        val out = stream ?: return
        val page = currentPage ?: return
        if (line.words.isEmpty()) return
        out.beginText()
        for (w in line.words) {
            val p = w.proto
            val s = PdfTextUtil.safe(p.font, p.text)
            if (s.isEmpty()) continue
            val (r, g, b) = PdfTextUtil.argb(styleColorOverride ?: p.colorArgb)
            out.setFont(p.font, p.size)
            out.setNonStrokingColor(r, g, b)
            out.setTextMatrix(Matrix.getTranslateInstance(x0 + w.x, baseline))
            out.showText(s)
            if (p.link != null) runCatching {
                val link = PDAnnotationLink()
                val width = PdfTextUtil.width(p.font, p.size, p.text)
                link.rectangle = PDRectangle(x0 + w.x, baseline - p.size * 0.25f, width, p.size * 1.1f)
                link.action = PDActionURI().apply { uri = p.link }
                val list = page.annotations.toMutableList()
                list.add(link)
                page.annotations = list
            }
        }
        out.endText()
        // Underlines / strike-throughs drawn separately so multi-decorated runs stay crisp.
        for (w in line.words) {
            val p = w.proto
            if (!p.underline && !p.strike) continue
            val (r, g, b) = PdfTextUtil.argb(p.colorArgb)
            val width = PdfTextUtil.width(p.font, p.size, p.text)
            if (width <= 0f) continue
            out.setNonStrokingColor(r, g, b)
            if (p.underline) {
                out.addRect(x0 + w.x, baseline - p.size * 0.14f, width, p.size * 0.055f)
                out.fill()
            }
            if (p.strike) {
                out.addRect(x0 + w.x, baseline + p.size * 0.28f, width, p.size * 0.05f)
                out.fill()
            }
        }
    }

    fun addParagraph(text: String, style: ParaStyle = ParaStyle()) {
        addSpans(listOf(Span(text)), style)
    }

    fun addSpans(spans: List<Span>, style: ParaStyle = ParaStyle()) {
        ensureOpen()
        if (style.spaceBefore > 0f) {
            if (y - style.spaceBefore >= bottomLimit || freshPage) y -= style.spaceBefore
        }
        val protos = protosFor(spans, style)
        val bulletW = if (style.bullet != null) 16f else 0f
        val xBase = marginLeft + style.indentLeft + bulletW
        val avail = (contentWidth - style.indentLeft - bulletW).coerceAtLeast(40f)
        val lines = wrap(protos, avail)
        var firstLine = true
        for (line in lines) {
            val lineH = line.maxSize * style.lineHeightFactor
            ensureSpace(lineH)
            val base = y - lineH * 0.76f
            if (style.backgroundArgb != null) {
                val (r, g, b) = PdfTextUtil.argb(style.backgroundArgb)
                stream!!.setNonStrokingColor(r, g, b)
                stream!!.addRect(
                    marginLeft + style.indentLeft - 4f,
                    y - lineH - 1f,
                    contentWidth - style.indentLeft + 8f,
                    lineH + 2f,
                )
                stream!!.fill()
            }
            if (style.leftBarArgb != null) {
                val (r, g, b) = PdfTextUtil.argb(style.leftBarArgb)
                stream!!.setNonStrokingColor(r, g, b)
                stream!!.addRect(marginLeft + style.indentLeft - 8f, y - lineH, 3f, lineH)
                stream!!.fill()
            }
            val alignOffset = when (style.align) {
                FlowAlign.LEFT -> 0f
                FlowAlign.CENTER -> ((avail - line.width) / 2f).coerceAtLeast(0f)
                FlowAlign.RIGHT -> (avail - line.width).coerceAtLeast(0f)
            }
            if (firstLine && style.bullet != null) {
                val bFont = fonts.font(bold = style.bold, italic = false)
                val bx = marginLeft + style.indentLeft
                val (r, g, b) = PdfTextUtil.argb(style.bulletColorArgb ?: style.colorArgb)
                stream!!.beginText()
                stream!!.setFont(bFont, style.size)
                stream!!.setNonStrokingColor(r, g, b)
                stream!!.setTextMatrix(Matrix.getTranslateInstance(bx, base))
                stream!!.showText(PdfTextUtil.safe(bFont, style.bullet!!))
                stream!!.endText()
            }
            drawLine(line, xBase + alignOffset, base)
            y -= lineH
            firstLine = false
        }
        y -= style.spaceAfter
    }

    /* ======================= tables ======================= */

    fun addTable(
        rows: List<List<FlowCell>>,
        colFractions: List<Float>? = null,
        fontSize: Float = 9.2f,
        headerRow: Boolean = true,
        gridColorArgb: Int = 0xFFD1D5DB.toInt(),
        headerBgArgb: Int = 0xFFEEF2FF.toInt(),
        cellPadding: Float = 4.5f,
        repeatHeader: Boolean = true,
    ) {
        if (rows.isEmpty()) return
        ensureOpen()
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        val widths = FloatArray(cols)
        if (colFractions != null && colFractions.size >= cols) {
            val sum = colFractions.take(cols).sum()
            for (c in 0 until cols) widths[c] = contentWidth * colFractions[c] / sum
        } else {
            val natural = FloatArray(cols) { 30f }
            for ((rIdx, row) in rows.withIndex()) {
                for (c in 0 until cols) {
                    val cell = row.getOrNull(c) ?: continue
                    val bold = cell.bold || (headerRow && rIdx == 0)
                    val font = fonts.font(bold, cell.italic, cell.mono)
                    val w = PdfTextUtil.width(font, fontSize, cell.text) + 2f * cellPadding + 2f
                    if (w > natural[c]) natural[c] = w
                }
            }
            val total = natural.sum()
            if (total > contentWidth) {
                for (c in 0 until cols) widths[c] = contentWidth * natural[c] / total
            } else {
                val extra = (contentWidth - total) / cols
                for (c in 0 until cols) widths[c] = natural[c] + extra
            }
        }

        val lineH = fontSize * 1.32f
        var yStart = y
        var pageX = marginLeft

        fun layoutRow(row: List<FlowCell>, rIdx: Int): List<List<Line>> {
            val out = ArrayList<List<Line>>()
            for (c in 0 until cols) {
                val cell = row.getOrNull(c)
                if (cell == null) {
                    out.add(emptyList())
                    continue
                }
                val bold = cell.bold || (headerRow && rIdx == 0)
                val font = fonts.font(bold, cell.italic, cell.mono)
                val color = cell.colorArgb ?: 0xFF111827.toInt()
                val cellProtos = ArrayList<Proto>()
                var first = true
                for (part in cell.text.replace("\r", "").split("\n")) {
                    if (!first) cellProtos.add(newlineProto(font, fontSize, 0f))
                    first = false
                    val words = part.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    for ((wi, w) in words.withIndex()) {
                        cellProtos.add(
                            Proto(
                                text = w, font = font, size = fontSize, colorArgb = color,
                                underline = false, strike = false,
                                width = PdfTextUtil.width(font, fontSize, w),
                                spaceWidth = PdfTextUtil.width(font, fontSize, " "),
                                link = null, leading = wi > 0,
                            )
                        )
                    }
                }
                if (cellProtos.isEmpty()) cellProtos.add(newlineProto(font, fontSize, 0f))
                out.add(wrap(cellProtos, (widths[c] - 2f * cellPadding).coerceAtLeast(12f)))
            }
            return out
        }

        fun rowHeight(layout: List<List<Line>>): Float {
            val maxLines = layout.maxOfOrNull { it.size } ?: 1
            return maxLines * lineH + 2f * cellPadding
        }

        fun drawRow(row: List<FlowCell>, layout: List<List<Line>>, rIdx: Int, rowH: Float) {
            val out = stream ?: return
            var x = pageX
            val top = if (rIdx == 0) yStart else y
            val bottom = top - rowH
            for (c in 0 until cols) {
                val w = widths[c]
                val cell = row.getOrNull(c)
                val fill = cell?.fillArgb ?: if (headerRow && rIdx == 0) headerBgArgb else null
                if (fill != null) {
                    val (r, g, b) = PdfTextUtil.argb(fill)
                    out.setNonStrokingColor(r, g, b)
                    out.addRect(x, bottom, w, rowH)
                    out.fill()
                }
                x += w
            }
            // Grid
            val (gr, gg, gb) = PdfTextUtil.argb(gridColorArgb)
            out.setStrokingColor(gr, gg, gb)
            out.setLineWidth(0.55f)
            out.addRect(pageX, bottom, contentWidth, rowH)
            x = pageX
            for (c in 0 until cols - 1) {
                x += widths[c]
                out.moveTo(x, top)
                out.lineTo(x, bottom)
            }
            out.stroke()

            x = pageX
            for (c in 0 until cols) {
                val w = widths[c]
                val cell = row.getOrNull(c)
                val lines = layout[c]
                val cellAlign = cell?.align ?: FlowAlign.LEFT
                var lineTop = top - cellPadding
                for (line in lines) {
                    val lw = line.width
                    val offs = when (cellAlign) {
                        FlowAlign.LEFT -> 0f
                        FlowAlign.CENTER -> ((w - 2f * cellPadding - lw) / 2f).coerceAtLeast(0f)
                        FlowAlign.RIGHT -> (w - 2f * cellPadding - lw).coerceAtLeast(0f)
                    }
                    val baseline = lineTop - lineH * 0.76f
                    drawLine(line, x + cellPadding + offs, baseline, cell?.colorArgb)
                    lineTop -= lineH
                }
                x += w
            }
            y = bottom
        }

        val headerLayout = if (headerRow) layoutRow(rows[0], 0) else null
        val headerH = headerLayout?.let { rowHeight(it) } ?: 0f
        var rIdx = 0
        while (rIdx < rows.size) {
            val row = rows[rIdx]
            val layout = layoutRow(row, rIdx)
            val h = rowHeight(layout)
            if (y - h < bottomLimit && !freshPage) {
                nextPage()
                yStart = y
                pageX = marginLeft
                if (headerRow && rIdx > 0 && repeatHeader && headerLayout != null &&
                    headerH < (pageHeight - marginTop - bottomLimit) * 0.5f
                ) {
                    drawRow(rows[0], headerLayout, 0, headerH)
                }
            }
            if (rIdx == 0) yStart = y
            freshPage = false
            drawRow(row, layout, rIdx, h)
            rIdx++
        }
        y -= 6f
    }

    /* ======================= images, rules ======================= */

    fun addImage(
        image: PDImageXObject,
        maxWidth: Float = contentWidth,
        maxHeight: Float = (pageHeight - marginTop - marginBottom) * 0.75f,
        align: FlowAlign = FlowAlign.CENTER,
        spaceAfter: Float = 8f,
    ) {
        ensureOpen()
        val w0 = image.width.toFloat().coerceAtLeast(1f)
        val h0 = image.height.toFloat().coerceAtLeast(1f)
        val scale = minOf(maxWidth / w0, maxHeight / h0)
        val w = w0 * scale
        val h = h0 * scale
        if (y - h < bottomLimit && !freshPage) nextPage()
        val x = when (align) {
            FlowAlign.LEFT -> marginLeft
            FlowAlign.CENTER -> marginLeft + (contentWidth - w) / 2f
            FlowAlign.RIGHT -> marginLeft + contentWidth - w
        }
        stream!!.drawImage(image, x, y - h, w, h)
        y -= h + spaceAfter
        freshPage = false
    }

    fun addHorizontalRule(colorArgb: Int = 0xFFD1D5DB.toInt(), spaceBefore: Float = 4f, spaceAfter: Float = 10f) {
        ensureOpen()
        ensureSpace(spaceBefore + 2f + spaceAfter)
        y -= spaceBefore
        val (r, g, b) = PdfTextUtil.argb(colorArgb)
        stream!!.setNonStrokingColor(r, g, b)
        stream!!.addRect(marginLeft, y, contentWidth, 0.8f)
        stream!!.fill()
        y -= 1.5f + spaceAfter
    }

    // Draws text at an absolute position on the current page (used by signature lines etc.).
    fun drawTextAt(
        text: String,
        x: Float,
        baselineFromTop: Float,
        font: PDFont,
        size: Float,
        colorArgb: Int = 0xFF111827.toInt(),
    ) {
        ensureOpen()
        val (r, g, b) = PdfTextUtil.argb(colorArgb)
        stream!!.beginText()
        stream!!.setFont(font, size)
        stream!!.setNonStrokingColor(r, g, b)
        stream!!.setTextMatrix(Matrix.getTranslateInstance(x, pageHeight - baselineFromTop))
        stream!!.showText(PdfTextUtil.safe(font, text))
        stream!!.endText()
    }

    fun finish(): PDDocument {
        if (finished) return doc
        finished = true
        ensureOpen()
        stream?.close()
        stream = null
        if (showPageNumbers) {
            val total = pages.size
            val font = fonts.regular
            for ((i, page) in pages.withIndex()) {
                val label = "$pageNumberPrefix ${i + 1} of $total"
                val w = PdfTextUtil.width(font, 8.5f, label)
                val cs = PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)
                cs.use {
                    it.beginText()
                    it.setFont(font, 8.5f)
                    it.setNonStrokingColor(0.45f, 0.47f, 0.53f)
                    it.setTextMatrix(Matrix.getTranslateInstance(pageWidth / 2f - w / 2f, 26f))
                    it.showText(PdfTextUtil.safe(font, label))
                    it.endText()
                }
            }
        }
        return doc
    }
}
