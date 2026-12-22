package CHAURE.FreePdfTool.tools

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.NodeList
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

internal object Xml {
    fun parse(bytes: ByteArray): Document {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { f.isExpandEntityReferences = false }
        return f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    fun local(n: Node): String = n.localName ?: n.nodeName.substringAfter(':')

    fun children(e: Element, localName: String? = null): List<Element> {
        val out = ArrayList<Element>()
        val list: NodeList = e.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            if (n is Element && (localName == null || local(n) == localName)) out.add(n)
        }
        return out
    }

    fun child(e: Element?, localName: String): Element? {
        if (e == null) return null
        var n: Node? = e.firstChild
        while (n != null) {
            if (n is Element && local(n) == localName) return n
            n = n.nextSibling
        }
        return null
    }

    fun path(e: Element?, vararg names: String): Element? {
        var cur = e
        for (name in names) cur = child(cur, name) ?: return null
        return cur
    }

    fun descendants(e: Node, localName: String): List<Element> {
        val out = ArrayList<Element>()
        fun walk(n: Node) {
            var c = n.firstChild
            while (c != null) {
                if (c is Element) {
                    if (local(c) == localName) out.add(c)
                    walk(c)
                }
                c = c.nextSibling
            }
        }
        walk(e)
        return out
    }

    fun attr(e: Element, name: String): String? {
        if (e.hasAttribute(name)) return e.getAttribute(name)
        val attrs = e.attributes
        for (i in 0 until attrs.length) {
            val a = attrs.item(i)
            if (a.nodeName == name || a.localName == name) return a.nodeValue
        }
        return null
    }

    // Attribute in a foreign namespace, e.g. r:id -> attrNs(e, "...relationships", "id") or attrLocal(e, "id") among r:*.
    fun attrNs(e: Element, nsContains: String, localName: String): String? {
        val attrs = e.attributes
        for (i in 0 until attrs.length) {
            val a = attrs.item(i)
            val ns = a.namespaceURI ?: continue
            if (ns.contains(nsContains) && (a.localName == localName || a.nodeName == "r:$localName")) return a.nodeValue
        }
        return null
    }

    fun text(e: Node?): String {
        if (e == null) return ""
        val sb = StringBuilder()
        fun walk(n: Node) {
            var c = n.firstChild
            while (c != null) {
                when (c.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(c.nodeValue)
                    Node.ELEMENT_NODE -> walk(c)
                }
                c = c.nextSibling
            }
        }
        walk(e)
        return sb.toString()
    }

    fun esc(s: String): String = buildString(s.length + 16) {
        for (c in s) {
            when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c == '\'' -> append("&apos;")
                c == '\t' || c == '\n' || c == '\r' -> append(c)
                c.code < 0x20 -> {}
                else -> append(c)
            }
        }
    }

    fun escAttr(s: String): String = esc(s).replace("\n", " ").replace("\r", " ").replace("\t", " ")
}

