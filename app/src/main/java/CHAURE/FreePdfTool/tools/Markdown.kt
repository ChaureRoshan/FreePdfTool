package CHAURE.FreePdfTool.tools

// Offline Markdown -> rich blocks parser. Supports ATX headings, setext
// headings, fenced code, block quotes, horizontal rules, bullet/ordered lists
// (with nesting), pipe tables, paragraphs and the common inline styles.
object MarkdownParser {

    private val hrRegex = Regex("^ {0,3}([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")
    private val headingRegex = Regex("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?(?:[ \\t]+#+)?[ \\t]*$")
    private val listRegex = Regex("^(\\s*)([-*+]|(\\d+)[.)])[ \\t]+(.*)$")
    private val tableSepRegex = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

    fun parse(input: String): List<DocBlock> {
        val lines = input.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = ArrayList<DocBlock>()
        var i = 0

        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trimEnd()
            val trimmed = line.trimStart()
            val indent = line.length - trimmed.length

            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // Fenced code
            if (indent <= 3 && (trimmed.startsWith("```") || trimmed.startsWith("~~~"))) {
                val fence = if (trimmed.startsWith("```")) "```" else "~~~"
                val lang = trimmed.removePrefix(fence).trim()
                val body = StringBuilder()
                i++
                while (i < lines.size && !(lines[i].trimStart().startsWith(fence) && lines[i].trim().all { it == fence[0] })) {
                    body.append(lines[i]).append('\n')
                    i++
                }
                if (i < lines.size) i++
                blocks.add(DocBlock.CodeBlock(body.toString().trimEnd('\n'), lang))
                continue
            }

            // ATX heading
            val hm = headingRegex.matchEntire(line)
            if (hm != null) {
                val level = hm.groupValues[1].length
                val text = hm.groupValues[2].trim()
                if (text.isNotEmpty()) blocks.add(DocBlock.Heading(level, text))
                i++
                continue
            }

            // Horizontal rule (must come before list check because "---" and "* * *")
            if (hrRegex.matches(line)) {
                blocks.add(DocBlock.Rule)
                i++
                continue
            }

            // Setext heading: a text line followed by === or ---
            if (i + 1 < lines.size) {
                val under = lines[i + 1].trim()
                if (trimmed.isNotEmpty() && under.isNotEmpty() && under.all { it == '=' } && under.length >= 2 && indent <= 3) {
                    blocks.add(DocBlock.Heading(1, trimmed))
                    i += 2
                    continue
                }
                if (trimmed.isNotEmpty() && under.isNotEmpty() && under.all { it == '-' } && under.length >= 2 && indent <= 3 && !listRegex.matches(line)) {
                    blocks.add(DocBlock.Heading(2, trimmed))
                    i += 2
                    continue
                }
            }

            // Table
            if (line.contains('|') && i + 1 < lines.size && tableSepRegex.matches(lines[i + 1]) && lines[i + 1].contains('-')) {
                val header = splitTableRow(line)
                val aligns = splitTableRow(lines[i + 1]).map { cell ->
                    val c = cell.trim()
                    when {
                        c.startsWith(":") && c.endsWith(":") -> FlowAlign.CENTER
                        c.endsWith(":") -> FlowAlign.RIGHT
                        else -> FlowAlign.LEFT
                    }
                }
                val rows = ArrayList<List<FlowCell>>()
                rows.add(header.mapIndexed { idx, h -> FlowCell(h, bold = true, align = aligns.getOrElse(idx) { FlowAlign.LEFT }) })
                i += 2
                while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank() && !lines[i].trimStart().startsWith("```")) {
                    val cells = splitTableRow(lines[i])
                    if (cells.size == 1 && cells[0].isBlank()) break
                    rows.add(cells.mapIndexed { idx, c -> FlowCell(c, align = aligns.getOrElse(idx) { FlowAlign.LEFT }) })
                    i++
                }
                val cols = rows.maxOf { it.size }
                if (cols > 0) {
                    blocks.add(DocBlock.TableBlock(rows.map { r -> List(cols) { c -> r.getOrElse(c) { FlowCell("") } } }))
                }
                continue
            }

