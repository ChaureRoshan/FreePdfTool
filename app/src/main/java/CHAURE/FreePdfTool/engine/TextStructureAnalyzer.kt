package CHAURE.FreePdfTool.engine

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Semantic layer on top of ContentStreamEngine: groups glyphs into words, lines,
// paragraphs/blocks, tables (rows/cells) and exposes drawing objects, so a tap
// can pick a meaningful object instead of a token range. Pure JVM code, so the
// whole detection pipeline is covered by unit tests.
object TextStructureAnalyzer {

    private const val WORD_GAP_EM = 0.16f
    private const val SEG_GAP_EM = 0.92f
    private const val BAND_MAX_ROWS = 200

    fun analyze(
        parsed: ParsedPage,
        ocrWords: List<OcrWordBox> = emptyList(),
    ): SemanticPage {
        val lines = buildLines(collectGlyphs(parsed))
        val tableSegs = HashSet<Seg>()
        val tables = detectTables(lines)
        for (t in tables) {
            extendWithRules(t, parsed)
            t.bounds = Bounds.unionOf(t.rows.map { r -> r.bounds })
            for (r in t.rows) for (seg in r.segs) {
                tableSegs.add(seg)
            }
        }
        val segCell = HashMap<Seg, Cell>()
        for (t in tables) for ((seg, cell) in t.cellOfSeg) segCell[seg] = cell

        val nonTableSegs = lines.flatMap { it.segments }.filter { it !in tableSegs }
        val blockGroups = groupBlocks(nonTableSegs)
        assignBlockAlignment(blockGroups)

        /* ---------- assign stable ids in stream order ---------- */
        val allWords = lines.flatMap { l -> l.segments.flatMap { it.words } }
        val idGen = IdGen()
        for (w in allWords.sortedBy { it.streamKey() }) w.id = idGen.next(SemanticKind.WORD, w.text)
        for (seg in lines.flatMap { it.segments }.sortedBy { it.streamKey() }) seg.id = idGen.next(SemanticKind.LINE, seg.text())
        for (b in blockGroups.sortedBy { it.streamKey() }) b.id = idGen.next(SemanticKind.BLOCK, b.text())
        for (c in tables.flatMap { it.cells }.sortedBy { it.streamKey() }) c.id = idGen.next(SemanticKind.TABLE_CELL, c.text())

        // Row and table ids need a deterministic key that does not depend on
        // cells already having ids; stream positions give that.
        val rowEntries = ArrayList<Triple<RawTable, Int, Long>>()
        for (t in tables) {
            t.rowIds = Array(t.rows.size) { "" }
            t.rows.forEachIndexed { rIdx, _ ->
                rowEntries.add(Triple(t, rIdx, t.cellsByRow[rIdx].minOfOrNull { it.streamKey() } ?: 0L))
            }
        }
        val rowIdGen = IdGen()
        for ((t, rIdx, _) in rowEntries.sortedBy { it.third }) {
            val text = t.cellsByRow[rIdx].joinToString(" | ") { it.text() }
            t.rowIds[rIdx] = rowIdGen.next(SemanticKind.TABLE_ROW, text)
        }
        val tableIdGen = IdGen()
        for (t in tables.sortedBy { tt -> tt.cells.minOfOrNull { it.streamKey() } ?: 0L }) {
            t.id = tableIdGen.next(SemanticKind.TABLE, t.text())
        }

        /* ---------- build immutable objects ---------- */
        val wordObjects = allWords.sortedBy { it.streamKey() }.map { w ->
            SemanticObject(
                id = w.id,
                kind = SemanticKind.WORD,
                text = w.text,
                bounds = w.bounds.copy(),
                slices = wordSlices(w),
                style = styleOf(w.firstRun(), null),
                colorArgb = w.firstRun().colorArgb,
            )
        }

        val lineObjects = ArrayList<SemanticObject>()
        for (seg in lines.flatMap { it.segments }.sortedBy { it.streamKey() }) {
            val cell = segCell[seg]
            val table = cell?.let { c -> tables.first { it.cellOfSeg.containsValue(c) } }
            lineObjects.add(
                SemanticObject(
                    id = seg.id,
                    kind = SemanticKind.LINE,
                    text = seg.text(),
                    bounds = seg.bounds.copy(),
                    slices = mergeSlices(seg.words.flatMap { wordSlices(it) }),
                    style = styleOf(seg.words.firstOrNull()?.firstRun(), TextAlignment.LEFT),
                    colorArgb = seg.words.firstOrNull()?.firstRun()?.colorArgb,
                    tableId = table?.id,
                    rowIndex = cell?.rowIndex ?: -1,
                    colIndex = cell?.colIndex ?: -1,
                    wordCount = seg.words.size,
                ),
            )
        }

        val blockObjects = blockGroups.sortedBy { it.streamKey() }.map { b ->
            val words = b.segs.flatMap { it.words }
            SemanticObject(
                id = b.id,
                kind = SemanticKind.BLOCK,
                text = b.text(),
                bounds = b.bounds.copy(),
                slices = mergeSlices(words.flatMap { wordSlices(it) }),
                style = styleOf(words.firstOrNull()?.firstRun(), b.alignment),
                colorArgb = words.firstOrNull()?.firstRun()?.colorArgb,
                wordCount = words.size,
            )
        }

        val cellObjects = ArrayList<SemanticObject>()
        val rowObjects = ArrayList<SemanticObject>()
        val tableObjects = ArrayList<SemanticObject>()
        val tableInfos = ArrayList<TableRegion>()

        for (t in tables) {
            val tableCells = ArrayList<SemanticObject>()
            for (rIdx in t.rows.indices) {
                for (cell in t.cellsByRow[rIdx].sortedBy { it.colIndex }) {
                    tableCells.add(
                        SemanticObject(
                            id = cell.id,
                            kind = SemanticKind.TABLE_CELL,
                            text = cell.text(),
                            bounds = cell.bounds.copy(),
                            slices = mergeSlices(cell.words.flatMap { wordSlices(it) }),
                            style = styleOf(cell.words.firstOrNull()?.firstRun(), TextAlignment.LEFT),
                            colorArgb = cell.words.firstOrNull()?.firstRun()?.colorArgb,
                            tableId = t.id,
                            rowIndex = rIdx,
                            colIndex = cell.colIndex,
                            wordCount = cell.words.size,
                        ),
                    )
                }
            }
            val rowInfos = ArrayList<TableRowInfo>()
            cellObjects.addAll(tableCells)
            for (rIdx in t.rows.indices) {
                val rowCells = tableCells.filter { it.tableId == t.id && it.rowIndex == rIdx }
                val rb = rowHitBounds(t, rIdx)
                val rowText = rowCells.joinToString(" | ") { it.text }
                val rowObj = SemanticObject(
                    id = t.rowIds[rIdx],
                    kind = SemanticKind.TABLE_ROW,
                    text = rowText,
                    bounds = rb,
                    slices = mergeSlices(rowCells.flatMap { it.slices }),
                    style = rowCells.firstOrNull()?.style,
                    colorArgb = rowCells.firstOrNull()?.colorArgb,
                    tableId = t.id,
                    rowIndex = rIdx,
                    childrenIds = rowCells.map { it.id },
                    wordCount = rowCells.sumOf { it.wordCount },
                )
                rowObjects.add(rowObj)
                rowInfos.add(TableRowInfo(rIdx, rowObj.id, rb, rowCells))
            }
            val tableObj = SemanticObject(
                id = t.id,
                kind = SemanticKind.TABLE,
                text = t.text(),
                bounds = t.bounds.copy(),
                slices = mergeSlices(tableCells.flatMap { it.slices }),
                style = null,
                tableId = t.id,
                childrenIds = rowInfos.map { it.objectId },
            )
            tableObjects.add(tableObj)
            tableInfos.add(
                TableRegion(
                    id = t.id,
                    bounds = t.bounds.copy(),
                    rows = rowInfos,
                    columnBounds = t.columnBounds.map { it.copy() },
                    ruleLeafIds = t.ruleLeafIds,
                ),
            )
        }

        val leafObjects = ArrayList<SemanticObject>()
        val leafCounters = HashMap<SemanticKind, Int>()
        for (leaf in parsed.leaves) {
            val kind = when {
                leaf.kind == NodeKind.PATH -> SemanticKind.PATH
                leaf.kind == NodeKind.IMAGE && leaf.label == "Form" -> SemanticKind.FORM
                leaf.kind == NodeKind.IMAGE -> SemanticKind.IMAGE
                else -> continue
            }
            val b = leaf.bounds?.copy() ?: continue
            val ordinal = leafCounters.getOrDefault(kind, 0)
            leafCounters[kind] = ordinal + 1
            leafObjects.add(
                SemanticObject(
                    id = "${kind.key}:$ordinal",
                    kind = kind,
                    text = leaf.label,
                    bounds = b,
                    leafId = leaf.id,
                    colorArgb = leaf.colorArgb,
                    shape = leaf.pathShape,
                ),
            )
        }

        val ocrObjects = ocrWords.mapIndexed { idx, w ->
            SemanticObject(
                id = "ocr:${hashText(w.text)}:$idx",
                kind = SemanticKind.OCR_WORD,
                text = w.text,
                bounds = w.bounds.copy(),
                style = TextStyleInfo("OCR", max(6f, w.bounds.height * 0.78f), 0xFF000000.toInt(), false, false),
                colorArgb = 0xFF000000.toInt(),
            )
        }

        val objects = ArrayList<SemanticObject>(
            wordObjects.size + lineObjects.size + blockObjects.size + cellObjects.size +
                rowObjects.size + tableObjects.size + leafObjects.size + ocrObjects.size,
        )
        objects.addAll(wordObjects)
        objects.addAll(lineObjects)
        objects.addAll(blockObjects)
        objects.addAll(cellObjects)
        objects.addAll(rowObjects)
        objects.addAll(tableObjects)
        objects.addAll(leafObjects)
        objects.addAll(ocrObjects)

        return SemanticPage(
            objects = objects,
            words = wordObjects,
            lines = lineObjects,
            blocks = blockObjects,
            tables = tableInfos,
            ocrWords = ocrObjects,
            leaves = leafObjects,
        )
    }

