package CHAURE.FreePdfTool.tools

import org.w3c.dom.Element

data class SheetData(val name: String, val rows: List<List<String>>) {
    fun trimmed(): SheetData {
        var lastRow = rows.size
        while (lastRow > 0 && rows[lastRow - 1].all { it.isBlank() }) lastRow--
        val sliced = rows.subList(0, lastRow).map { r ->
            var lastCol = r.size
            while (lastCol > 0 && r[lastCol - 1].isBlank()) lastCol--
            r.subList(0, lastCol)
        }
        return SheetData(name, sliced)
    }
}

object XlsxParser {

    fun parse(bytes: ByteArray): List<SheetData> {
        val entries = ZipUtil.readMap(bytes)
        val workbookBytes = entries["xl/workbook.xml"] ?: throw java.io.IOException("Not a valid .xlsx file (xl/workbook.xml missing)")
        val wb = Xml.parse(workbookBytes)
        val rels = Ooxml.rels(entries, "xl/workbook.xml")
        val shared: List<String> = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()

        val sheets = ArrayList<SheetData>()
        for (sheetEl in Xml.descendants(wb.documentElement, "sheet")) {
            val name = Xml.attr(sheetEl, "name") ?: "Sheet${sheets.size + 1}"
            val rid = Xml.attrNs(sheetEl, "relationships", "id")
            val target = rid?.let { rels[it] }
            val path = if (target != null) Ooxml.resolve("xl", target) else "xl/worksheets/sheet${sheets.size + 1}.xml"
            val sheetBytes = entries[path] ?: entries[path.replace("xl/", "")] ?: continue
            val data = runCatching { parseSheet(sheetBytes, shared) }.getOrDefault(emptyList())
            sheets.add(SheetData(name, data).trimmed())
        }
        // Fallback: worksheets that exist on disk but were not listed.
        if (sheets.isEmpty()) {
            entries.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.sorted().forEachIndexed { idx, path ->
                val data = runCatching { parseSheet(entries[path]!!, shared) }.getOrDefault(emptyList())
                sheets.add(SheetData("Sheet${idx + 1}", data).trimmed())
            }
        }
        if (sheets.isEmpty()) throw java.io.IOException("No worksheets found in this .xlsx file")
        return sheets
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val doc = Xml.parse(bytes)
        val out = ArrayList<String>()
        for (si in Xml.children(doc.documentElement, "si")) {
            val sb = StringBuilder()
            for (t in Xml.descendants(si, "t")) {
                // Skip phonetic runs (rPh) text
                var p = t.parentNode
                var phonetic = false
                while (p != null && p != si) {
                    if (p is Element && Xml.local(p) == "rPh") { phonetic = true; break }
                    p = p.parentNode
                }
                if (!phonetic) sb.append(t.textContent ?: "")
            }
            out.add(sb.toString())
        }
        return out
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        var any = false
        for (c in ref) {
            if (c.isLetter()) {
                any = true
                n = n * 26 + (c.uppercaseChar() - 'A' + 1)
            } else if (any) break
        }
        return if (any) n - 1 else -1
    }

    private fun parseSheet(bytes: ByteArray, shared: List<String>): List<List<String>> {
        val doc = Xml.parse(bytes)
        val data = Xml.descendants(doc.documentElement, "sheetData").firstOrNull() ?: return emptyList()
        val rows = ArrayList<List<String>>()
        var lastRowIdx = 0
        for (rowEl in Xml.children(data, "row")) {
            val rAttr = Xml.attr(rowEl, "r")?.toIntOrNull()
            val rowIdx = if (rAttr != null && rAttr >= 1) rAttr - 1 else lastRowIdx + 1
            if (rowIdx < 0 || rowIdx > 200000) continue
            while (rows.size <= rowIdx) rows.add(emptyList())
            val cells = ArrayList<String>()
            var nextCol = 0
            for (c in Xml.children(rowEl, "c")) {
                val ref = Xml.attr(c, "r")
                val ci = if (ref != null) colIndex(ref) else -1
                val col = if (ci >= 0 && ci < 300) ci else nextCol
                nextCol = col + 1
                if (col > 250) continue
                while (cells.size < col) cells.add("")
                val type = Xml.attr(c, "t") ?: "n"
                val v = Xml.child(c, "v")?.textContent
                val value: String = when (type) {
                    "s" -> v?.trim()?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                    "inlineStr" -> Xml.child(c, "is")?.let { Xml.descendants(it, "t").joinToString("") { t -> t.textContent ?: "" } } ?: ""
                    "str" -> v ?: ""
                    "b" -> if (v == "1") "TRUE" else "FALSE"
                    "e" -> v ?: ""
                    else -> {
                        val raw = v ?: ""
                        val d = raw.toDoubleOrNull()
                        if (d != null) {
                            if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString()
                            else {
                                val s = java.math.BigDecimal(raw).stripTrailingZeros().toPlainString()
                                s
                            }
                        } else raw
                    }
                }
                cells.add(value)
            }
            rows[rowIdx] = cells
            lastRowIdx = rowIdx
        }
        return rows
    }