            // Blockquote
            if (trimmed.startsWith(">")) {
                val buf = StringBuilder()
                while (i < lines.size) {
                    val t = lines[i].trimStart()
                    if (t.startsWith(">")) {
                        buf.append(t.removePrefix(">").removePrefix(" ")).append('\n')
                        i++
                    } else if (t.isBlank()) {
                        // blank line: allow quote to continue only if next starts with '>'
                        if (i + 1 < lines.size && lines[i + 1].trimStart().startsWith(">")) {
                            buf.append('\n')
                            i++
                        } else break
                    } else break
                }
                for (part in buf.toString().split(Regex("\\n\\s*\\n")).map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }) {
                    blocks.add(DocBlock.Quote(parseInline(part)))
                }
                continue
            }

            // Lists
            if (listRegex.matches(line)) {
                data class Item(val spans: List<Span>, val depth: Int, val ordered: Boolean = false, val start: Int = 1)
                val items = ArrayList<Item>()
                // Collect the whole list region (items + indented continuations + blank lines between items).
                while (i < lines.size) {
                    val l = lines[i]
                    val m = listRegex.matchEntire(l.trimEnd())
                    if (m != null && !hrRegex.matches(l)) {
                        val ind = m.groupValues[1].replace("\t", "    ").length
                        val marker = m.groupValues[2]
                        val depth = (ind / 2).coerceAtMost(4)
                        val isOrd = m.groupValues[3].isNotEmpty()
                        val text = m.groupValues[4]
                        val itemStart = if (isOrd) m.groupValues[3].toIntOrNull() ?: 1 else 1
                        items.add(Item(parseInline(text.trim()), depth, isOrd, itemStart))
                        i++
                    } else if (l.isBlank()) {
                        // Peek: if the next non-empty line continues the list, consume blank.
                        var j = i + 1
                        while (j < lines.size && lines[j].isBlank()) j++
                        if (j < lines.size && (listRegex.matches(lines[j].trimEnd()) || (lines[j].startsWith("  ") || lines[j].startsWith("\t")) && !hrRegex.matches(lines[j]))) {
                            i++
                        } else break
                    } else if ((l.startsWith("  ") || l.startsWith("\t")) && items.isNotEmpty()) {
                        // Continuation line for previous item.
                        val prev = items.removeAt(items.size - 1)
                        val extra = parseInline(l.trim())
                        items.add(Item(prev.spans + listOf(Span(" ")) + extra, prev.depth, prev.ordered, prev.start))
                        i++
                    } else break
                }
                // Flush groups by (depth, ordered-ness) so an ordered list that
                // directly follows a bullet list stays a separate numbered list.
                var idx = 0
                while (idx < items.size) {
                    val depth = items[idx].depth
                    val groupOrdered = items[idx].ordered
                    val groupStart = items[idx].start
                    val group = ArrayList<List<Span>>()
                    while (idx < items.size && items[idx].depth == depth && items[idx].ordered == groupOrdered) {
                        group.add(items[idx].spans)
                        idx++
                    }
                    blocks.add(DocBlock.ListBlock(group, ordered = groupOrdered && depth == 0, start = groupStart, depth = depth))
                }
                continue
            }

            // Paragraph: gather until blank or another block starter.
            val para = StringBuilder()
            while (i < lines.size) {
                val l = lines[i]
                val t = l.trim()
                if (t.isEmpty()) break
                if (para.isNotEmpty()) {
                    if (headingRegex.matches(l.trimEnd()) || hrRegex.matches(l.trimEnd()) || listRegex.matches(l.trimEnd())) break
                    if (t.startsWith("```") || t.startsWith("~~~") || t.startsWith(">")) break
                    if (l.contains('|') && i + 1 < lines.size && tableSepRegex.matches(lines[i + 1]) && lines[i + 1].contains('-')) break
                    if (i + 1 < lines.size) {
                        val under = lines[i + 1].trim()
                        if (under.length >= 2 && (under.all { it == '=' } || under.all { it == '-' })) break
                    }
                }
                if (para.isNotEmpty()) para.append(' ')
                para.append(t)
                i++
            }
            val text = para.toString().trim()
            if (text.isNotEmpty()) blocks.add(DocBlock.Paragraph(parseInline(text)))
        }
        return blocks
    }

    private fun splitTableRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
        val cells = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        var inCode = false
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] == '|') {
                cur.append('|')
                i += 2
                continue
            }
            if (c == '`') inCode = !inCode
            if (c == '|' && !inCode) {
                cells.add(cur.toString().trim())
                cur.setLength(0)
            } else if (c == '<' && s.regionMatches(i, "<br>", 0, 4, ignoreCase = true)) {
                cur.append(' ')
                i += 4
                continue
            } else if (c == '<' && s.regionMatches(i, "<br/>", 0, 5, ignoreCase = true)) {
                cur.append(' ')
                i += 5
                continue
            } else cur.append(c)
            i++
        }
        cells.add(cur.toString().trim())
        return cells
    }

    // Inline styles: **bold**, *italic*, ~~strike~~, `code`, [text](url).
    fun parseInline(input: String): List<Span> {
        val out = ArrayList<Span>()
        val text = StringBuilder()
        fun flush() {
            if (text.isNotEmpty()) {
                out.add(Span(text.toString()))
                text.setLength(0)
            }
        }
        var i = 0
        val s = input
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] in "\\`*_{}[]()#+-.!~|>") {
                text.append(s[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                var ticks = 0
                while (i + ticks < s.length && s[i + ticks] == '`') ticks++
                val close = s.indexOf("`".repeat(ticks), i + ticks)
                if (close > i) {
                    flush()
                    out.add(Span(s.substring(i + ticks, close), mono = true))
                    i = close + ticks
                    continue
                }
            }
            if (c == '[' || (c == '!' && i + 1 < s.length && s[i + 1] == '[')) {
                val isImage = c == '!'
                val open = if (isImage) i + 1 else i
                val close = findUnescaped(s, ']', open + 1)
                if (close > 0 && close + 1 < s.length && s[close + 1] == '(') {
                    val end = findClosingParen(s, close + 2)
                    if (end > 0) {
                        val label = s.substring(open + 1, close)
                        val url = s.substring(close + 2, end).trim().split(Regex("\\s+")).firstOrNull().orEmpty()
                        flush()
                        if (isImage) {
                            if (label.isNotBlank()) out.add(Span(label))
                        } else {
                            val inner = parseInline(label)
                            if (inner.isEmpty()) out.add(Span(url, linkUrl = url.ifBlank { null }))
                            else out.addAll(inner.map { it.copy(linkUrl = url.ifBlank { null }) })
                        }
                        i = end + 1
                        continue
                    }
                }
            }
            if (s.startsWith("**", i) || s.startsWith("__", i)) {
                val marker = s.substring(i, i + 2)
                val close = s.indexOf(marker, i + 2)
                if (close > i + 2) {
                    flush()
                    val inner = s.substring(i + 2, close)
                    out.addAll(parseInline(inner).map { it.copy(bold = true) })
                    i = close + 2
                    continue
                }
            }
            if (s.startsWith("~~", i)) {
                val close = s.indexOf("~~", i + 2)
                if (close > i + 2) {
                    flush()
                    out.addAll(parseInline(s.substring(i + 2, close)).map { it.copy(strike = true) })
                    i = close + 2
                    continue
                }
            }
            if ((c == '*' || c == '_') && i + 1 < s.length && !s[i + 1].isWhitespace()) {
                // find closing single marker, not part of double marker and not surrounded oddly
                var j = i + 1
                var close = -1
                while (j < s.length) {
                    if (s[j] == c) {
                        if (j + 1 < s.length && s[j + 1] == c) {
                            j += 2
                            continue
                        }
                        close = j
                        break
                    }
                    j++
                }
                if (close > i + 1 && !s[close - 1].isWhitespace()) {
                    // Underscore inside words (snake_case) should not italicize.
                    val intraword = c == '_' && i > 0 && s[i - 1].isLetterOrDigit() && close + 1 < s.length && s[close + 1].isLetterOrDigit()
                    if (!intraword) {
                        flush()
                        out.addAll(parseInline(s.substring(i + 1, close)).map { it.copy(italic = true) })
                        i = close + 1
                        continue
                    }
                }
            }
            text.append(c)
            i++
        }
        flush()
        return out
    }

    private fun findUnescaped(s: String, ch: Char, from: Int): Int {
        var i = from
        var depth = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '[') depth++
            else if (c == ']') {
                if (depth == 0) return i
                depth--
            }
            i++
        }
        return -1
    }

    private fun findClosingParen(s: String, from: Int): Int {
        var depth = 1
        var i = from
        while (i < s.length) {
            val c = s[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '(') depth++
            else if (c == ')') {
                depth--
                if (depth == 0) return i
            }
            i++
        }
        return -1
    }
}