    /* ======================= glyphs ======================= */

    private class G(
        val gb: GlyphBox,
        val run: DrawNode,
        val em: Float,
        val dirX: Float,
        val dirY: Float,
        val normal: Float,
        val proj: Float,
        val projEnd: Float,
        val bucket: Int,
    )

    private fun collectGlyphs(parsed: ParsedPage): List<G> {
        val out = ArrayList<G>()
        for (leaf in parsed.leaves) {
            if (leaf.kind != NodeKind.TEXT) continue
            if (leaf.children.isEmpty()) continue
            for (run in leaf.children) {
                if (run.kind != NodeKind.TEXT) continue
                // Invisible OCR/text layers (Tr 3) are not selectable page text.
                if (run.textRenderMode == 3) continue
                if (run.fontSize <= 0f) continue
                if (run.glyphs.isEmpty()) continue
                // Direction comes from the run's full effective matrix (text matrix
                // times CTM), because rotation can live in either one.
                val em = run.effMatrix ?: run.glyphs.first().textMatrix.then(run.ctm ?: Affine.IDENTITY)
                var dx = em.a
                var dy = em.b
                val len = hypot(dx, dy)
                if (len < 1e-5f || !len.isFinite()) {
                    dx = 1f; dy = 0f
                } else {
                    dx /= len; dy /= len
                }
                val ang = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                val bucket = (((ang / 15f).roundToInt() % 24) + 24) % 24
                for (gb in run.glyphs) {
                    if (gb.text.isEmpty()) continue
                    val advLen = hypot(gb.x1 - gb.x0, gb.y1 - gb.y0)
                    val em = if (abs(gb.advance) > 1e-4f && advLen > 1e-4f) {
                        advLen * run.fontSize / abs(gb.advance)
                    } else {
                        max(gb.bounds.width, gb.bounds.height)
                    }
                    if (!em.isFinite() || em <= 0f) continue
                    val normal = -dy * gb.x0 + dx * gb.y0
                    val proj = dx * gb.x0 + dy * gb.y0
                    val projEnd = dx * gb.x1 + dy * gb.y1
                    out.add(G(gb, run, em, dx, dy, normal, proj, projEnd, bucket))
                }
            }
        }
        return out
    }