    fun plainText(bytes: ByteArray): String {
        val sheets = parse(bytes)
        val sb = StringBuilder()
        for (s in sheets) {
            sb.append("# ").append(s.name).append('\n')
            for (r in s.rows) sb.append(r.joinToString("\t")).append('\n')
        }
        return sb.toString()
    }
}

object XlsxWriter {

    fun write(sheets: List<SheetData>): ByteArray {
        require(sheets.isNotEmpty()) { "Nothing to export" }
        val entries = ArrayList<Pair<String, ByteArray>>()
        val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date())

        fun colName(index: Int): String {
            var n = index + 1
            val sb = StringBuilder()
            while (n > 0) {
                val rem = (n - 1) % 26
                sb.insert(0, ('A' + rem))
                n = (n - 1) / 26
            }
            return sb.toString()
        }

        val ct = StringBuilder()
        ct.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        ct.append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        ct.append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        for (i in sheets.indices) ct.append("""<Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        ct.append("</Types>")

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>"""

        val wb = StringBuilder()
        wb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><bookViews><workbookView/></bookViews><sheets>""")
        for (i in sheets.indices) {
            val nm = sheets[i].name.ifBlank { "Sheet${i + 1}" }.take(31).replace(Regex("[\\[\\]:*?/\\\\]"), "_")
            wb.append("""<sheet name="${Xml.escAttr(nm)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""")
        }
        wb.append("</sheets></workbook>")
        val wbRels = StringBuilder()
        wbRels.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        for (i in sheets.indices) wbRels.append("""<Relationship Id="rId${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${i + 1}.xml"/>""")
        wbRels.append("""<Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")

        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFEEF2FF"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="2"><border><left/><right/><top/><bottom/><diagonal/></border><border><left style="thin"><color rgb="FFD1D5DB"/></left><right style="thin"><color rgb="FFD1D5DB"/></right><top style="thin"><color rgb="FFD1D5DB"/></top><bottom style="thin"><color rgb="FFD1D5DB"/></bottom><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="3"><xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf><xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf><xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""

        entries.add("[Content_Types].xml" to ct.toString().toByteArray(Charsets.UTF_8))
        entries.add("_rels/.rels" to rootRels.toByteArray(Charsets.UTF_8))
        entries.add("xl/workbook.xml" to wb.toString().toByteArray(Charsets.UTF_8))
        entries.add("xl/_rels/workbook.xml.rels" to wbRels.toString().toByteArray(Charsets.UTF_8))
        entries.add("xl/styles.xml" to styles.toByteArray(Charsets.UTF_8))

        val numRegex = Regex("^-?\\d+(\\.\\d+)?$")
        sheets.forEachIndexed { si, sheet ->
            val sb = StringBuilder()
            sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            sb.append("""<sheetViews><sheetView workbookViewId="0"/></sheetViews><sheetFormatPr defaultRowHeight="15"/>""")
            val rows = sheet.rows
            val cols = rows.maxOfOrNull { it.size } ?: 0
            if (cols > 0) {
                sb.append("<cols>")
                for (c in 0 until cols) {
                    var maxLen = 8
                    for (r in 0 until minOf(rows.size, 300)) {
                        val t = rows[r].getOrNull(c).orEmpty()
                        if (t.length > maxLen) maxLen = t.length
                    }
                    val width = (maxLen + 2).coerceIn(8, 60)
                    sb.append("""<col min="${c + 1}" max="${c + 1}" width="$width" customWidth="1"/>""")
                }
                sb.append("</cols>")
            }
            sb.append("<sheetData>")
            for ((ri, row) in rows.withIndex()) {
                if (row.isEmpty()) continue
                sb.append("""<row r="${ri + 1}">""")
                for ((ci, value) in row.withIndex()) {
                    if (value.isEmpty()) continue
                    val ref = colName(ci) + (ri + 1)
                    val style = if (ri == 0) " s=\"1\"" else " s=\"2\""
                    val clean = value.filter { it == '\n' || it == '\t' || it.code >= 0x20 }.take(32000)
                    if (numRegex.matches(clean) && clean.length < 16 && (clean != "0" || true) && !(clean.length > 1 && clean.startsWith("0") && !clean.startsWith("0."))) {
                        sb.append("""<c r="$ref"$style><v>${clean.removePrefix("+")}</v></c>""")
                    } else {
                        sb.append("""<c r="$ref" t="inlineStr"$style><is><t xml:space="preserve">${Xml.esc(clean)}</t></is></c>""")
                    }
                }
                sb.append("</row>")
            }
            sb.append("</sheetData></worksheet>")
            entries.add("xl/worksheets/sheet${si + 1}.xml" to sb.toString().toByteArray(Charsets.UTF_8))
        }
        if (now.isEmpty()) return ByteArray(0)
        return ZipUtil.write(entries)
    }
}
