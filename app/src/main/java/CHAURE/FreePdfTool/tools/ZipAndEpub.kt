package CHAURE.FreePdfTool.tools

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// Zip helpers with per-entry / total size limits (zip-bomb guard).
object ZipUtil {
    class Entry(val name: String, val bytes: ByteArray)

    const val DEFAULT_MAX_ENTRY = 96 * 1024 * 1024
    const val DEFAULT_MAX_TOTAL = 256 * 1024 * 1024

    fun read(bytes: ByteArray, maxEntries: Int = 8000, maxEntry: Int = DEFAULT_MAX_ENTRY, maxTotal: Int = DEFAULT_MAX_TOTAL): List<Entry> {
        val out = ArrayList<Entry>()
        var total = 0L
        ZipInputStream(bytes.inputStream()).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (e.isDirectory) { zis.closeEntry(); continue }
                if (out.size >= maxEntries) throw IOException("Archive has too many entries")
                val buf = ByteArrayOutputStream()
                val tmp = ByteArray(64 * 1024)
                var entrySize = 0
                while (true) {
                    val n = zis.read(tmp)
                    if (n < 0) break
                    entrySize += n
                    total += n
                    if (entrySize > maxEntry || total > maxTotal) throw IOException("Archive entry '${e.name}' is too large (compressed bomb protection)")
                    buf.write(tmp, 0, n)
                }
                out.add(Entry(e.name, buf.toByteArray()))
                zis.closeEntry()
            }
        }
        return out
    }

    fun readMap(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        for (e in read(bytes)) {
            val norm = e.name.replace('\\', '/').trimStart('/')
            if (norm.isNotEmpty()) out[norm] = e.bytes
        }
        return out
    }

    fun write(entries: List<Pair<String, ByteArray>>, stored: Set<String> = emptySet()): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, data) in entries) {
                val ze = ZipEntry(name)
                if (name in stored) {
                    ze.method = ZipEntry.STORED
                    ze.size = data.size.toLong()
                    ze.compressedSize = data.size.toLong()
                    ze.crc = CRC32().apply { update(data) }.value
                } else {
                    ze.method = ZipEntry.DEFLATED
                }
                zos.putNextEntry(ze)
                zos.write(data)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    fun readSingle(bytes: ByteArray, name: String): ByteArray? {
        ZipInputStream(bytes.inputStream()).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (!e.isDirectory && e.name.replace('\\', '/') == name) {
                    return readLimited(zis, DEFAULT_MAX_ENTRY)
                }
                zis.closeEntry()
            }
        }
        return null
    }

    private fun readLimited(zis: ZipInputStream, limit: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        val tmp = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val n = zis.read(tmp)
            if (n < 0) break
            total += n
            if (total > limit) throw IOException("Archive entry is too large")
            bos.write(tmp, 0, n)
        }
        return bos.toByteArray()
    }
}

// RFC 4180 CSV parser with delimiter auto-detection.
object CsvParser {

    fun detectDelimiter(text: String): Char {
        val sample = text.lineSequence().take(12).joinToString("\n")
        val candidates = charArrayOf(',', ';', '\t', '|')
        return candidates.maxByOrNull { c -> sample.count { it == c } } ?: ','
    }