    /* ======================= words & lines ======================= */

    private class Word(
        val glyphs: List<G>,
        val text: String,
        val bounds: Bounds,
        val em: Float,
    ) {
        var id: String = ""
        fun firstRun(): DrawNode = glyphs.first().run
        fun streamKey(): Long {
            val r = firstRun()
            val byte = glyphs.minOf { it.gb.byteStart }
            return (r.startIndex.toLong() shl 32) or (byte.toLong() and 0xFFFFFFFFL)
        }
    }

    private class Seg(val line: Line, val words: MutableList<Word>) {
        var id: String = ""
        val bounds: Bounds = Bounds.unionOf(words.map { it.bounds })
        val em: Float = words.maxOf { it.em }
        fun text(): String = words.joinToString(" ") { it.text }
        fun streamKey(): Long = words.minOf { it.streamKey() }
    }

    private class Line(
        val bucket: Int,
        var normal: Float,
        var em: Float,
        val glyphs: ArrayList<G> = ArrayList(),
        val segments: MutableList<Seg> = ArrayList(),
    )

    private fun buildLines(glyphs: List<G>): List<Line> {
        val byBucket = glyphs.groupBy { it.bucket }
        val lines = ArrayList<Line>()
        for ((_, list) in byBucket) {
            val sorted = list.sortedWith(compareByDescending<G> { it.normal }.thenBy { it.proj })
            val bucketLines = ArrayList<Line>()
            for (g in sorted) {
                var best: Line? = null
                var bestDist = Float.MAX_VALUE
                for (l in bucketLines) {
                    val ratio = max(l.em, g.em) / min(l.em, g.em).coerceAtLeast(0.01f)
                    if (ratio > 3.2f) continue
                    val d = abs(l.normal - g.normal)
                    val limit = 0.45f * min(l.em, g.em).coerceAtLeast(2f).coerceAtMost(16f)
                    if (d <= limit && d < bestDist) {
                        bestDist = d
                        best = l
                    }
                }
                if (best == null) {
                    val nl = Line(g.bucket, g.normal, g.em)
                    nl.glyphs.add(g)
                    bucketLines.add(nl)
                    lines.add(nl)
                } else {
                    best.glyphs.add(g)
                    best.normal = (best.normal * (best.glyphs.size - 1) + g.normal) / best.glyphs.size
                    best.em = max(best.em, g.em)
                }
            }
        }
        val out = ArrayList<Line>()
        for (l in lines) {
            l.glyphs.sortBy { it.proj }
            val words = splitWords(l.glyphs)
            if (words.isEmpty()) continue
            l.segments.addAll(splitSegments(l, words))
            if (l.segments.isNotEmpty()) out.add(l)
        }
        out.sortWith(
            compareByDescending<Line> { Bounds.unionOf(it.segments.map { s -> s.bounds }).maxY }
                .thenBy { Bounds.unionOf(it.segments.map { s -> s.bounds }).minX },
        )
        return out
    }