internal object Ooxml {
    fun rels(entries: Map<String, ByteArray>, partPath: String): Map<String, String> {
        val dir = partPath.substringBeforeLast('/', "")
        val fileName = partPath.substringAfterLast('/')
        val relPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/$fileName.rels"
        val bytes = entries[relPath] ?: return emptyMap()
        val doc = runCatching { Xml.parse(bytes) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (r in doc.documentElement.let { Xml.children(it, "Relationship") }) {
            val id = r.getAttribute("Id")
            val target = r.getAttribute("Target")
            if (id.isNotEmpty() && target.isNotEmpty()) out[id] = target
        }
        return out
    }

    fun resolve(baseDir: String, target: String): String {
        val t = target.replace('\\', '/')
        if (t.startsWith("/")) return t.trimStart('/')
        val parts = (if (baseDir.isEmpty()) t else "$baseDir/$t").split('/')
        val stack = ArrayList<String>()
        for (p in parts) {
            when (p) {
                "", "." -> {}
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> stack.add(p)
            }
        }
        return stack.joinToString("/")
    }

    fun imageExt(bytes: ByteArray): String = when {
        bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpeg"
        bytes.size >= 4 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() -> "gif"
        bytes.size >= 2 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte() -> "bmp"
        else -> "png"
    }

    fun imageMime(ext: String): String = when (ext) {
        "png" -> "image/png"
        "jpeg", "jpg" -> "image/jpeg"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> "image/png"
    }

    // Pixel dimensions for PNG / JPEG / GIF / BMP without allocating a Bitmap.
    fun imageDimensions(bytes: ByteArray): Pair<Int, Int>? {
        try {
            if (bytes.size >= 24 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) {
                val w = intBE(bytes, 16)
                val h = intBE(bytes, 20)
                if (w > 0 && h > 0) return w to h
            }
            if (bytes.size >= 10 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte()) {
                val w = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
                val h = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
                if (w > 0 && h > 0) return w to h
            }
            if (bytes.size >= 26 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) {
                val w = intLE(bytes, 18)
                val h = kotlin.math.abs(intLE(bytes, 22))
                if (w > 0 && h > 0) return w to h
            }
            if (bytes.size >= 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
                var i = 2
                while (i + 9 < bytes.size) {
                    if (bytes[i] != 0xFF.toByte()) { i++; continue }
                    val marker = bytes[i + 1].toInt() and 0xFF
                    if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) { i += 2; continue }
                    if (marker == 0xD9 || marker == 0xDA) break
                    val len = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
                    if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                        val h = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                        val w = ((bytes[i + 7].toInt() and 0xFF) shl 8) or (bytes[i + 8].toInt() and 0xFF)
                        if (w > 0 && h > 0) return w to h
                    }
                    if (len < 2) break
                    i += 1 + len
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }

    private fun intBE(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun intLE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
}

/* ============================== DOCX ============================== */

object DocxParser {

    fun parse(bytes: ByteArray, includeImages: Boolean = true): List<DocBlock> {
        val entries = ZipUtil.readMap(bytes)
        val docBytes = entries["word/document.xml"] ?: throw java.io.IOException("Not a valid .docx file (word/document.xml missing)")
        val doc = Xml.parse(docBytes)
        val rels = Ooxml.rels(entries, "word/document.xml")
        val styleNames = readStyleNames(entries)
        val numbering = readNumbering(entries)
        val body = Xml.child(doc.documentElement, "body") ?: throw java.io.IOException("DOCX body is missing")
        val blocks = ArrayList<DocBlock>()
        val pendingList = ArrayList<List<Span>>()
        var pendingOrdered = false
        var pendingNumId = ""

        fun flushList() {
            if (pendingList.isNotEmpty()) {
                blocks.add(DocBlock.ListBlock(pendingList.toList(), ordered = pendingOrdered))
                pendingList.clear()
            }
        }

        fun handleParagraph(p: Element) {
            val pPr = Xml.child(p, "pPr")
            val styleId = Xml.path(pPr, "pStyle")?.let { Xml.attr(it, "val") }
            val styleName = styleId?.let { styleNames[it] ?: it }?.lowercase().orEmpty()
            val headingLevel = headingLevelOf(styleName, styleId)
            val numPr = Xml.child(pPr, "numPr")
            val numId = Xml.child(numPr, "numId")?.let { Xml.attr(it, "val") }
            val align = alignOf(Xml.child(pPr, "jc")?.let { Xml.attr(it, "val") })
            val spans = ArrayList<Span>()
            val images = ArrayList<ByteArray>()

            fun readRun(r: Element, link: String?) {
                val rPr = Xml.child(r, "rPr")
                val bold = onOff(Xml.child(rPr, "b"))
                val italic = onOff(Xml.child(rPr, "i"))
                val underline = Xml.child(rPr, "u")?.let { val v = Xml.attr(it, "val"); v == null || v.lowercase() != "none" } ?: false
                val strike = onOff(Xml.child(rPr, "strike"))
                val colorHex = Xml.child(rPr, "color")?.let { Xml.attr(it, "val") }
                val color = colorHex?.let { parseHexColor(it) }
                val sz = Xml.child(rPr, "sz")?.let { Xml.attr(it, "val")?.toFloatOrNull() }
                val sizeScale = if (sz != null && sz > 0) (sz / 2f / 11f).coerceIn(0.55f, 4f) else 1f
                var mono = false
                // rFonts monospace heuristic
                val rf = Xml.child(rPr, "rFonts")
                val fontName = rf?.let { Xml.attr(it, "ascii") ?: Xml.attr(it, "hAnsi") }.orEmpty().lowercase()
                if (fontName.contains("courier") || fontName.contains("consolas") || fontName.contains("mono")) mono = true

                for (c in Xml.children(r)) {
                    when (Xml.local(c)) {
                        "t" -> {
                            val t = c.textContent ?: ""
                            if (t.isNotEmpty()) spans.add(Span(t, bold, italic, mono, underline, strike, color, sizeScale, link))
                        }
                        "tab" -> spans.add(Span(" ", bold, italic, mono, underline, strike, color, sizeScale, link))
                        "br", "cr" -> spans.add(Span("\n", bold, italic, mono, underline, strike, color, sizeScale, link))
                        "noBreakHyphen" -> spans.add(Span("-", bold, italic, mono, underline, strike, color, sizeScale, link))
                        "drawing" -> if (includeImages) {
                            for (blip in Xml.descendants(c, "blip")) {
                                val embed = Xml.attrNs(blip, "relationships", "embed")
                                if (embed != null) {
                                    val target = rels[embed] ?: continue
                                    val path = Ooxml.resolve("word", target)
                                    val data = entries[path]
                                    if (data != null && data.isNotEmpty()) images.add(data)
                                }
                            }
                        }
                        "pict" -> if (includeImages) {
                            for (img in Xml.descendants(c, "imagedata")) {
                                val id = Xml.attrNs(img, "relationships", "id")
                                if (id != null) {
                                    val target = rels[id] ?: continue
                                    val path = Ooxml.resolve("word", target)
                                    val data = entries[path]
                                    if (data != null && data.isNotEmpty()) images.add(data)
                                }
                            }
                        }
                    }
                }
            }

            fun walkInline(e: Element, link: String?) {
                for (c in Xml.children(e)) {
                    when (Xml.local(c)) {
                        "r" -> readRun(c, link)
                        "hyperlink" -> {
                            val id = Xml.attrNs(c, "relationships", "id")
                            val anchor = Xml.attr(c, "anchor")
                            val url = id?.let { rels[it] }?.takeIf { it.startsWith("http", true) || it.startsWith("mailto:", true) || it.startsWith("ftp.", true) }
                                ?: anchor?.takeIf { it.isNotBlank() }?.let { "#$it" }
                            walkInline(c, url ?: link)
                        }
                        "ins", "smartTag", "sdt", "sdtContent", "moveTo", "fldSimple", "customXml", "bdo", "dir" -> walkInline(c, link)
                        "del", "moveFrom", "instrText", "delText" -> {}
                        else -> {
                            if (Xml.child(c, "p") == null) walkInline(c, link)
                        }
                    }
                }
            }
            walkInline(p, null)

            // Trim whitespace around paragraph.
            val trimmed = trimSpans(spans)
            if (trimmed.isNotEmpty()) {
                if (headingLevel > 0) {
                    flushList()
                    val text = trimmed.joinToString("") { it.text }.trim()
                    if (text.isNotEmpty()) blocks.add(DocBlock.Heading(headingLevel, text, align))
                } else if (numId != null && numId != "0") {
                    if (pendingList.isNotEmpty() && numId != pendingNumId) flushList()
                    pendingNumId = numId
                    pendingOrdered = numbering[numId] ?: false
                    pendingList.add(trimmed)
                } else {
                    flushList()
                    blocks.add(DocBlock.Paragraph(trimmed, align))
                }
            }
            for (img in images) {
                flushList()
                blocks.add(DocBlock.ImageBlock(img, source = "docx-media"))
            }
        }

        fun handleTable(tbl: Element) {
            flushList()
            val rows = ArrayList<List<FlowCell>>()
            var headerRow = false
            val trs = Xml.children(tbl, "tr")
            for ((ri, tr) in trs.withIndex()) {
                if (ri == 0) {
                    val trPr = Xml.child(tr, "trPr")
                    if (Xml.child(trPr, "tblHeader") != null) headerRow = true
                }
                val cells = ArrayList<FlowCell>()
                for (tc in Xml.children(tr, "tc")) {
                    val paras = Xml.children(tc, "p")
                    val texts = ArrayList<String>()
                    for (p in paras) {
                        val t = Xml.descendants(p, "t").joinToString("") { it.textContent ?: "" }.trim()
                        if (t.isNotEmpty()) texts.add(t)
                    }
                    val tcPr = Xml.child(tc, "tcPr")
                    val shade = Xml.child(tcPr, "shd")?.let { Xml.attr(it, "fill") }?.let { parseHexColor(it) }
                    if (shade != null && ri == 0) headerRow = true
                    val cellText = texts.joinToString("\n")
                    cells.add(FlowCell(cellText, bold = headerRow && ri == 0, fillArgb = if (ri == 0) shade ?: 0xFFEEF2FF.toInt() else shade))
                }
                rows.add(cells)
            }
            if (rows.isNotEmpty()) blocks.add(DocBlock.TableBlock(rows, headerRow = headerRow || true))
        }

        // Walk body-level elements.
        for (c in Xml.children(body)) {
            when (Xml.local(c)) {
                "p" -> handleParagraph(c)
                "tbl" -> handleTable(c)
                "sdt" -> {
                    val content = Xml.child(c, "sdtContent") ?: continue
                    for (inner in Xml.children(content)) {
                        when (Xml.local(inner)) {
                            "p" -> handleParagraph(inner)
                            "tbl" -> handleTable(inner)
                        }
                    }
                }
                "ins", "customXml" -> {
                    for (inner in Xml.children(c)) {
                        when (Xml.local(inner)) {
                            "p" -> handleParagraph(inner)
                            "tbl" -> handleTable(inner)
                        }
                    }
                }
            }
        }
        flushList()
        return blocks
    }

    private fun parseHexColor(v: String): Int? {
        val s = v.trim().removePrefix("#")
        if (s.length != 6) return null
        val n = s.toIntOrNull(16) ?: return null
        return (0xFF000000.toInt()) or n
    }

    private fun alignOf(v: String?): FlowAlign = when (v?.lowercase()) {
        "center" -> FlowAlign.CENTER
        "right", "end" -> FlowAlign.RIGHT
        "both", "distribute" -> FlowAlign.LEFT
        else -> FlowAlign.LEFT
    }

    private fun onOff(e: Element?): Boolean {
        if (e == null) return false
        val v = Xml.attr(e, "val")?.lowercase()
        return v == null || (v != "0" && v != "false" && v != "off" && v != "none")
    }

    private fun trimSpans(spans: List<Span>): List<Span> {
        if (spans.isEmpty()) return emptyList()
        val out = spans.map { it.copy(text = it.text.replace(Regex("[ \\t\\u00A0]+"), " ").replace("\n ", "\n")) }.filter { it.text.isNotEmpty() }.toMutableList()
        if (out.isEmpty()) return emptyList()
        out[0] = out[0].copy(text = out[0].text.trimStart())
        val li = out.size - 1
        out[li] = out[li].copy(text = out[li].text.trimEnd())
        return out.filter { it.text.isNotEmpty() }
    }

    private fun headingLevelOf(styleName: String, styleId: String?): Int {
        val s = styleName.lowercase().trim()
        val id = styleId?.lowercase()?.trim().orEmpty()
        if (s == "title" || id == "title") return 1
        if (s == "subtitle" || id == "subtitle") return 2
        val m = Regex("^(?:heading|heading\\s*|h)([1-6])$").find(s) ?: Regex("^heading\\s*([1-6])$").find(s) ?: Regex("^heading([1-6])$").find(id)
        if (m != null) return m.groupValues[1].toInt()
        val digits = Regex("heading\\s*([1-6])").find(s)?.groupValues?.get(1)
        if (digits != null) return digits.toInt()
        return 0
    }

    private fun readStyleNames(entries: Map<String, ByteArray>): Map<String, String> {
        val bytes = entries["word/styles.xml"] ?: return emptyMap()
        val doc = runCatching { Xml.parse(bytes) }.getOrNull() ?: return emptyMap()
        val out = HashMap<String, String>()
        for (st in Xml.descendants(doc.documentElement, "style")) {
            val id = Xml.attr(st, "styleId") ?: continue
            val name = Xml.child(st, "name")?.let { Xml.attr(it, "val") } ?: continue
            out[id] = name
        }
        return out
    }

    private fun readNumbering(entries: Map<String, ByteArray>): Map<String, Boolean> {
        val bytes = entries["word/numbering.xml"] ?: return emptyMap()
        val doc = runCatching { Xml.parse(bytes) }.getOrNull() ?: return emptyMap()
        val abstractOrdered = HashMap<String, Boolean>()
        for (an in Xml.children(doc.documentElement, "abstractNum")) {
            val id = Xml.attr(an, "abstractNumId") ?: continue
            val fmt = Xml.descendants(an, "numFmt").firstOrNull()?.let { Xml.attr(it, "val") }
            abstractOrdered[id] = fmt != null && fmt != "bullet" && fmt != "none"
        }
        val out = HashMap<String, Boolean>()
        for (num in Xml.children(doc.documentElement, "num")) {
            val numId = Xml.attr(num, "numId") ?: continue
            val absId = Xml.child(num, "abstractNumId")?.let { Xml.attr(it, "val") } ?: continue
            out[numId] = abstractOrdered[absId] ?: false
        }
        return out
    }

    // Fast plain-text extraction across all parts (used for zip text search fallback).
    fun plainText(bytes: ByteArray): String {
        val entries = ZipUtil.readMap(bytes)
        val docBytes = entries["word/document.xml"] ?: return ""
        val doc = Xml.parse(docBytes)
        val body = Xml.child(doc.documentElement, "body") ?: return ""
        val sb = StringBuilder()
        for (p in Xml.descendants(body, "p")) {
            val t = Xml.descendants(p, "t").joinToString("") { it.textContent ?: "" }
            if (t.isNotBlank()) sb.append(t.trim()).append('\n')
        }
        return sb.toString()
    }
}

object DocxWriter {

    fun write(title: String, author: String, blocks: List<DocBlock>): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        val rels = ArrayList<String>()
        var rid = 1
        val media = LinkedHashMap<String, String>() // rId -> media path in zip
        fun addRel(type: String, target: String, external: Boolean = false): String {
            val id = "rId${rid++}"
            rels.add("""<Relationship Id="$id" Type="$type" Target="${Xml.escAttr(target)}"${if (external) " TargetMode=\"External\"" else ""}/>""")
            return id
        }

        val body = StringBuilder()
        fun runXml(sp: Span, forceMono: Boolean = false): String {
            val sb = StringBuilder()
            sb.append("<w:r><w:rPr>")
            val font = if (sp.mono || forceMono) "Courier New" else "Calibri"
            sb.append("""<w:rFonts w:ascii="${Xml.escAttr(font)}" w:hAnsi="${Xml.escAttr(font)}" w:cs="${Xml.escAttr(font)}"/>""")
            if (sp.bold) sb.append("<w:b/>")
            if (sp.italic) sb.append("<w:i/>")
            if (sp.underline) sb.append("""<w:u w:val="single"/>""")
            if (sp.strike) sb.append("<w:strike/>")
            if (sp.colorArgb != null) sb.append("""<w:color w:val="${String.format("%06X", sp.colorArgb and 0xFFFFFF)}"/>""")
            if (sp.sizeScale != 1f) {
                val hp = Math.round(22f * sp.sizeScale).coerceIn(8, 200)
                sb.append("""<w:sz w:val="$hp"/><w:szCs w:val="$hp"/>""")
            }
            sb.append("</w:rPr>")
            val parts = sp.text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            for ((i, part) in parts.withIndex()) {
                if (i > 0) sb.append("<w:br/>")
                var remaining = part
                while (remaining.isNotEmpty()) {
                    val tab = remaining.indexOf('\t')
                    val chunk = if (tab >= 0) remaining.substring(0, tab) else remaining
                    if (chunk.isNotEmpty()) sb.append("""<w:t xml:space="preserve">${Xml.esc(chunk)}</w:t>""")
                    if (tab >= 0) {
                        sb.append("<w:tab/>")
                        remaining = remaining.substring(tab + 1)
                    } else remaining = ""
                }
            }
            sb.append("</w:r>")
            return sb.toString()
        }

        fun runsXml(spans: List<Span>): String {
            val sb = StringBuilder()
            for (sp in spans) {
                if (!sp.linkUrl.isNullOrBlank() && (sp.linkUrl.startsWith("http", true) || sp.linkUrl.startsWith("mailto:", true))) {
                    val id = addRel("http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink", sp.linkUrl, external = true)
                    sb.append("""<w:hyperlink r:id="$id" w:history="1">""").append(runXml(sp.copy(linkUrl = null))).append("</w:hyperlink>")
                } else sb.append(runXml(sp))
            }
            return sb.toString()
        }

        fun jcXml(align: FlowAlign): String = when (align) {
            FlowAlign.CENTER -> """<w:jc w:val="center"/>"""
            FlowAlign.RIGHT -> """<w:jc w:val="right"/>"""
            FlowAlign.LEFT -> ""
        }

        var imageCounter = 0
        var firstHeading = true
        // Real Word lists: each list block gets a numId referencing a shared
        // bullet (abstract 0) or decimal (abstract 1) definition.
        var listCount = 0
        val numDefs = StringBuilder()
        for (block in blocks) {
            when (block) {
                is DocBlock.Heading -> {
                    val lvl = block.level.coerceIn(1, 6)
                    val pPr = """<w:pPr><w:pStyle w:val="Heading$lvl"/>${jcXml(block.align)}</w:pPr>"""
                    val run = runXml(Span(block.text, bold = true, sizeScale = when (lvl) { 1 -> 1.8f; 2 -> 1.45f; 3 -> 1.25f; 4 -> 1.12f; else -> 1f }))
                    body.append("<w:p>$pPr$run</w:p>")
                    firstHeading = false
                }
                is DocBlock.Paragraph -> {
                    if (block.spans.all { it.text.isBlank() }) {
                        body.append("<w:p/>")
                    } else {
                        body.append("<w:p><w:pPr>${jcXml(block.align)}</w:pPr>${runsXml(block.spans)}</w:p>")
                    }
                }
                is DocBlock.ListBlock -> {
                    listCount++
                    val numId = listCount
                    numDefs.append("""<w:num w:numId="$numId"><w:abstractNumId w:val="${if (block.ordered) 1 else 0}"/>""")
                    if (block.ordered && block.start != 1) {
                        numDefs.append("""<w:lvlOverride w:ilvl="0"><w:startOverride w:val="${block.start}"/></w:lvlOverride>""")
                    }
                    numDefs.append("</w:num>")
                    val indent = 720 + block.depth * 360
                    for (item in block.items) {
                        body.append("""<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="$numId"/></w:numPr><w:ind w:left="$indent" w:hanging="360"/>${jcXml(FlowAlign.LEFT)}</w:pPr>""")
                        body.append(runsXml(item))
                        body.append("</w:p>")
                    }
                }
                is DocBlock.TableBlock -> {
                    if (block.rows.isEmpty()) continue
                    val cols = block.rows.maxOf { it.size }.coerceAtLeast(1)
                    val total = 9000
                    val colW = total / cols
                    body.append("<w:tbl><w:tblPr><w:tblW w:w=\"$total\" w:type=\"dxa\"/><w:tblBorders>")
                    for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
                        body.append("""<w:$side w:val="single" w:sz="4" w:space="0" w:color="D1D5DB"/>""")
                    }
                    body.append("</w:tblBorders></w:tblPr><w:tblGrid>")
                    repeat(cols) { body.append("""<w:gridCol w:w="$colW"/>""") }
                    body.append("</w:tblGrid>")
                    for ((ri, row) in block.rows.withIndex()) {
                        val isHeader = block.headerRow && ri == 0
                        body.append("<w:tr>")
                        if (isHeader) body.append("<w:trPr><w:tblHeader/></w:trPr>")
                        for (c in 0 until cols) {
                            val cell = row.getOrNull(c)
                            val fill = cell?.fillArgb ?: if (isHeader) 0xFFEEF2FF.toInt() else null
                            body.append("<w:tc><w:tcPr>")
                            body.append("""<w:tcW w:w="$colW" w:type="dxa"/>""")
                            if (fill != null) body.append("""<w:shd w:val="clear" w:color="auto" w:fill="${String.format("%06X", fill and 0xFFFFFF)}"/>""")
                            body.append("</w:tcPr>")
                            val text = (cell?.text ?: "").replace("\r\n", "\n").replace('\r', '\n')
                            for ((li, line) in text.split('\n').withIndex()) {
                                val jc = when (cell?.align) {
                                    FlowAlign.CENTER -> """<w:jc w:val="center"/>"""
                                    FlowAlign.RIGHT -> """<w:jc w:val="right"/>"""
                                    else -> ""
                                }
                                val run = if (line.isEmpty()) "" else runXml(Span(line, bold = (cell?.bold ?: false) || isHeader, italic = cell?.italic ?: false, mono = cell?.mono ?: false, sizeScale = 0.86f))
                                body.append("<w:p><w:pPr>$jc</w:pPr>$run</w:p>")
                            }
                            body.append("</w:tc>")
                        }
                        body.append("</w:tr>")
                    }
                    body.append("</w:tbl>")
                    body.append("<w:p/>")
                }
                is DocBlock.ImageBlock -> {
                    val dims = Ooxml.imageDimensions(block.bytes) ?: (800 to 600)
                    val ext = Ooxml.imageExt(block.bytes)
                    imageCounter++
                    val mediaPath = "media/image$imageCounter.$ext"
                    val relId = addRel("http://schemas.openxmlformats.org/officeDocument/2006/relationships/image", mediaPath)
                    media[mediaPath] = relId
                    entries["word/$mediaPath"] = block.bytes
                    val maxW = 5029200L // 5.5 in
                    val maxH = 6858000L // 7.5 in
                    var cx = maxW
                    var cy = (cx * dims.second / dims.first.toDouble()).toLong()
                    if (cy > maxH) {
                        cy = maxH
                        cx = (cy * dims.first / dims.second.toDouble()).toLong()
                    }
                    val picId = 100 + imageCounter
                    body.append("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing>")
                    body.append("""<wp:inline distT="0" distB="0" distL="0" distR="0" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing">""")
                    body.append("""<wp:extent cx="$cx" cy="$cy"/><wp:docPr id="$picId" name="Picture $imageCounter"/>""")
                    body.append("""<wp:cNvGraphicFramePr><a:graphicFrameLocks xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" noChangeAspect="1"/></wp:cNvGraphicFramePr>""")
                    body.append("""<a:graphic xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">""")
                    body.append("""<pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:nvPicPr><pic:cNvPr id="$picId" name="image$imageCounter.$ext"/><pic:cNvPicPr/></pic:nvPicPr>""")
                    body.append("""<pic:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>""")
                    body.append("""<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>""")
                    body.append("</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
                    if (!block.caption.isNullOrBlank()) {
                        body.append("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>").append(runXml(Span(block.caption, italic = true, colorArgb = 0xFF6B7280.toInt()))).append("</w:p>")
                    }
                }
                is DocBlock.CodeBlock -> {
                    for (line in block.text.replace("\r\n", "\n").split('\n')) {
                        body.append("""<w:p><w:pPr><w:shd w:val="clear" w:color="auto" w:fill="F1F5F9"/></w:pPr>""")
                        body.append(runXml(Span(line, mono = true), forceMono = true))
                        body.append("</w:p>")
                    }
                }
                is DocBlock.Quote -> {
                    body.append("""<w:p><w:pPr><w:ind w:left="480"/><w:pBdr><w:left w:val="single" w:sz="18" w:space="8" w:color="6366F1"/></w:pBdr></w:pPr>""")
                    body.append(runsXml(block.spans.map { it.copy(italic = true, colorArgb = it.colorArgb ?: 0xFF374151.toInt()) }))
                    body.append("</w:p>")
                }
                DocBlock.Rule -> body.append("""<w:p><w:pPr><w:pBdr><w:bottom w:val="single" w:sz="6" w:space="1" w:color="D1D5DB"/></w:pBdr></w:pPr></w:p>""")
                DocBlock.PageBreak -> body.append("""<w:p><w:r><w:br w:type="page"/></w:r></w:p>""")
            }
        }
        if (body.isEmpty()) body.append("<w:p/>")

        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>"""

        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="en-US"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>""" +
            (1..6).joinToString("") { lvl ->
                val size = when (lvl) { 1 -> 36; 2 -> 30; 3 -> 26; 4 -> 24; 5 -> 22; else -> 22 }
                val color = when (lvl) { 1 -> "111827"; 2 -> "1F2937"; else -> "374151" }
                """<w:style w:type="paragraph" w:styleId="Heading$lvl"><w:name w:val="heading $lvl"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:keepLines/><w:spacing w:before="${if (lvl <= 2) 280 else 200}" w:after="120"/><w:outlineLvl w:val="${lvl - 1}"/></w:pPr><w:rPr><w:b/><w:color w:val="$color"/><w:sz w:val="$size"/><w:szCs w:val="$size"/></w:rPr></w:style>"""
            } +
            """<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style></w:styles>"""

        val hasImages = media.isNotEmpty()
        val docContentTypes = StringBuilder()
        if (hasImages) {
            if (media.keys.any { it.endsWith(".png") }) docContentTypes.append("""<Default Extension="png" ContentType="image/png"/>""")
            if (media.keys.any { it.endsWith(".jpeg") || it.endsWith(".jpg") }) docContentTypes.append("""<Default Extension="jpeg" ContentType="image/jpeg"/><Default Extension="jpg" ContentType="image/jpeg"/>""")
            if (media.keys.any { it.endsWith(".gif") }) docContentTypes.append("""<Default Extension="gif" ContentType="image/gif"/>""")
            if (media.keys.any { it.endsWith(".bmp") }) docContentTypes.append("""<Default Extension="bmp" ContentType="image/bmp"/>""")
        }
        val numberingXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="hybridMultilevel"/><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="bullet"/><w:lvlText w:val="•"/><w:lvlJc w:val="left"/><w:pPr><w:tabs><w:tab w:val="num" w:pos="720"/></w:tabs><w:ind w:left="720" w:hanging="360"/></w:pPr><w:rPr><w:rFonts w:ascii="Symbol" w:hAnsi="Symbol" w:hint="default"/></w:rPr></w:lvl></w:abstractNum><w:abstractNum w:abstractNumId="1"><w:multiLevelType w:val="hybridMultilevel"/><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/><w:lvlJc w:val="left"/><w:pPr><w:tabs><w:tab w:val="num" w:pos="720"/></w:tabs><w:ind w:left="720" w:hanging="360"/></w:pPr></w:lvl></w:abstractNum>$numDefs</w:numbering>"""
        val numberingCt = if (listCount > 0) """<Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/>""" else ""
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>$docContentTypes<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>$numberingCt<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>"""
        val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
        val core = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:title>${Xml.esc(title)}</dc:title><dc:creator>${Xml.esc(author.ifBlank { "FreePdfTool" })}</dc:creator><dcterms:created xsi:type="dcterms:W3CDTF">$now</dcterms:created><dcterms:modified xsi:type="dcterms:W3CDTF">$now</dcterms:modified></cp:coreProperties>"""

        val numberingRel = if (listCount > 0) """<Relationship Id="rIdNumbering" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>""" else ""
        val docRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>$numberingRel${rels.joinToString("")}</Relationships>"""

        val out = ArrayList<Pair<String, ByteArray>>()
        out.add("[Content_Types].xml" to contentTypes.toByteArray(Charsets.UTF_8))
        out.add("_rels/.rels" to rootRels.toByteArray(Charsets.UTF_8))
        out.add("docProps/core.xml" to core.toByteArray(Charsets.UTF_8))
        out.add("word/document.xml" to documentXml.toByteArray(Charsets.UTF_8))
        out.add("word/styles.xml" to styles.toByteArray(Charsets.UTF_8))
        if (listCount > 0) out.add("word/numbering.xml" to numberingXml.toByteArray(Charsets.UTF_8))
        out.add("word/_rels/document.xml.rels" to docRels.toByteArray(Charsets.UTF_8))
        for ((path, _) in media) {
            entries[path]?.let { out.add("word/$path" to it) }
        }
        return ZipUtil.write(out)
    }
}
