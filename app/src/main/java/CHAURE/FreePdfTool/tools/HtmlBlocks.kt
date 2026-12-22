package CHAURE.FreePdfTool.tools

// Tolerant HTML/XHTML -> block parser used for EPUB import and as a fallback
// layout for HTML files. Not a full browser: it understands headings,
// paragraphs, lists, quotes, pre, tables, images and the common inline tags.
object HtmlBlocks {

    private val skipTags = setOf("script", "style", "head", "svg", "noscript", "template")

    private class Token(
        val text: String?,
        val tag: String?,
        val closing: Boolean,
        val selfClosing: Boolean,
        val attrs: Map<String, String>,
    )

    private fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi in (i + 1)..(i + 12)) {
                    val ent = s.substring(i + 1, semi)
                    val rep: String? = when {
                        ent == "amp" -> "&"
                        ent == "lt" -> "<"
                        ent == "gt" -> ">"
                        ent == "quot" -> "\""
                        ent == "apos" || ent == "#39" -> "'"
                        ent == "nbsp" || ent == "#160" -> " "
                        ent == "mdash" || ent == "#8212" -> "—"
                        ent == "ndash" || ent == "#8211" -> "–"
                        ent == "hellip" || ent == "#8230" -> "…"
                        ent == "copy" || ent == "#169" -> "©"
                        ent == "reg" || ent == "#174" -> "®"
                        ent == "trade" || ent == "#8482" -> "™"
                        ent == "rsquo" || ent == "#8217" -> "’"
                        ent == "lsquo" || ent == "#8216" -> "‘"
                        ent == "ldquo" || ent == "#8220" -> "“"
                        ent == "rdquo" || ent == "#8221" -> "”"
                        ent == "bull" || ent == "#8226" -> "•"
                        ent == "euro" || ent == "#8364" -> "€"
                        ent == "pound" || ent == "#163" -> "£"
                        ent == "yen" || ent == "#165" -> "¥"
                        ent.startsWith("#x") || ent.startsWith("#X") -> ent.substring(2).toIntOrNull(16)?.let { cp -> if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else null }
                        ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { cp -> if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else null }
                        else -> null
                    }
                    if (rep != null) {
                        sb.append(rep)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    private fun parseAttrs(body: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val space = body.indexOfFirst { it.isWhitespace() }
        if (space < 0) return out
        val regex = Regex("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*(?:=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+)))?")
        for (m in regex.findAll(body.substring(space))) {
            val key = m.groupValues[1].lowercase()
            val value = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
            if (key !in out) out[key] = decodeEntities(value)
        }
        return out
    }

    private fun tokenize(html: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        val s = html
        while (i < s.length) {
            val lt = s.indexOf('<', i)
            if (lt < 0) {
                out.add(Token(decodeEntities(s.substring(i)), null, false, false, emptyMap()))
                break
            }
            if (lt > i) out.add(Token(decodeEntities(s.substring(i, lt)), null, false, false, emptyMap()))
            if (s.startsWith("<!--", lt)) {
                val end = s.indexOf("-->", lt + 4)
                i = if (end < 0) s.length else end + 3
                continue
            }
            if (s.startsWith("<![CDATA[", lt)) {
                val end = s.indexOf("]]>", lt + 9)
                val data = if (end < 0) s.substring(lt + 9) else s.substring(lt + 9, end)
                out.add(Token(data, null, false, false, emptyMap()))
                i = if (end < 0) s.length else end + 3
                continue
            }
            if (s.startsWith("<!", lt) || s.startsWith("<?", lt)) {
                val end = s.indexOf('>', lt + 2)
                i = if (end < 0) s.length else end + 1
                continue
            }
            var j = lt + 1
            var quote: Char? = null
            while (j < s.length) {
                val c = s[j]
                if (quote != null) {
                    if (c == quote) quote = null
                } else if (c == '"' || c == '\'') {
                    quote = c
                } else if (c == '>') break
                j++
            }
            if (j >= s.length) {
                out.add(Token(decodeEntities(s.substring(lt)), null, false, false, emptyMap()))
                break
            }
            val inner = s.substring(lt + 1, j).trim()
            i = j + 1
            if (inner.isEmpty()) continue
            val closing = inner.startsWith("/")
            val selfClosing = inner.endsWith("/")
            val body = inner.removePrefix("/").trimEnd('/').trim()
            val name = body.takeWhile { !it.isWhitespace() }.lowercase()
            if (name.isEmpty()) continue
            out.add(Token(null, name, closing, selfClosing, if (closing) emptyMap() else parseAttrs(body)))
        }
        return out
    }

    fun parse(html: String, resolveImage: ((String) -> ByteArray?)? = null): List<DocBlock> {
        val tokens = tokenize(html)
        val blocks = ArrayList<DocBlock>()

        var bold = 0
        var italic = 0
        var underline = 0
        var strike = 0
        var mono = 0
        var link: String? = null
        var headingLevel = 0
        var quoteDepth = 0
        var preDepth = 0
        var skipDepth = 0
        var inTable = false
        var inCell = false
        var cellBold = false
        var cellAlign = FlowAlign.LEFT
        var pendingImage: Pair<String, String>? = null

        val spans = ArrayList<Span>()
        val cellSpans = ArrayList<Span>()
        val preText = StringBuilder()
        val title = StringBuilder()
        var inTitle = false
        val cellRows = ArrayList<List<FlowCell>>()
        var cells = ArrayList<FlowCell>()
        val listStack = ArrayList<Pair<Boolean, MutableList<List<Span>>>>()

        fun cleanInline(src: List<Span>): List<Span> {
            val cleaned = src.map { it.copy(text = it.text.replace(Regex("[ \\t\\r\\n]+"), " ")) }
                .filter { it.text.isNotEmpty() }.toMutableList()
            if (cleaned.isEmpty()) return emptyList()
            cleaned[0] = cleaned[0].copy(text = cleaned[0].text.trimStart())
            val li = cleaned.size - 1
            cleaned[li] = cleaned[li].copy(text = cleaned[li].text.trimEnd())
            return cleaned.filter { it.text.isNotEmpty() }
        }

        // Quote paragraphs are collected separately so multiple <p> inside one
        // blockquote become separate quote blocks in order.
        val flows = ArrayList<DocBlock>()

        fun flushSpans() {
            if (inCell) {
                // Text already routed to cellSpans.
                spans.clear()
                return
            }
            if (spans.isEmpty()) return
            val final = cleanInline(spans)
            spans.clear()
            if (final.isEmpty()) return
            if (headingLevel > 0) {
                val plain = final.joinToString("") { it.text }.trim()
                if (plain.isNotEmpty()) blocks.add(DocBlock.Heading(headingLevel.coerceIn(1, 6), plain))
            } else if (quoteDepth > 0) {
                flows.add(DocBlock.Quote(final))
            } else {
                blocks.add(DocBlock.Paragraph(final))
            }
        }

        fun emitQuoteBreak() {
            if (spans.isEmpty()) return
            val final = cleanInline(spans)
            spans.clear()
            if (final.isNotEmpty()) flows.add(DocBlock.Quote(final))
        }

        fun flushCell() {
            if (!inCell) return
            val text = cellSpans.joinToString("") { it.text }.replace(Regex("\\s+"), " ").trim()
            val anyBold = cellBold || (cellSpans.isNotEmpty() && cellSpans.first().bold)
            val anyItalic = cellSpans.isNotEmpty() && cellSpans.first().italic
            val anyMono = cellSpans.isNotEmpty() && cellSpans.first().mono
            cells.add(FlowCell(text, bold = anyBold, italic = anyItalic, mono = anyMono, align = cellAlign))
            cellSpans.clear()
            inCell = false
            cellBold = false
            cellAlign = FlowAlign.LEFT
        }

        fun flushRow() {
            flushCell()
            if (cells.isNotEmpty()) {
                cellRows.add(cells.toList())
                cells = ArrayList()
            }
        }

        fun flushTable() {
            flushRow()
            if (cellRows.isNotEmpty()) {
                val cols = cellRows.maxOf { it.size }
                if (cols > 0) {
                    blocks.add(
                        DocBlock.TableBlock(cellRows.map { r -> List(cols) { c -> r.getOrElse(c) { FlowCell("") } } })
                    )
                }
            }
            cellRows.clear()
            cells = ArrayList()
            inTable = false
        }

        fun pushSpan(sp: Span) {
            if (inCell) cellSpans.add(sp) else spans.add(sp)
        }

        for (tok in tokens) {
            val tag = tok.tag
            if (tag == null) {
                val text = tok.text ?: continue
                if (skipDepth > 0) continue
                if (inTitle) {
                    title.append(text)
                    continue
                }
                if (preDepth > 0) {
                    preText.append(text)
                    continue
                }
                val clean = text.replace('\u00A0', ' ')
                if (clean.isBlank()) {
                    val target = if (inCell) cellSpans else spans
                    if (target.isNotEmpty() && target.last().text.lastOrNull()?.isWhitespace() != true) {
                        pushSpan(Span(" ", bold = bold > 0, italic = italic > 0, underline = underline > 0, strike = strike > 0, mono = mono > 0, linkUrl = link))
                    }
                    continue
                }
                pushSpan(Span(clean, bold = bold > 0, italic = italic > 0, underline = underline > 0, strike = strike > 0, mono = mono > 0, linkUrl = link))
                continue
            }

            if (tag in skipTags) {
                if (tok.closing) {
                    if (skipDepth > 0) skipDepth--
                } else if (!tok.selfClosing) skipDepth++
                continue
            }
            if (skipDepth > 0) continue

            if (tag == "title") {
                if (!inTitle && tok.closing && title.isNotBlank() && !blocks.any { it is DocBlock.Heading && it.level == 1 }) {
                    // Title is stored as plain text only when the body has no heading.
                }
                inTitle = !tok.closing && !tok.selfClosing
                continue
            }

            if (tok.closing) {
                when (tag) {
                    "h1", "h2", "h3", "h4", "h5", "h6" -> {
                        flushSpans()
                        headingLevel = 0
                    }
                    "p", "dt", "dd", "figcaption" -> {
                        if (inCell) { /* text already in cell */ }
                        else if (quoteDepth > 0) emitQuoteBreak()
                        else flushSpans()
                    }
                    "div", "section", "article", "main", "header", "footer", "aside", "nav", "body", "html", "figure" -> {
                        if (!inCell && quoteDepth == 0) flushSpans()
                    }
                    "blockquote" -> {
                        if (quoteDepth > 0) {
                            quoteDepth--
                            if (quoteDepth == 0) {
                                emitQuoteBreak()
                                blocks.addAll(flows)
                                flows.clear()
                            }
                        }
                    }
                    "b", "strong" -> if (bold > 0) bold--
                    "i", "em", "cite" -> if (italic > 0) italic--
                    "u", "ins" -> if (underline > 0) underline--
                    "s", "strike", "del" -> if (strike > 0) strike--
                    "code", "kbd", "samp", "tt" -> if (mono > 0) mono--
                    "a" -> link = null
                    "pre" -> {
                        if (preDepth > 0) preDepth--
                        if (preDepth == 0) {
                            val code = preText.toString().replace("\r\n", "\n").replace('\r', '\n').trim('\n')
                            if (code.isNotBlank()) blocks.add(DocBlock.CodeBlock(code))
                            preText.setLength(0)
                        }
                    }
                    "li" -> {
                        if (listStack.isNotEmpty()) {
                            val list = listStack.last().second
                            if (spans.isNotEmpty()) {
                                val final = cleanInline(spans)
                                spans.clear()
                                if (final.isNotEmpty()) list.add(final)
                            }
                        }
                    }
                    "ul", "ol" -> {
                        if (listStack.isNotEmpty()) {
                            val (ordered, items) = listStack.removeAt(listStack.size - 1)
                            if (items.isNotEmpty()) {
                                blocks.add(DocBlock.ListBlock(items.toList(), ordered = ordered, depth = listStack.size))
                            }
                        }
                    }
                    "td", "th" -> flushCell()
                    "tr" -> flushRow()
                    "table" -> flushTable()
                    else -> {}
                }
                continue
            }

            // Opening tags
            when (tag) {
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    if (!inCell && quoteDepth == 0) flushSpans()
                    headingLevel = tag.substring(1).toIntOrNull() ?: 1
                }
                "p", "dt", "dd", "figcaption" -> {
                    if (quoteDepth > 0 && spans.isNotEmpty()) emitQuoteBreak()
                    else if (!inCell && listStack.isEmpty()) flushSpans()
                }
                "div", "section", "article", "main", "header", "footer", "aside", "nav", "figure" -> {
                    if (!inCell && quoteDepth == 0 && listStack.isEmpty()) flushSpans()
                }
                "blockquote" -> {
                    if (quoteDepth == 0) flushSpans()
                    if (!tok.selfClosing) quoteDepth++
                }
                "b", "strong" -> if (!tok.selfClosing) bold++
                "i", "em", "cite" -> if (!tok.selfClosing) italic++
                "u", "ins" -> if (!tok.selfClosing) underline++
                "s", "strike", "del" -> if (!tok.selfClosing) strike++
                "code", "kbd", "samp", "tt" -> if (!tok.selfClosing) mono++
                "a" -> if (!tok.selfClosing) link = tok.attrs["href"]?.takeIf { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("javascript:", true) }
                "br" -> {
                    if (preDepth > 0) preText.append('\n')
                    else if (inCell) cellSpans.add(Span(" "))
                    else spans.add(Span("\n"))
                }
                "hr" -> {
                    if (!inCell && quoteDepth == 0) {
                        flushSpans()
                        if (!inTable) blocks.add(DocBlock.Rule)
                    }
                }
                "pre" -> {
                    if (!inCell && quoteDepth == 0) flushSpans()
                    if (!tok.selfClosing) preDepth++
                }
                "table" -> {
                    if (!inCell && quoteDepth == 0 && listStack.isEmpty()) flushSpans()
                    inTable = true
                    cellRows.clear()
                    cells = ArrayList()
                }
                "tr" -> if (inTable) flushRow()
                "td", "th" -> if (inTable) {
                    flushCell()
                    inCell = true
                    cellBold = tag == "th"
                    cellAlign = when (tok.attrs["align"]?.lowercase()) {
                        "center" -> FlowAlign.CENTER
                        "right" -> FlowAlign.RIGHT
                        else -> FlowAlign.LEFT
                    }
                    tok.attrs["style"]?.let { st ->
                        if (Regex("text-align\\s*:\\s*center", RegexOption.IGNORE_CASE).containsMatchIn(st)) cellAlign = FlowAlign.CENTER
                        if (Regex("text-align\\s*:\\s*right", RegexOption.IGNORE_CASE).containsMatchIn(st)) cellAlign = FlowAlign.RIGHT
                    }
                }
                "ul", "ol" -> {
                    if (!tok.selfClosing) {
                        // Text directly inside a list before the first <li> is flushed into the parent context.
                        if (!inCell && quoteDepth == 0 && spans.isNotEmpty() && listStack.isEmpty()) flushSpans()
                        listStack.add((tag == "ol") to ArrayList())
                    }
                }
                "li" -> {
                    if (listStack.isNotEmpty() && spans.isNotEmpty()) {
                        val final = cleanInline(spans)
                        spans.clear()
                        if (final.isNotEmpty()) listStack.last().second.add(final)
                    }
                }
                "img" -> {
                    val src = tok.attrs["src"]
                    val alt = tok.attrs["alt"] ?: ""
                    if (!src.isNullOrBlank()) pendingImage = src to alt
                }
                else -> {}
            }

            val img = pendingImage
            if (img != null) {
                pendingImage = null
                val bytes = runCatching { resolveImage?.invoke(img.first) }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    if (inCell) {
                        cellSpans.add(Span("[image]"))
                    } else if (quoteDepth == 0) {
                        flushSpans()
                        blocks.add(DocBlock.ImageBlock(bytes, caption = img.second.takeIf { it.isNotBlank() }, source = img.first))
                    }
                } else if (img.second.isNotBlank() && !inCell && preDepth == 0) {
                    pushSpan(Span("[${img.second}]"))
                }
            }
        }

        if (spans.isNotEmpty()) {
            if (listStack.isNotEmpty()) {
                val final = cleanInline(spans)
                spans.clear()
                if (final.isNotEmpty()) listStack.last().second.add(final)
            } else if (quoteDepth > 0) {
                emitQuoteBreak()
            } else flushSpans()
        }
        if (quoteDepth > 0) {
            emitQuoteBreak()
            blocks.addAll(flows)
            flows.clear()
        }
        if (inTable) flushTable()
        while (listStack.isNotEmpty()) {
            val (ordered, items) = listStack.removeAt(listStack.size - 1)
            if (items.isNotEmpty()) blocks.add(DocBlock.ListBlock(items.toList(), ordered = ordered, depth = listStack.size))
        }
        if (preDepth > 0 && preText.isNotBlank()) {
            val code = preText.toString().replace("\r\n", "\n").trim('\n')
            blocks.add(DocBlock.CodeBlock(code))
        }
        val t = title.toString().trim()
        if (t.isNotEmpty() && blocks.none { it is DocBlock.Heading }) {
            // Only prepend when there is other body text; a lone title would become the whole document.
            if (blocks.isNotEmpty()) blocks.add(0, DocBlock.Heading(1, t))
        }
        return blocks
    }

    fun htmlEscape(s: String): String = buildString(s.length + 16) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }

    // Extracts plain text (used by EPUB fallback and HTML preview).
    fun toPlainText(html: String): String = blocksToPlainText(parse(html))

    fun blocksToPlainText(blocks: List<DocBlock>): String {
        val sb = StringBuilder()
        for (b in blocks) {
            when (b) {
                is DocBlock.Heading -> sb.append(b.text).append("\n\n")
                is DocBlock.Paragraph -> sb.append(b.spans.joinToString("") { it.text }).append("\n\n")
                is DocBlock.ListBlock -> {
                    for (item in b.items) sb.append("• ").append(item.joinToString("") { it.text }).append('\n')
                    sb.append('\n')
                }
                is DocBlock.TableBlock -> {
                    for (row in b.rows) sb.append(row.joinToString(" | ") { it.text }).append('\n')
                    sb.append('\n')
                }
                is DocBlock.CodeBlock -> sb.append(b.text).append("\n\n")
                is DocBlock.Quote -> sb.append(b.spans.joinToString("") { it.text }).append("\n\n")
                is DocBlock.ImageBlock -> if (!b.caption.isNullOrBlank()) sb.append(b.caption).append("\n\n")
                DocBlock.Rule -> sb.append('\n')
                DocBlock.PageBreak -> sb.append('\n')
            }
        }
        return sb.toString().trim()
    }
}