    private fun splitWords(glyphs: List<G>): List<Word> {
        val out = ArrayList<Word>()
        var cur = ArrayList<G>()
        var prevNonWs: G? = null
        fun flush() {
            if (cur.isEmpty()) return
            val b = Bounds.empty()
            val sb = StringBuilder()
            for (g in cur) {
                b.includeBounds(g.gb.bounds)
                sb.append(g.gb.text)
            }
            val em = cur.map { it.em }.sorted()[cur.size / 2]
            out.add(Word(cur, sb.toString(), b, em))
            cur = ArrayList()
        }
        for (g in glyphs) {
            if (g.gb.isWhitespace || g.gb.text.isBlank()) {
                flush()
                prevNonWs = null
                continue
            }
            val p = prevNonWs
            if (p != null) {
                val gap = g.proj - p.projEnd
                val limit = WORD_GAP_EM * ((p.em + g.em) * 0.5f).coerceAtLeast(4f)
                if (gap > limit) flush()
            }
            cur.add(g)
            prevNonWs = g
        }
        flush()
        return out
    }

    private fun splitSegments(line: Line, words: List<Word>): List<Seg> {
        val out = ArrayList<Seg>()
        var cur = ArrayList<Word>()
        fun flush() {
            if (cur.isNotEmpty()) {
                out.add(Seg(line, cur))
                cur = ArrayList()
            }
        }
        var prev: Word? = null
        for (w in words) {
            val p = prev
            if (p != null) {
                val pEnd = p.glyphs.maxOf { it.projEnd }
                val wStart = w.glyphs.minOf { it.proj }
                val gap = wStart - pEnd
                val limit = SEG_GAP_EM * max(p.em, w.em)
                if (gap > limit) flush()
            }
            cur.add(w)
            prev = w
        }
        flush()
        return out
    }

    /* ======================= tables ======================= */

    private class Cell(val rowIndex: Int, val colIndex: Int, val words: List<Word>) {
        var id: String = ""
        val bounds: Bounds = Bounds.unionOf(words.map { it.bounds })
        fun text(): String = words.joinToString(" ") { it.text }
        fun streamKey(): Long = words.minOf { it.streamKey() }
    }

    private class RawRow(val line: Line, val segs: List<Seg>) {
        val bounds: Bounds = Bounds.unionOf(segs.map { it.bounds })
    }