    fun parse(text: String, delimiter: Char? = null): List<List<String>> {
        val src = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val d = delimiter ?: detectDelimiter(src)
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var i = 0
        var inQuotes = false
        var rowHadContent = false
        while (i < src.length) {
            val c = src[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < src.length && src[i + 1] == '"') {
                        cell.append('"')
                        i += 2
                        continue
                    }
                    inQuotes = false
                } else cell.append(c)
                i++
                continue
            }
            when {
                c == '"' && cell.isEmpty() -> {
                    inQuotes = true
                    rowHadContent = true
                }
                c == d -> {
                    row.add(cell.toString().trim())
                    cell.setLength(0)
                    rowHadContent = true
                }
                c == '\n' -> {
                    row.add(cell.toString().trim())
                    cell.setLength(0)
                    if (rowHadContent || row.any { it.isNotEmpty() }) rows.add(row)
                    row = ArrayList()
                    rowHadContent = false
                }
                else -> {
                    cell.append(c)
                    if (!c.isWhitespace()) rowHadContent = true
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString().trim())
            if (row.any { it.isNotEmpty() }) rows.add(row)
        }
        rows.removeAll { r -> r.all { it.isBlank() } }
        return rows
    }

    fun looksLikeHeader(row: List<String>): Boolean {
        if (row.isEmpty()) return false
        val nonEmpty = row.filter { it.isNotBlank() }
        if (nonEmpty.isEmpty()) return false
        val numeric = nonEmpty.count { it.replace(",", "").toDoubleOrNull() != null }
        return numeric <= nonEmpty.size / 3
    }

    fun toBlocks(rows: List<List<String>>, title: String = ""): List<DocBlock> {
        if (rows.isEmpty()) return listOf(DocBlock.Paragraph("The CSV file is empty."))
        val cols = rows.maxOf { it.size }
        if (cols == 0) return listOf(DocBlock.Paragraph("The CSV file is empty."))
        val header = looksLikeHeader(rows.first()) && rows.size > 1
        val normalized = rows.map { r -> List(cols) { i -> FlowCell(r.getOrElse(i) { "" }) } }
        val blocks = ArrayList<DocBlock>()
        val intro = ArrayList<DocBlock>()
        intro.add(DocBlock.Paragraph("${rows.size} row(s), $cols column(s)", align = FlowAlign.LEFT))
        intro.add(DocBlock.TableBlock(normalized, headerRow = header, fontSize = if (cols > 9) 7.2f else if (cols > 6) 8.2f else 9f))
        return blocks + intro
    }
}

/* ============================== EPUB ============================== */

object EpubParser {

