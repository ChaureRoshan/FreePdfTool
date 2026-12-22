package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import CHAURE.FreePdfTool.engine.ContentStreamEngine
import CHAURE.FreePdfTool.engine.TextStructureAnalyzer
import CHAURE.FreePdfTool.engine.Bounds
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Structured extraction from an existing PDF (words with styles, detected
// tables) used by PDF -> Word / Excel / HTML / EPUB / PowerPoint-text tools.
// Pure JVM: relies on PDFTextStripper + the app's content-stream analyzer.
object PdfStructure {

    data class TextLine(
        val page: Int,
        val text: String,
        val x: Float,
        val yTopFromTop: Float,
        val yBottomFromTop: Float,
        val height: Float,
        val fontSize: Float,
        val bold: Boolean,
        val italic: Boolean,
    )

    class PageData(
        val index: Int,
        val width: Float,
        val height: Float,
        val lines: List<TextLine>,
        val tables: List<Pair<Bounds, List<List<String>>>>,
        val tableBlocks: List<DocBlock.TableBlock>,
    )

    private class Collector : PDFTextStripper() {
        val pages = ArrayList<Pair<Float, Float>>()
        val raw = ArrayList<MutableList<TextPosition>>()
        private var cur: MutableList<TextPosition>? = null

        init {
            sortByPosition = true
        }

        override fun startPage(page: PDPage) {
            super.startPage(page)
            val rot = ((page.rotation % 360) + 360) % 360
            val box = page.cropBox ?: page.mediaBox
            val w = if (rot == 90 || rot == 270) box.height else box.width
            val h = if (rot == 90 || rot == 270) box.width else box.height
            pages.add(w to h)
            cur = ArrayList()
            raw.add(cur!!)
        }

        override fun processTextPosition(text: TextPosition) {
            val u = text.unicode
            if (!u.isNullOrEmpty() && u != "\n" && u != "\r" && u != "\u0000") {
                cur?.add(text)
            }
            super.processTextPosition(text)
        }
    }

    private fun isBoldFont(font: PDFont?): Boolean {
        val n = (font?.name ?: "").lowercase()
        if (n.contains("bold") || n.contains("black") || n.contains("heavy") || n.contains("demi") || n.contains("semibold")) return true
        val desc = runCatching { font?.fontDescriptor }.getOrNull() ?: return false
        // PDFontDescriptor exposes no isBold(); use the font flags (ForceBold bit 18 / weight).
        val flags = runCatching { desc.fontWeight }.getOrNull() ?: 0f
        if (flags >= 600f) return true
        val forceBold = runCatching { desc.isForceBold }.getOrNull() ?: false
        return forceBold || n.contains("medi") || n.contains("bd")
    }

    private fun isItalicFont(font: PDFont?): Boolean {
        val n = (font?.name ?: "").lowercase()
        if (n.contains("italic") || n.contains("oblique")) return true
        return runCatching { font?.fontDescriptor?.isItalic }.getOrNull() ?: false
    }

    private fun buildLines(pageIdx: Int, raw: List<TextPosition>, boldNamed: Boolean = false): List<TextLine> {
        if (raw.isEmpty()) return emptyList()
        val glyphs = raw.filter { (it.widthDirAdj > 0f || !it.unicode.isNullOrBlank()) }
            .sortedWith(compareBy<TextPosition> { it.yDirAdj }.thenBy { it.xDirAdj })
        val out = ArrayList<TextLine>()
        var bucket = ArrayList<TextPosition>()
        var bucketY = 0f
        var bucketH = 10f

        fun flush() {
            if (bucket.isEmpty()) return
            bucket.sortBy { it.xDirAdj }
            val sb = StringBuilder()
            var prevEnd = Float.NaN
            var maxSize = 0f
            var xMin = Float.MAX_VALUE
            var yTop = Float.MAX_VALUE
            var yBot = -Float.MAX_VALUE
            var boldVotes = 0
            var italicVotes = 0
            var votes = 0
            for (g in bucket) {
                val u = g.unicode ?: continue
                val sz = if (g.fontSizeInPt > 0f) g.fontSizeInPt else (g.heightDir.takeIf { it > 0f } ?: 10f)
                val x = g.xDirAdj
                if (!prevEnd.isNaN()) {
                    val gap = x - prevEnd
                    val spaceThreshold = max(0.9f, sz * 0.2f)
                    if (gap > spaceThreshold && sb.isNotEmpty() && !sb.last().isWhitespace() && !u.first().isWhitespace()) {
                        sb.append(' ')
                    }
                }
                sb.append(u)
                prevEnd = x + if (g.widthDirAdj > 0f) g.widthDirAdj else u.length * sz * 0.5f
                if (sz > maxSize) maxSize = sz
                if (x < xMin) xMin = x
                if (g.yDirAdj < yTop) yTop = g.yDirAdj
                val bottom = g.yDirAdj + (g.heightDir.takeIf { it > 0f } ?: sz)
                if (bottom > yBot) yBot = bottom
                if (u.isNotBlank()) {
                    votes++
                    if (isBoldFont(g.font)) boldVotes++
                    if (isItalicFont(g.font)) italicVotes++
                }
            }
            val text = sb.toString().replace(Regex("[ \\t]+"), " ").trim()
            if (text.isNotEmpty()) {
                out.add(
                    TextLine(
                        page = pageIdx,
                        text = text,
                        x = xMin,
                        yTopFromTop = yTop,
                        yBottomFromTop = yBot,
                        height = (yBot - yTop).coerceAtLeast(1f),
                        fontSize = if (maxSize > 0f) maxSize else 10f,
                        bold = votes > 0 && boldVotes * 2 >= votes,
                        italic = votes > 0 && italicVotes * 2 >= votes,
                    )
                )
            }
            bucket = ArrayList()
        }

        for (g in glyphs) {
            val h = g.heightDir.takeIf { it > 0f } ?: g.fontSizeInPt.coerceAtLeast(1f)
            if (bucket.isEmpty()) {
                bucket.add(g); bucketY = g.yDirAdj; bucketH = h
            } else {
                val tol = max(2.2f, 0.48f * max(bucketH, h))
                if (abs(g.yDirAdj - bucketY) <= tol) {
                    bucket.add(g)
                    bucketH = max(bucketH, h)
                } else {
                    flush()
                    bucket.add(g); bucketY = g.yDirAdj; bucketH = h
                }
            }
        }
        flush()
        // Reading order: top to bottom, then left to right for same visual line.
        return out.sortedWith(compareBy<TextLine> { (it.yTopFromTop / 3f).toInt() }.thenBy { it.yTopFromTop }.thenBy { it.x })
    }

    private fun tablesOf(page: PDPage): List<Pair<Bounds, List<List<String>>>> {
        val parsed = runCatching { ContentStreamEngine.parse(page) }.getOrNull() ?: return emptyList()
        val sem = runCatching { TextStructureAnalyzer.analyze(parsed) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Pair<Bounds, List<List<String>>>>()
        for (t in sem.tables) {
            val rows = t.rows.map { r -> r.cells.map { c -> c.text.replace(Regex("\\s+"), " ").trim() } }
            if (rows.isEmpty()) continue
            val cols = rows.maxOf { it.size }
            if (cols < 2) continue
            val norm = rows.map { r -> List(cols) { i -> r.getOrElse(i) { "" } } }
            // Ignore vertical-text "tables" with almost no content.
            if (norm.sumOf { r -> r.sumOf { it.length } } < 4) continue
            out.add(t.bounds to norm)
        }
        return out
    }

    fun analyze(doc: PDDocument): List<PageData> {
        val col = Collector()
        runCatching { col.getText(doc) }
        val pages = doc.pages.toList()
        val result = ArrayList<PageData>()
        for ((i, page) in pages.withIndex()) {
            val dims = col.pages.getOrNull(i) ?: run {
                val b = page.cropBox ?: page.mediaBox
                b.width to b.height
            }
            val (w, h) = dims
            val lines = buildLines(i, col.raw.getOrNull(i).orEmpty())
            val tables = tablesOf(page)
            val tableBlocks = tables.map { (_, rows) -> DocBlock.TableBlock(rows.map { r -> r.map { FlowCell(it) } }, headerRow = true) }
            result.add(PageData(i, w, h, lines, tables, tableBlocks))
        }
        return result
    }

    private fun medianFontSize(pages: List<PageData>): Float {
        val sizes = ArrayList<Float>()
        for (p in pages) for (l in p.lines) {
            if (l.text.length >= 3) {
                sizes.add(l.fontSize)
                if (sizes.size > 4000) break
            }
        }
        if (sizes.isEmpty()) return 10f
        sizes.sort()
        return sizes[sizes.size / 2].coerceIn(6f, 16f)
    }

    private fun inBounds(line: TextLine, b: Bounds): Boolean {
        // TextLine y is measured from the top; semantic bounds are PDF user space (origin bottom-left).
        val cyTop = (line.yTopFromTop + line.yBottomFromTop) / 2f
        val cx = line.x + 2f
        // Caller supplies height via closure; see usage with page height.
        return cx in b.minX..b.maxX && cyTop >= 0f
    }

    private fun isFooterLike(line: TextLine, pageHeight: Float): Boolean {
        val t = line.text.trim()
        if (t.isEmpty()) return true
        val nearBottom = line.yTopFromTop > pageHeight - max(40f, pageHeight * 0.055f)
        val nearTop = line.yBottomFromTop < max(28f, pageHeight * 0.04f)
        if (nearBottom || nearTop) {
            if (Regex("^(page\\s*)?\\d+(\\s*(/|of)\\s*\\d+)?$", RegexOption.IGNORE_CASE).matches(t)) return true
            if (Regex("^[-–—]?\\s*\\d+\\s*[-–—]?$").matches(t)) return true
            if (Regex("^(page|pg\\.?)\\s*\\d+", RegexOption.IGNORE_CASE).matches(t) && t.length < 22) return true
        }
        return false
    }

    // Converts the PDF into a block document (headings, paragraphs, tables).
    // Page breaks are inserted between pages. Images are not extracted.
    fun toBlocks(doc: PDDocument): List<DocBlock> {
        val pages = analyze(doc)
        val median = medianFontSize(pages)
        val out = ArrayList<DocBlock>()
        for ((pi, p) in pages.withIndex()) {
            if (pi > 0 && out.isNotEmpty()) out.add(DocBlock.PageBreak)
            val pageHeight = p.height
            val tables = p.tables
            data class Element(val topFromTop: Float, val block: DocBlock)
            val elems = ArrayList<Element>()

            // Tables (bounds are in PDF space: topFromTop = pageHeight - bounds.maxY)
            for ((bounds, rows) in tables) {
                val top = pageHeight - bounds.maxY
                elems.add(Element(top, DocBlock.TableBlock(rows.map { r -> r.map { FlowCell(it) } }, headerRow = true)))
            }

            // Lines not inside a table.
            val free = p.lines.filter { l ->
                if (isFooterLike(l, pageHeight)) return@filter false
                val topPdf = pageHeight - l.yTopFromTop
                val bottomPdf = pageHeight - l.yBottomFromTop
                val cx = l.x + 2f
                val cy = (topPdf + bottomPdf) / 2f
                tables.none { (b, _) ->
                    val pad = 3f
                    cx >= b.minX - pad && cx <= b.maxX + pad && cy >= b.minY - pad && cy <= b.maxY + pad
                }
            }

            // Group lines into paragraphs / headings.
            var i = 0
            while (i < free.size) {
                val l = free[i]
                val ratio = l.fontSize / median
                val short = l.text.length <= 140
                val isHeading = short && (ratio >= 1.6f || (l.bold && ratio >= 1.28f && l.text.length <= 100) || (l.bold && Regex("^(chapter|section|part|unit|appendix)\\b", RegexOption.IGNORE_CASE).containsMatchIn(l.text)))
                if (isHeading) {
                    val level = when {
                        ratio >= 1.9f -> 1
                        ratio >= 1.55f -> 2
                        ratio >= 1.28f -> 3
                        else -> 3
                    }
                    elems.add(Element(l.yTopFromTop, DocBlock.Heading(level, l.text)))
                    i++
                    continue
                }
                // Paragraph: merge following lines with similar size and tight vertical gap.
                val spans = ArrayList<Span>()
                val first = l
                val size = l.fontSize
                spans.add(Span(l.text, bold = l.bold, italic = l.italic))
                var last = l
                i++
                while (i < free.size) {
                    val n = free[i]
                    val nRatio = n.fontSize / median
                    val nHeading = n.text.length <= 140 && (nRatio >= 1.6f || (n.bold && nRatio >= 1.28f && n.text.length <= 100))
                    if (nHeading) break
                    val gap = n.yTopFromTop - last.yBottomFromTop
                    val sizeDiff = abs(n.fontSize - size)
                    val prevEndsSentence = last.text.trimEnd().lastOrNull()?.let { it in ".!?:;" } == true
                    val nStartsUpper = n.text.firstOrNull()?.isUpperCase() == true
                    // A big vertical gap or a new indented/upper start after a finished sentence begins a new paragraph.
                    val newPara = gap > max(size * 0.95f, 4f) ||
                        sizeDiff > max(1.6f, size * 0.18f) ||
                        (prevEndsSentence && nStartsUpper && n.x > first.x + 6f) ||
                        (prevEndsSentence && n.x > first.x + size * 2.2f && first.x > 52f)
                    if (newPara) break
                    if (prevEndsSentence && first.x <= 52f && gap > size * 0.35f) break
                    if (prevEndsSentence && first.x <= 52f && n.x > first.x + 6f) break
                    val joinWithSpace = !last.text.endsWith("-") || gap > size * 0.6f
                    if (last.text.endsWith("-") && !joinWithSpace) {
                        spans.add(Span(n.text, bold = n.bold, italic = n.italic))
                    } else {
                        spans.add(Span(" "))
                        spans.add(Span(n.text, bold = n.bold || first.bold && n.bold, italic = n.italic))
                    }
                    last = n
                    i++
                }
                // De-hyphenate line-break hyphens like "exam-\nple".
                val fixed = ArrayList<Span>()
                for (idx in spans.indices) {
                    val sp = spans[idx]
                    if (sp.text == " " && idx + 1 < spans.size && idx > 0 && spans[idx - 1].text.endsWith("-") && spans[idx + 1].text.firstOrNull()?.isLowerCase() == true) {
                        continue
                    }
                    if (sp.text.endsWith("-") && idx + 2 < spans.size && spans[idx + 1].text == " " && spans[idx + 2].text.firstOrNull()?.isLowerCase() == true && idx > 0) {
                        // keep hyphen: compound words are more common than soft hyphens
                    }
                    fixed.add(sp)
                }
                elems.add(Element(first.yTopFromTop, DocBlock.Paragraph(fixed)))
            }

            elems.sortBy { it.topFromTop }
            for (e in elems) out.add(e.block)
        }
        // Drop trailing page breaks.
        while (out.isNotEmpty() && out.last() == DocBlock.PageBreak) out.removeAt(out.size - 1)
        return out
    }

    // Column splitting by x-gaps for table-ish pages without ruled tables.
    private fun gapColumns(lines: List<TextLine>): List<List<String>> {
        if (lines.size < 2) return emptyList()
        // Split each visual line into cells using multiple spaces we already lost: use x positions instead:
        // approximate by splitting on runs of 2+ spaces is impossible after trimming, so use tokens with x unavailable.
        // Instead use consistent multi-column heuristic on text separated by 3+ spaces or tabs.
        val rows = lines.map { it.text.split(Regex("\\s{3,}|\\t+")).map { c -> c.trim() } }
        val multi = rows.count { it.size >= 2 }
        if (multi < max(2, rows.size / 2)) return emptyList()
        val cols = rows.maxOf { it.size }
        return rows.map { r -> List(cols) { r.getOrElse(it) { "" } } }
    }

    // Extracts tables page-by-page; falls back to a single gap-split sheet.
    fun extractTables(doc: PDDocument): List<SheetData> {
        val pages = analyze(doc)
        val sheets = ArrayList<SheetData>()
        for (p in pages) {
            if (p.tables.isEmpty()) continue
            val rows = ArrayList<List<String>>()
            for ((ti, pair) in p.tables.withIndex()) {
                if (ti > 0) rows.add(emptyList())
                rows.addAll(pair.second)
            }
            if (rows.isNotEmpty()) sheets.add(SheetData("Page ${p.index + 1}", rows).trimmed())
        }
        if (sheets.isNotEmpty()) return sheets
        // Fallback: try multiple-space columns from the plain text stripper output.
        val allRows = ArrayList<List<String>>()
        for (p in pages) {
            val rawLines = p.lines.map { it.text }
            val sep = rawLines.count { Regex("\\s{3,}|\\t").containsMatchIn(it) }
            if (sep >= 2) {
                for (l in rawLines) {
                    val cells = l.split(Regex("\\s{3,}|\\t+")).map { it.trim() }
                    if (cells.size >= 2) allRows.add(cells)
                }
                allRows.add(emptyList())
            }
        }
        if (allRows.isNotEmpty()) {
            val cols = allRows.filter { it.isNotEmpty() }.maxOf { it.size }
            return listOf(SheetData("Extracted", allRows.map { r -> if (r.isEmpty()) r else List(cols) { r.getOrElse(it) { "" } } }))
        }
        // Last resort: single-column lines so the export still carries the text.
        val lines = pages.flatMap { p -> p.lines.map { listOf(it.text) } }
        if (lines.isEmpty()) throw java.io.IOException("No tables or text found to export")
        return listOf(SheetData("Text", lines))
    }

    // Rich HTML rendition of a block list (PDF -> HTML, Create PDF preview).
    fun toHtml(blocks: List<DocBlock>, title: String = "Document"): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        sb.append("<title>").append(HtmlBlocks.htmlEscape(title)).append("</title><style>")
        sb.append("body{font-family:-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;line-height:1.55;color:#1f2937;max-width:860px;margin:0 auto;padding:28px 22px;background:#fff}")
        sb.append("h1,h2,h3,h4,h5,h6{color:#111827;line-height:1.25;margin:1.1em 0 .45em}h1{font-size:1.8em;border-bottom:1px solid #e5e7eb;padding-bottom:.25em}h2{font-size:1.42em}h3{font-size:1.18em}")
        sb.append("p{margin:0 0 .8em}ul,ol{margin:0 0 .9em;padding-left:1.5em}li{margin:.2em 0}blockquote{margin:.9em 0;padding:.35em 1em;border-left:3px solid #6366f1;background:#f8fafc;color:#374151;font-style:italic}")
        sb.append("pre{background:#f1f5f9;padding:.85em 1em;border-radius:6px;overflow:auto;font-family:ui-monospace,Menlo,Consolas,monospace;font-size:.86em;white-space:pre-wrap}code{font-family:ui-monospace,Menlo,Consolas,monospace;background:#f1f5f9;padding:0 .25em;border-radius:3px}")
        sb.append("table{border-collapse:collapse;width:100%;margin:1em 0;font-size:.9em}td,th{border:1px solid #d1d5db;padding:.4em .55em;text-align:left;vertical-align:top}th{background:#eef2ff;font-weight:650}tr:nth-child(even) td{background:#fafafa}")
        sb.append("hr{border:none;border-top:1px solid #d1d5db;margin:1.2em 0}.page-break{page-break-after:always;border:none;height:0;margin:0}img{max-width:100%}@media print{body{max-width:none;padding:0}}")
        sb.append("</style></head><body>\n")
        var li = 0
        while (li < blocks.size) {
            val b = blocks[li]
            when (b) {
                is DocBlock.Heading -> {
                    val lvl = b.level.coerceIn(1, 6)
                    sb.append("<h$lvl>").append(HtmlBlocks.htmlEscape(b.text)).append("</h$lvl>\n")
                }
                is DocBlock.Paragraph -> sb.append("<p>").append(spansToHtml(b.spans)).append("</p>\n")
                is DocBlock.ListBlock -> {
                    val tag = if (b.ordered) "ol" else "ul"
                    val startAttr = if (b.ordered && b.start != 1) " start=\"${b.start}\"" else ""
                    sb.append("<$tag$startAttr>\n")
                    var j = li
                    while (j < blocks.size) {
                        val lb = blocks[j] as? DocBlock.ListBlock ?: break
                        if (lb.ordered != b.ordered) break
                        for (item in lb.items) sb.append("<li>").append(spansToHtml(item)).append("</li>\n")
                        j++
                        // stop at depth changes but keep simple flat groups
                        if (j < blocks.size && (blocks[j] as? DocBlock.ListBlock)?.depth != b.depth) break
                    }
                    sb.append("</$tag>\n")
                    li = j
                    continue
                }
                is DocBlock.TableBlock -> {
                    sb.append("<table>\n")
                    for ((ri, row) in b.rows.withIndex()) {
                        sb.append("<tr>")
                        for (cell in row) {
                            val tag = if (b.headerRow && ri == 0) "th" else "td"
                            val align = when (cell.align) {
                                FlowAlign.CENTER -> " style=\"text-align:center\""
                                FlowAlign.RIGHT -> " style=\"text-align:right\""
                                else -> ""
                            }
                            val content = HtmlBlocks.htmlEscape(cell.text).replace("\n", "<br>")
                            sb.append("<$tag$align>").append(content).append("</$tag>")
                        }
                        sb.append("</tr>\n")
                    }
                    sb.append("</table>\n")
                }
                is DocBlock.CodeBlock -> sb.append("<pre><code>").append(HtmlBlocks.htmlEscape(b.text)).append("</code></pre>\n")
                is DocBlock.Quote -> sb.append("<blockquote>").append(spansToHtml(b.spans)).append("</blockquote>\n")
                is DocBlock.ImageBlock -> {
                    val mime = Ooxml.imageMime(Ooxml.imageExt(b.bytes))
                    val b64 = java.util.Base64.getEncoder().encodeToString(b.bytes)
                    sb.append("<figure style=\"margin:1em 0;text-align:center\"><img src=\"data:$mime;base64,$b64\" alt=\"").append(HtmlBlocks.htmlEscape(b.caption.orEmpty())).append("\"></figure>\n")
                }
                DocBlock.Rule -> sb.append("<hr>\n")
                DocBlock.PageBreak -> sb.append("<hr class=\"page-break\">\n")
            }
            li++
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun spansToHtml(spans: List<Span>): String {
        val sb = StringBuilder()
        for (sp in spans) {
            var html = HtmlBlocks.htmlEscape(sp.text).replace("\n", "<br>")
            if (sp.mono) html = "<code>$html</code>"
            if (sp.underline) html = "<u>$html</u>"
            if (sp.strike) html = "<s>$html</s>"
            if (sp.italic) html = "<em>$html</em>"
            if (sp.bold) html = "<strong>$html</strong>"
            if (!sp.linkUrl.isNullOrBlank()) html = "<a href=\"${HtmlBlocks.htmlEscape(sp.linkUrl)}\">$html</a>"
            sb.append(html)
        }
        return sb.toString()
    }

    fun toEpub(title: String, author: String, blocks: List<DocBlock>): ByteArray {
        // Chapters split on page breaks (fallback: chunk every ~12k characters).
        val pages = ArrayList<MutableList<DocBlock>>()
        var cur = ArrayList<DocBlock>()
        for (b in blocks) {
            if (b == DocBlock.PageBreak) {
                if (cur.isNotEmpty()) pages.add(cur)
                cur = ArrayList()
            } else cur.add(b)
        }
        if (cur.isNotEmpty()) pages.add(cur)
        val chapters = ArrayList<List<DocBlock>>()
        for (p in pages) {
            val hasText = p.any { it !is DocBlock.ImageBlock && it != DocBlock.Rule }
            if (!hasText) continue
            if (p.size > 400) {
                // Very dense page: split into parts so e-readers stay responsive.
                p.chunked(300).forEach { chapters.add(it) }
            } else chapters.add(p)
        }
        if (chapters.isEmpty()) chapters.add(listOf(DocBlock.Paragraph(title.ifBlank { "Empty document" })))
        return EpubWriter.write(title, author, chapters)
    }
}