    private class RawTable(
        val rows: List<RawRow>,
        val colOf: List<IntArray>,
        val columnBounds: List<Bounds>,
    ) {
        var bounds: Bounds = Bounds.unionOf(rows.map { it.bounds })
        var ruleLeafIds: List<Int> = emptyList()
        var id: String = ""
        var rowIds: Array<String> = emptyArray()

        val cellsByRow: List<List<Cell>> = rows.mapIndexed { rIdx, row ->
            val byCol = sortedMapOf<Int, MutableList<Word>>()
            row.segs.forEachIndexed { sIdx, seg ->
                byCol.getOrPut(colOf[rIdx][sIdx]) { ArrayList() }.addAll(seg.words)
            }
            byCol.map { (col, ws) -> Cell(rIdx, col, ws) }
        }
        val cells: List<Cell> get() = cellsByRow.flatten()
        val cellOfSeg: Map<Seg, Cell> = buildMap {
            rows.forEachIndexed { rIdx, row ->
                row.segs.forEachIndexed { sIdx, seg ->
                    val col = colOf[rIdx][sIdx]
                    cellsByRow[rIdx].firstOrNull { it.colIndex == col }?.let { put(seg, it) }
                }
            }
        }
        fun text(): String = "${rows.size}×${columnBounds.size} table"
    }

    private fun detectTables(lines: List<Line>): List<RawTable> {
        val horiz = lines.filter { it.bucket == 0 || it.bucket == 1 || it.bucket == 23 || it.bucket == 12 }
        val tables = ArrayList<RawTable>()
        val used = HashSet<Line>()
        var hi = 0
        while (hi < horiz.size) {
            val startLine = horiz[hi]
            if (startLine.segments.size < 2 || startLine in used) { hi++; continue }
            val band = ArrayList<Pair<Line, IntArray>>()
            val cols = ArrayList<Bounds>()
            val firstMap = IntArray(startLine.segments.size) { idx ->
                cols.add(startLine.segments[idx].bounds.copy())
                idx
            }
            band.add(startLine to firstMap)
            var prevGap = -1f
            var j = hi + 1
            while (j < horiz.size && band.size < BAND_MAX_ROWS) {
                val prev = band.last().first
                val next = horiz[j]
                if (next in used) { j++; continue }
                val em = max(prev.em, next.em)
                val baselineDelta = prev.normal - next.normal
                if (baselineDelta < 0.45f * em || baselineDelta > 3.2f * em) break
                if (next.segments.size < 2) {
                    // A row with a single filled cell: accepted only when it
                    // aligns with one column, stays at the table's established
                    // row pitch and does not span several columns. This keeps
                    // footnotes/prose below a table out while letting sparse
                    // rows take part in row editing.
                    if (prevGap > 0f &&
                        (baselineDelta < 0.55f * prevGap || baselineDelta > 1.8f * prevGap)
                    ) break
                    val c = mapSingleColumn(next, cols, em) ?: break
                    band.add(next to intArrayOf(c))
                    cols[c].includeBounds(next.segments[0].bounds)
                    prevGap = baselineDelta
                    j++
                    continue
                }
                val map = mapToColumns(next, cols, em) ?: break
                band.add(next to map)
                next.segments.forEachIndexed { sIdx, seg -> cols[map[sIdx]].includeBounds(seg.bounds) }
                prevGap = baselineDelta
                j++
            }
            if (band.size >= 2) {
                val usedCols = band.flatMap { it.second.toList() }.toSet()
                if (usedCols.size >= 2 && !looksLikeProseColumns(band)) {
                    val colBounds = cols.mapIndexed { c, fallback ->
                        val b = Bounds.empty()
                        for ((line, map) in band) {
                            line.segments.forEachIndexed { sIdx, seg ->
                                if (map[sIdx] == c) b.includeBounds(seg.bounds)
                            }
                        }
                        if (b.isValid) b else fallback.copy()
                    }
                    tables.add(
                        RawTable(
                            rows = band.map { RawRow(it.first, it.first.segments.toList()) },
                            colOf = band.map { it.second },
                            columnBounds = colBounds,
                        ),
                    )
                    for ((l, _) in band) used.add(l)
                }
            }
            hi = maxOf(hi + 1, j)
        }
        return tables
    }