    fun parse(bytes: ByteArray): StyledDoc {
        val entries = ZipUtil.readMap(bytes)
        val container = entries["META-INF/container.xml"]?.toString(Charsets.UTF_8)
            ?: throw IOException("Not a valid EPUB: META-INF/container.xml is missing")
        val rootPath = Regex("<rootfile[^>]*full-path\\s*=\\s*[\"']([^\"']+)[\"']").find(container)?.groupValues?.get(1)
            ?: throw IOException("Not a valid EPUB: no rootfile declared")
        val opf = entries[rootPath]?.toString(Charsets.UTF_8) ?: throw IOException("EPUB package document is missing ($rootPath)")
        val opfDir = rootPath.substringBeforeLast('/', "")

        fun resolve(baseDir: String, href: String): String {
            val cleanHref = href.substringBefore('#').replace('\\', '/')
            val decoded = runCatching { java.net.URLDecoder.decode(cleanHref, "UTF-8") }.getOrDefault(cleanHref)
            val parts = (if (baseDir.isEmpty()) decoded else "$baseDir/$decoded").split('/')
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

        val title = Regex("<dc:title[^>]*>(.*?)</dc:title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(opf)?.groupValues?.get(1)?.let { HtmlBlocks.parse("<p>$it</p>").let { b -> (b.firstOrNull() as? DocBlock.Paragraph)?.spans?.joinToString("") { s -> s.text }.orEmpty() } }.orEmpty().trim()
        val author = Regex("<dc:creator[^>]*>(.*?)</dc:creator>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(opf)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()

        data class Item(val href: String, val mediaType: String)
        val manifest = LinkedHashMap<String, Item>()
        for (m in Regex("<item\\s+[^>]*>", RegexOption.IGNORE_CASE).findAll(opf)) {
            val tag = m.value
            val id = Regex("\\bid\\s*=\\s*[\"']([^\"']+)[\"']").find(tag)?.groupValues?.get(1) ?: continue
            val href = Regex("\\bhref\\s*=\\s*[\"']([^\"']+)[\"']").find(tag)?.groupValues?.get(1) ?: continue
            val mt = Regex("\\bmedia-type\\s*=\\s*[\"']([^\"']+)[\"']").find(tag)?.groupValues?.get(1).orEmpty()
            manifest[id] = Item(resolve(opfDir, href), mt)
        }
        val spineIds = Regex("<itemref\\s+[^>]*\\bidref\\s*=\\s*[\"']([^\"']+)[\"']").findAll(opf).map { it.groupValues[1] }.toList()
        val blocks = ArrayList<DocBlock>()
        if (spineIds.isEmpty()) throw IOException("EPUB spine is empty")
        var count = 0
        for (id in spineIds) {
            val item = manifest[id] ?: continue
            if (item.mediaType.contains("image")) continue
            val raw = entries[item.href] ?: continue
            val html = raw.toString(Charsets.UTF_8)
            val parsed = HtmlBlocks.parse(html) { src ->
                if (src.startsWith("data:")) decodeDataUri(src)
                else entries[resolve(item.href.substringBeforeLast('/', ""), src)]
            }
            if (parsed.isEmpty()) continue
            if (count > 0 && blocks.isNotEmpty()) blocks.add(DocBlock.PageBreak)
            blocks.addAll(parsed)
            count++
        }
        if (blocks.isEmpty()) throw IOException("No readable chapters found in this EPUB")
        return StyledDoc(title.ifBlank { "Untitled book" }, author, blocks)
    }

    fun decodeDataUri(uri: String): ByteArray? {
        val comma = uri.indexOf(',')
        if (comma < 0) return null
        val meta = uri.substring(5, comma)
        val data = uri.substring(comma + 1)
        return try {
            if (meta.contains(";base64", true)) java.util.Base64.getMimeDecoder().decode(data)
            else java.net.URLDecoder.decode(data, "UTF-8").toByteArray(Charsets.ISO_8859_1)
        } catch (_: Throwable) {
            null
        }
    }
}

object EpubWriter {

    fun write(title: String, author: String, chapters: List<List<DocBlock>>, language: String = "en"): ByteArray {
        require(chapters.isNotEmpty()) { "Nothing to export" }
        val safeTitle = title.ifBlank { "Untitled" }.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        val uuid = java.util.UUID.nameUUIDFromBytes((safeTitle + "|" + System.currentTimeMillis()).toByteArray()).toString()
        val modified = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date())
        val css = """
            body{font-family:Georgia,'Times New Roman',serif;line-height:1.55;margin:5%;color:#1f2937}
            h1,h2,h3,h4{font-family:'Helvetica Neue',Arial,sans-serif;line-height:1.25;color:#111827;margin:1.2em 0 .5em}
            h1{font-size:1.7em}h2{font-size:1.4em}h3{font-size:1.2em}
            p{margin:0 0 .75em;text-align:justify}
            blockquote{margin:1em 1.4em;padding-left:1em;border-left:3px solid #9ca3af;color:#4b5563;font-style:italic}
            pre{white-space:pre-wrap;background:#f3f4f6;padding:.8em;border-radius:4px;font-family:monospace;font-size:.86em}
            code{font-family:monospace;background:#f3f4f6;padding:0 .2em}
            table{border-collapse:collapse;width:100%;margin:1em 0;font-size:.9em}
            td,th{border:1px solid #d1d5db;padding:.35em .5em;text-align:left}
            th{background:#eef2ff}
            ul,ol{margin:0 0 .8em 1.4em}
            hr{border:none;border-top:1px solid #d1d5db;margin:1.2em 0}
            img{max-width:100%}
            .caption{font-size:.85em;color:#6b7280;text-align:center}
        """.trimIndent()

        val entries = ArrayList<Pair<String, ByteArray>>()
        entries.add("mimetype" to "application/epub+zip".toByteArray(Charsets.US_ASCII))
        entries.add("META-INF/container.xml" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent().toByteArray(Charsets.UTF_8))
        entries.add("OEBPS/style.css" to css.toByteArray(Charsets.UTF_8))

        val manifest = StringBuilder()
        val spine = StringBuilder()
        val navList = StringBuilder()
        manifest.append("""<item id="css" href="style.css" media-type="text/css"/>""").append('\n')
        manifest.append("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""").append('\n')

        chapters.forEachIndexed { idx, blocks ->
            val n = idx + 1
            val id = "ch${n.toString().padStart(3, '0')}"
            val fileName = "$id.xhtml"
            val chapterTitle = (blocks.firstOrNull { it is DocBlock.Heading } as? DocBlock.Heading)?.text?.ifBlank { null }
                ?: "Chapter $n"
            val body = blocksToXhtml(blocks)
            val xhtml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml" xml:lang="$language" lang="$language">
                <head><meta charset="utf-8"/><title>${HtmlBlocks.htmlEscape(chapterTitle)}</title><link rel="stylesheet" type="text/css" href="style.css"/></head>
                <body>
                $body
                </body>
                </html>
            """.trimIndent()
            entries.add("OEBPS/$fileName" to xhtml.toByteArray(Charsets.UTF_8))
            manifest.append("""<item id="$id" href="$fileName" media-type="application/xhtml+xml"/>""").append('\n')
            spine.append("""<itemref idref="$id"/>""").append('\n')
            navList.append("""<li><a href="$fileName">${HtmlBlocks.htmlEscape(chapterTitle)}</a></li>""").append('\n')
        }

        val nav = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="$language" lang="$language">
            <head><meta charset="utf-8"/><title>Contents</title><link rel="stylesheet" type="text/css" href="style.css"/></head>
            <body>
            <nav epub:type="toc" id="toc"><h1>Contents</h1><ol>
            $navList
            </ol></nav>
            </body>
            </html>
        """.trimIndent()
        entries.add("OEBPS/nav.xhtml" to nav.toByteArray(Charsets.UTF_8))

        val creatorXml = if (author.isNotBlank()) """<dc:creator>${HtmlBlocks.htmlEscape(author)}</dc:creator>""" else ""
        val opf = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="$language">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="bookid">urn:uuid:$uuid</dc:identifier>
                <dc:title>${HtmlBlocks.htmlEscape(safeTitle)}</dc:title>
                <dc:language>$language</dc:language>
                $creatorXml
                <meta property="dcterms:modified">$modified</meta>
              </metadata>
              <manifest>
            $manifest
              </manifest>
              <spine>
            $spine
              </spine>
            </package>
        """.trimIndent()
        entries.add("OEBPS/content.opf" to opf.toByteArray(Charsets.UTF_8))
        // mimetype must be the first entry and stored uncompressed.
        return ZipUtil.write(entries, stored = setOf("mimetype"))
    }

    fun blocksToXhtml(blocks: List<DocBlock>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < blocks.size) {
            when (val b = blocks[i]) {
                is DocBlock.Heading -> {
                    val lvl = b.level.coerceIn(1, 6)
                    sb.append("<h$lvl>${inlineToXhtml(b.text)}</h$lvl>\n")
                }
                is DocBlock.Paragraph -> sb.append("<p>${spansToXhtml(b.spans)}</p>\n")
                is DocBlock.ListBlock -> {
                    // Collect consecutive lists of the same ordered-ness.
                    val ordered = b.ordered
                    val tag = if (ordered) "ol" else "ul"
                    sb.append("<$tag>\n")
                    var j = i
                    while (j < blocks.size) {
                        val lb = blocks[j] as? DocBlock.ListBlock ?: break
                        if (lb.ordered != ordered) break
                        if (j != i && lb.depth != b.depth) break
                        for (item in lb.items) sb.append("<li>${spansToXhtml(item)}</li>\n")
                        j++
                    }
                    sb.append("</$tag>\n")
                    i = j
                    continue
                }
                is DocBlock.TableBlock -> {
                    sb.append("<table>\n")
                    for ((ri, row) in b.rows.withIndex()) {
                        sb.append("<tr>")
                        for (cell in row) {
                            val tag = if (b.headerRow && ri == 0) "th" else "td"
                            sb.append("<$tag>${inlineToXhtml(cell.text)}</$tag>")
                        }
                        sb.append("</tr>\n")
                    }
                    sb.append("</table>\n")
                }
                is DocBlock.CodeBlock -> sb.append("<pre><code>${HtmlBlocks.htmlEscape(b.text)}</code></pre>\n")
                is DocBlock.Quote -> sb.append("<blockquote><p>${spansToXhtml(b.spans)}</p></blockquote>\n")
                is DocBlock.ImageBlock -> if (!b.caption.isNullOrBlank()) sb.append("<p class=\"caption\">${HtmlBlocks.htmlEscape(b.caption)}</p>\n")
                DocBlock.Rule -> sb.append("<hr/>\n")
                DocBlock.PageBreak -> sb.append("<hr class=\"pagebreak\"/>\n")
            }
            i++
        }
        return sb.toString()
    }

    private fun inlineToXhtml(text: String): String = spansToXhtml(listOf(Span(text)))

    private fun spansToXhtml(spans: List<Span>): String {
        val sb = StringBuilder()
        for (sp in spans) {
            var html = HtmlBlocks.htmlEscape(sp.text).replace("\n", "<br/>")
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
}