    // Maps a single-segment line to exactly one table column, or null when it
    // does not align clearly with a column or overlaps more than one column.
    private fun mapSingleColumn(line: Line, cols: List<Bounds>, em: Float): Int? {
        val seg = line.segments.singleOrNull() ?: return null
        val b = seg.bounds
        val tol = max(6f, 0.45f * em)
        val tableMinX = cols.minOf { it.minX }
        val tableMaxX = cols.maxOf { it.maxX }
        if (b.maxX > tableMaxX + 2f * tol || b.minX < tableMinX - 2f * tol) return null
        var bestCol = -1
        var bestScore = -1f
        var overlappingCols = 0
        for ((c, col) in cols.withIndex()) {
            val inter = min(b.maxX, col.maxX) - max(b.minX, col.minX)
            if (inter > tol) overlappingCols++
            val minW = min(b.width, col.width.coerceAtLeast(0.01f)).coerceAtLeast(0.01f)
            val overlapRatio = inter / minW
            val leftDiff = abs(b.minX - col.minX)
            val rightDiff = abs(b.maxX - col.maxX)
            val centerInside = b.centerX >= col.minX - tol && b.centerX <= col.maxX + tol
            if (!centerInside) continue
            val ok = leftDiff <= tol || (rightDiff <= tol && overlapRatio >= 0.5f) || overlapRatio >= 0.8f
            if (!ok) continue
            val score = (if (leftDiff <= tol) 1f else 0f) +
                (if (rightDiff <= tol) 0.5f else 0f) + max(overlapRatio, 0f)
            if (score > bestScore) {
                bestScore = score
                bestCol = c
            }
        }
        if (bestCol < 0 || overlappingCols > 1) return null
        return bestCol
    }

    private fun mapToColumns(line: Line, cols: List<Bounds>, em: Float): IntArray? {
        val map = IntArray(line.segments.size) { -1 }
        val taken = HashSet<Int>()
        val tol = max(6f, 0.45f * em)
        for ((idx, seg) in line.segments.withIndex()) {
            val b = seg.bounds
            var bestCol = -1
            var bestScore = -1f
            for ((c, col) in cols.withIndex()) {
                if (c in taken) continue
                val inter = min(b.maxX, col.maxX) - max(b.minX, col.minX)
                val minW = min(b.width, col.width.coerceAtLeast(0.01f)).coerceAtLeast(0.01f)
                val overlapRatio = inter / minW
                val leftDiff = abs(b.minX - col.minX)
                val rightDiff = abs(b.maxX - col.maxX)
                val centerInside = b.centerX >= col.minX - tol && b.centerX <= col.maxX + tol
                val ok = overlapRatio >= 0.35f || leftDiff <= tol || rightDiff <= tol ||
                    (centerInside && inter > 0f)
                if (!ok) continue
                val score = max(overlapRatio, 0f) + (if (leftDiff <= tol) 0.5f else 0f) +
                    (if (rightDiff <= tol) 0.5f else 0f)
                if (score > bestScore) {
                    bestScore = score
                    bestCol = c
                }
            }
            if (bestCol < 0) return null
            map[idx] = bestCol
            taken.add(bestCol)
        }
        return map
    }

    // Two-column body text produces long wrapped segments with many words; a
    // table normally has short or variable-width cells somewhere. Reject the
    // uniform prose-columns case so articles are not reported as tables.
    private fun looksLikeProseColumns(band: List<Pair<Line, IntArray>>): Boolean {
        if (band.size < 3) return false
        val colCount = band.first().second.maxOrNull()?.plus(1) ?: return false
        if (colCount < 2 || colCount > 3) return false
        var longSegs = 0
        var total = 0
        for ((line, _) in band) {
            for (seg in line.segments) {
                total++
                if (seg.words.size >= 4) longSegs++
            }
        }
        return total > 0 && longSegs.toFloat() / total >= 0.85f
    }

    private fun extendWithRules(t: RawTable, parsed: ParsedPage) {
        val pad = 24f
        val rules = ArrayList<Int>()
        var bounds = t.bounds.copy()
        var changed = true
        var guard = 0
        while (changed && guard++ < 4) {
            changed = false
            for (leaf in parsed.leaves) {
                if (leaf.kind != NodeKind.PATH) continue
                if (leaf.id in rules) continue
                val b = leaf.bounds ?: continue
                if (!isPartialRule(b)) continue
                val nearX = b.maxX >= bounds.minX - pad && b.minX <= bounds.maxX + pad
                val nearY = b.maxY >= bounds.minY - pad && b.minY <= bounds.maxY + pad
                val centerInside = b.centerX >= bounds.minX - pad && b.centerX <= bounds.maxX + pad &&
                    b.centerY >= bounds.minY - pad && b.centerY <= bounds.maxY + pad
                if (nearX && nearY && centerInside) {
                    val nb = bounds.union(b)
                    if (nb.width <= bounds.width * 1.6f + pad && nb.height <= bounds.height * 1.8f + pad) {
                        rules.add(leaf.id)
                        bounds = nb
                        changed = true
                    }
                }
            }
        }
        t.bounds = bounds
        t.ruleLeafIds = rules
    }

    private fun rowHitBounds(t: RawTable, rowIndex: Int): Bounds {
        val row = t.rows[rowIndex]
        val main = row.bounds
        val top = if (rowIndex == 0) {
            max(main.maxY, t.bounds.maxY)
        } else {
            (t.rows[rowIndex - 1].bounds.minY + main.maxY) * 0.5f
        }
        val bottom = if (rowIndex == t.rows.lastIndex) {
            min(main.minY, t.bounds.minY)
        } else {
            (main.minY + t.rows[rowIndex + 1].bounds.maxY) * 0.5f
        }
        val xMin = min(t.bounds.minX, main.minX)
        val xMax = max(t.bounds.maxX, main.maxX)
        return Bounds(xMin, bottom, xMax, max(top, main.maxY))
    }

    /* ======================= blocks ======================= */

    private class Block(val segs: MutableList<Seg> = ArrayList()) {
        var id: String = ""
        val bounds: Bounds get() = Bounds.unionOf(segs.map { it.bounds })
        var alignment: TextAlignment = TextAlignment.LEFT
        fun text(): String = segs.joinToString("\n") { it.text() }
        fun streamKey(): Long = segs.minOf { it.streamKey() }
        fun last(): Seg = segs.last()
    }

    private fun groupBlocks(segsIn: List<Seg>): List<Block> {
        val segs = segsIn.sortedWith(
            compareByDescending<Seg> { it.bounds.maxY }.thenBy { it.bounds.minX },
        )
        val blocks = ArrayList<Block>()
        for (seg in segs) {
            var best: Block? = null
            var bestScore = Float.MAX_VALUE
            for (b in blocks) {
                val last = b.last()
                if (last.line.bucket != seg.line.bucket) continue
                val em = max(last.em, seg.em)
                if (em <= 0f) continue
                val ratio = max(last.em, seg.em) / min(last.em, seg.em).coerceAtLeast(0.01f)
                if (ratio > 1.4f) continue
                val gap = last.bounds.minY - seg.bounds.maxY
                // Only horizontal text is stacked into paragraphs; rotated runs
                // stay single-line blocks.
                if (seg.line.bucket != 0 && seg.line.bucket != 12) {
                    if (gap > 0.25f * em || gap < -1.2f * em) continue
                } else if (gap < -0.85f * em || gap > 0.95f * em) continue
                val bb = b.bounds
                val overlap = min(bb.maxX, seg.bounds.maxX) - max(bb.minX, seg.bounds.minX)
                val minW = min(bb.width, seg.bounds.width).coerceAtLeast(0.01f)
                val overlapRatio = overlap / minW
                val leftDiff = abs(bb.minX - seg.bounds.minX)
                val centerDiff = abs(bb.centerX - seg.bounds.centerX)
                val aligned = overlapRatio >= 0.3f || leftDiff <= 0.8f * em ||
                    (centerDiff <= 0.35f * max(bb.width, seg.bounds.width) && leftDiff > 0.5f * em)
                if (!aligned) continue
                val score = abs(gap) + (1f - overlapRatio.coerceIn(0f, 1f)) * em
                if (score < bestScore) {
                    bestScore = score
                    best = b
                }
            }
            if (best == null) {
                val b = Block()
                b.segs.add(seg)
                blocks.add(b)
            } else {
                best.segs.add(seg)
            }
        }
        return blocks
    }

    private fun assignBlockAlignment(blocks: List<Block>) {
        for (b in blocks) {
            val lines = b.segs
            if (lines.size < 2) {
                b.alignment = TextAlignment.LEFT
                continue
            }
            val em = lines.map { it.em }.sorted()[lines.size / 2]
            val tol = max(1.6f, 0.12f * em)
            val blockLeft = lines.minOf { it.bounds.minX }
            val blockRight = lines.maxOf { it.bounds.maxX }
            // The last line of a paragraph may be short; judge alignment on the body lines.
            val body = if (lines.size >= 3) lines.dropLast(1) else lines
            val leftCount = lines.count { abs(it.bounds.minX - blockLeft) <= tol }
            val leftAligned = leftCount >= max(2, (lines.size * 2 + 2) / 3)
            val rightAligned = body.count { abs(it.bounds.maxX - blockRight) <= tol } >= max(1, (body.size * 2 + 2) / 3)
            val centerTol = tol * 2f
            val centerCount = body.count { abs(it.bounds.centerX - b.bounds.centerX) <= centerTol }
            val centerAligned = centerCount >= max(1, (body.size * 2 + 2) / 3) && !leftAligned &&
                !(rightAligned && lines.count { abs(it.bounds.minX - blockLeft) > tol } == 0)
            val justified = leftAligned && lines.size >= 3 &&
                body.all { it.bounds.width >= 0.86f * b.bounds.width } && body.size >= 2 &&
                body.count { abs(it.bounds.maxX - blockRight) <= tol } >= max(2, (body.size * 2 + 2) / 3)
            b.alignment = when {
                justified -> TextAlignment.JUSTIFY
                leftAligned -> TextAlignment.LEFT
                centerAligned -> TextAlignment.CENTER
                rightAligned -> TextAlignment.RIGHT
                else -> TextAlignment.LEFT
            }
        }
    }

    /* ======================= object helpers ======================= */

    private fun wordSlices(w: Word): List<TextSlice> {
        val out = ArrayList<TextSlice>()
        val byRun = LinkedHashMap<Int, MutableList<G>>()
        for (g in w.glyphs) byRun.getOrPut(g.run.id) { ArrayList() }.add(g)
        for ((runId, list) in byRun) {
            val start = list.minOf { it.gb.byteStart }
            val end = list.maxOf { it.gb.byteEnd }
            val text = list.sortedBy { it.gb.byteStart }.joinToString("") { it.gb.text }
            out.add(TextSlice(runId, start, end, text))
        }
        return out
    }

    fun mergeSlices(slices: List<TextSlice>): List<TextSlice> {
        if (slices.isEmpty()) return emptyList()
        val out = ArrayList<TextSlice>()
        for ((runId, list) in slices.groupBy { it.runId }) {
            val sorted = list.sortedBy { it.startByte }
            var curStart = sorted[0].startByte
            var curEnd = sorted[0].endByte
            val sb = StringBuilder()
            fun flush() {
                out.add(TextSlice(runId, curStart, curEnd, sb.toString()))
                sb.setLength(0)
            }
            for ((i, s) in sorted.withIndex()) {
                if (i == 0) {
                    sb.append(s.text)
                    continue
                }
                if (s.startByte <= curEnd) {
                    if (s.endByte > curEnd) curEnd = s.endByte
                    sb.append(s.text)
                } else {
                    flush()
                    curStart = s.startByte
                    curEnd = s.endByte
                    sb.append(s.text)
                }
            }
            flush()
        }
        return out
    }

    private fun styleOf(run: DrawNode?, alignment: TextAlignment?): TextStyleInfo? {
        if (run == null) return null
        val font = run.font
        val desc = try {
            font?.fontDescriptor
        } catch (_: Exception) {
            null
        }
        val rawName = try {
            desc?.fontName
        } catch (_: Exception) {
            null
        }
        val name = rawName?.substringAfterLast('+') ?: run.fontResourceName ?: "Unknown"
        val lower = name.lowercase()
        val bold = try {
            desc?.isForceBold == true || (desc?.fontWeight ?: 0f) >= 600f ||
                listOf("bold", "black", "heavy", "semibold", "demi").any { lower.contains(it) }
        } catch (_: Exception) {
            listOf("bold", "black", "heavy", "semibold").any { lower.contains(it) }
        }
        val italic = try {
            desc?.isItalic == true || (desc?.italicAngle ?: 0f) != 0f ||
                lower.contains("italic") || lower.contains("oblique")
        } catch (_: Exception) {
            lower.contains("italic") || lower.contains("oblique")
        }
        return TextStyleInfo(
            fontName = name,
            fontSize = run.fontSize,
            colorArgb = run.colorArgb,
            bold = bold,
            italic = italic,
            alignment = alignment,
            renderMode = run.textRenderMode,
        )
    }

    private fun isPartialRule(b: Bounds): Boolean {
        val thinH = b.height <= 3.5f && b.width >= 12f
        val thinV = b.width <= 3.5f && b.height >= 12f
        return thinH || thinV
    }

    private class IdGen {
        private val counters = HashMap<String, Int>()
        fun next(kind: SemanticKind, text: String): String {
            val base = "${kind.key}:${hashText(text)}"
            val n = counters.getOrDefault(base, 0)
            counters[base] = n + 1
            return "$base:$n"
        }
    }

    fun hashText(s: String): String {
        var h = 0x811C9DC5.toInt()
        for (ch in s) {
            h = h xor ch.code
            h *= 16777619
        }
        return Integer.toHexString(h)
    }
}
