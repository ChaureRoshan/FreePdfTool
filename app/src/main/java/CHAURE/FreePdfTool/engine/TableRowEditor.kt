package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import kotlin.math.abs
import kotlin.math.max

// Real table row operations on the content stream: cell text is re-encoded in
// place, rows below are shifted together with their horizontal rules, and a
// duplicated row is re-emitted at the new baseline with its original font bytes
// (so subset fonts keep working). Vertical rules are not resized (reported as a
// known limitation).
object TableRowEditor {

    // Returns the table from a fresh semantic page that best matches the old
    // table: same id first, then same index, then largest overlapping bounds.
    fun locateTable(semantic: SemanticPage, oldId: String, oldBounds: Bounds, oldIndex: Int): Pair<Int, TableRegion>? {
        semantic.tables.firstOrNull { it.id == oldId }?.let { return semantic.tables.indexOf(it) to it }
        semantic.tables.getOrNull(oldIndex)?.let { return oldIndex to it }
        val hit = semantic.tables.maxByOrNull { overlap(it.bounds, oldBounds) } ?: return null
        if (overlap(hit.bounds, oldBounds) <= 0f) return null
        return semantic.tables.indexOf(hit) to hit
    }

    private fun overlap(a: Bounds, b: Bounds): Float {
        val w = kotlin.math.min(a.maxX, b.maxX) - max(a.minX, b.minX)
        val h = kotlin.math.min(a.maxY, b.maxY) - max(a.minY, b.minY)
        return if (w > 0f && h > 0f) w * h else 0f
    }

    private fun encodeOrFallback(
        ownFont: PDFont?,
        text: String,
        fallbackFont: PDFont?,
        fallbackScale: Float,
    ): Pair<PDFont, Float>? {
        if (ownFont != null) {
            val miss = DirectEditEngine.missingChars(ownFont, text)
            if (miss.isEmpty()) return ownFont to 1f
        }
        if (fallbackFont != null) {
            val miss = DirectEditEngine.missingChars(fallbackFont, text)
            if (miss.isEmpty()) return fallbackFont to fallbackScale
        }
        return null
    }

    // Replaces the texts of the given cells (index = column index, null = leave
    // that cell untouched, "" clears the cell). Empty cells can receive new text
    // through defaultFont at the column's left edge on the row's baseline.
    fun editRow(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        semantic: SemanticPage,
        tableId: String,
        rowIndex: Int,
        newCells: List<String?>,
        fallbackFont: PDFont? = null,
        fallbackScale: Float = 1f,
        defaultFont: PDFont? = null,
        defaultFontSize: Float = 12f,
    ): DirectResult {
        val table = semantic.tables.firstOrNull { it.id == tableId }
            ?: return DirectResult.Failed("This table is no longer on the page")
        val row = table.rows.getOrNull(rowIndex)
            ?: return DirectResult.Failed("This table row is no longer on the page")
        if (row.cells.isEmpty()) return DirectResult.Failed("This row has no editable cells")

        val replacements = ArrayList<TextReplacement>()
        val pendingInserts = ArrayList<Pair<Int, String>>()
        for (cell in row.cells) {
            // colIndex, not list position: a row whose middle cell is empty has
            // no SemanticObject for that gap, so the list is compacted.
            val col = cell.colIndex
            val newText = newCells.getOrNull(col) ?: continue
            val oldText = cell.text
            if (newText == oldText) continue
            if (cell.slices.isEmpty()) {
                if (newText.isNotEmpty()) pendingInserts.add(col to newText)
                continue
            }
            if (newText.isEmpty()) {
                replacements.add(TextReplacement(cell.slices, null))
                continue
            }
            // Every cell normally uses one run/font, so the first slice's font
            // is the cell's style; DirectEditEngine.replaceTexts does the rest.
            val ownFont = cell.slices.firstNotNullOfOrNull { s -> findNode(parsed.root, s.runId)?.font }
            val chosen = encodeOrFallback(ownFont, newText, fallbackFont, fallbackScale)
                ?: return DirectResult.Failed(
                    "This font lacks: ${missingFor(ownFont, newText)}",
                )
            replacements.add(
                TextReplacement(
                    slices = cell.slices,
                    newText = newText,
                    font = if (chosen.first === ownFont) null else chosen.first,
                    fontScale = chosen.second,
                    colorArgb = cell.colorArgb,
                ),
            )
        }

        var last: DirectResult = DirectResult.NoChange
        if (replacements.isNotEmpty()) {
            last = DirectEditEngine.replaceTexts(document, page, parsed, replacements)
            if (last is DirectResult.Failed) return last
        }
        if (pendingInserts.isNotEmpty()) {
            val font = fallbackFont ?: defaultFont
                ?: return DirectResult.Failed("No font is available to add text to an empty cell")
            var p = if (last is DirectResult.Applied) ContentStreamEngine.parse(page) else parsed
            var tableCur = table
            for ((col, text) in pendingInserts) {
                val freshSem = TextStructureAnalyzer.analyze(p)
                val located = locateTable(freshSem, tableCur.id, tableCur.bounds, semantic.tables.indexOf(tableCur))
                if (located != null) tableCur = located.second
                val colB = tableCur.columnBounds.getOrNull(col) ?: continue
                val freshRow = tableCur.rows.getOrNull(rowIndex)
                val baseline = baselineOfRow(freshRow, defaultFontSize)
                val size = rowFontSize(freshRow) ?: defaultFontSize
                val r = DirectEditEngine.insertText(
                    document, page, p, text, font, size, 0xFF000000.toInt(),
                    x = colB.minX, y = baseline, rotationDeg = 0f,
                )
                if (r is DirectResult.Failed) return r
                if (r is DirectResult.Applied) {
                    last = r
                    p = ContentStreamEngine.parse(page)
                }
            }
        }
        return last
    }

    // Inserts a brand-new row before or after the selected row. A new row needs
    // at least one non-blank cell value so it stays detectable as a table row:
    // text-based table detection (and therefore row editing) relies on cells
    // that contain real typeset text. Existing rows below (and their horizontal
    // rules) are pushed down by one row pitch; the new cells are typeset with
    // the column's own font when it can encode the text, otherwise with
    // fallbackFont. Vertical rules are not resized (same known limitation as
    // duplicate/delete).
    fun insertRow(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        semantic: SemanticPage,
        tableId: String,
        rowIndex: Int,
        above: Boolean,
        newCells: List<String>,
        fallbackFont: PDFont? = null,
        defaultFont: PDFont? = null,
        defaultFontSize: Float = 12f,
    ): DirectResult {
        val table = semantic.tables.firstOrNull { it.id == tableId }
            ?: return DirectResult.Failed("This table is no longer on the page")
        val row = table.rows.getOrNull(rowIndex)
            ?: return DirectResult.Failed("This table row is no longer on the page")
        if (table.columnBounds.isEmpty()) return DirectResult.Failed("This table has no detected columns")
        val cols = table.columnBounds.size
        val cleaned = List(cols) { i -> newCells.getOrNull(i) ?: "" }
        if (cleaned.none { it.isNotBlank() }) {
            return DirectResult.Failed("Enter at least one cell value for the new row")
        }
        val insertAt = if (above) rowIndex else rowIndex + 1
        val pitch = if (above && rowIndex > 0) rowPitch(table, rowIndex - 1) else rowPitch(table, rowIndex)
        val boundaryY = if (insertAt == 0) row.bounds.maxY else table.rows[insertAt - 1].bounds.minY

        val referenceRow = table.rows.getOrNull(insertAt) ?: table.rows.last()
        val refBaseline = actualBaseline(parsed, referenceRow) ?: baselineOfRow(referenceRow, defaultFontSize)
        val newBaseline = if (insertAt < table.rows.size) refBaseline else refBaseline - pitch
        val rowSize = rowFontSize(referenceRow) ?: defaultFontSize

        val belowRows = table.rows.drop(insertAt)
        val belowSlices = belowRows.flatMap { r -> r.cells.flatMap { it.slices } }
        val rules = horizontalRulesBelow(parsed, table, boundaryY)
        var parsedCur = parsed
        var last: DirectResult = DirectResult.NoChange
        if (belowSlices.isNotEmpty() || rules.isNotEmpty()) {
            val mv = DirectEditEngine.transformSelection(
                document, page, parsedCur, belowSlices, rules, Affine.translate(0f, -pitch),
            )
            if (mv is DirectResult.Failed) return mv
            if (mv is DirectResult.Applied) {
                last = mv
                parsedCur = ContentStreamEngine.parse(page)
            }
        }

        // Per-column style from the existing cells of that column.
        val colFonts = List(cols) { col ->
            val fonts = ArrayList<PDFont>()
            for (r in table.rows) for (cell in r.cells) {
                if (cell.colIndex != col) continue
                for (s in cell.slices) {
                    // Use the pre-shift parsed tree: the semantic slices reference
                    // its run ids directly and the PDFont objects stay valid.
                    val run = findNode(parsed.root, s.runId) ?: continue
                    val font = run.font ?: continue
                    if (fonts.none { it.cosObject === font.cosObject }) fonts.add(font)
                }
            }
            fonts
        }
        val colSizes = List(cols) { col -> table.rows.firstNotNullOfOrNull { r -> r.cells.firstOrNull { it.colIndex == col }?.style?.fontSize?.takeIf { it > 0f } } }
        val colColors = List(cols) { col -> table.rows.firstNotNullOfOrNull { r -> r.cells.firstOrNull { it.colIndex == col }?.colorArgb } }
        var insertedAny = false
        for (col in 0 until cols) {
            val text = cleaned[col]
            if (text.isBlank()) continue
            val colB = table.columnBounds[col]
            var chosen: PDFont? = colFonts[col].firstOrNull { DirectEditEngine.missingChars(it, text).isEmpty() }
            if (chosen == null && fallbackFont != null &&
                DirectEditEngine.missingChars(fallbackFont, text).isEmpty()
            ) {
                chosen = fallbackFont
            }
            if (chosen == null) {
                val probe = colFonts[col].firstOrNull() ?: fallbackFont ?: defaultFont
                val miss = if (probe != null) DirectEditEngine.missingChars(probe, text) else text
                return DirectResult.Failed("This font lacks: ${miss.ifBlank { text }}")
            }
            val size = colSizes[col] ?: rowSize
            val color = colColors[col] ?: 0xFF000000.toInt()
            val ins = DirectEditEngine.insertText(
                document, page, parsedCur, text, chosen, size, color,
                x = colB.minX, y = newBaseline, rotationDeg = 0f,
            )
            if (ins is DirectResult.Failed) return ins
            if (ins is DirectResult.Applied) {
                last = ins
                insertedAny = true
                parsedCur = ContentStreamEngine.parse(page)
            }
        }
        if (!insertedAny) return DirectResult.Failed("Enter at least one cell value inside the table columns")
        return last
    }

    // Exact baseline y of the first glyph in the row (falls back to the heuristic
    // baseline when the row has no usable glyph data).
    private fun actualBaseline(parsed: ParsedPage, row: TableRowInfo): Float? {
        for (cell in row.cells) {
            for (s in cell.slices) {
                val run = findNode(parsed.root, s.runId) ?: continue
                if (run.kind != NodeKind.TEXT) continue
                val g = run.glyphs.firstOrNull { !it.isWhitespace } ?: run.glyphs.firstOrNull() ?: continue
                val ctm = run.ctm ?: Affine.IDENTITY
                return ctm.mapY(g.textMatrix.mapX(0f, 0f), g.textMatrix.mapY(0f, 0f))
            }
        }
        return null
    }

    private fun missingFor(font: PDFont?, text: String): String {
        if (font == null) return text
        return DirectEditEngine.missingChars(font, text).ifBlank { text }
    }

    private fun baselineOfRow(row: TableRowInfo?, fallbackSize: Float): Float {
        val cell = row?.cells?.firstOrNull { it.bounds.height > 0f } ?: return 72f
        return cell.bounds.minY + cell.bounds.height * 0.25f
    }

    private fun rowFontSize(row: TableRowInfo?): Float? =
        row?.cells?.firstNotNullOfOrNull { it.style?.fontSize?.takeIf { s -> s > 0f } }

    // Vertical distance between two adjacent rows, measured from the tops of
    // their text, used as the pitch for inserting/removing a row.
    private fun rowPitch(table: TableRegion, rowIndex: Int): Float {
        val rows = table.rows
        fun top(i: Int): Float? = rows.getOrNull(i)?.cells?.maxOfOrNull { it.bounds.maxY }
            ?: rows.getOrNull(i)?.bounds?.maxY
        val fallback = max(10f, rows.getOrNull(rowIndex)?.bounds?.height ?: 12f)
        if (rows.size < 2) return max(12f, fallback * 1.35f)
        val cur = top(rowIndex) ?: return fallback
        if (rowIndex < rows.lastIndex) {
            top(rowIndex + 1)?.let { return (cur - it).coerceAtLeast(4f) }
        }
        if (rowIndex > 0) {
            top(rowIndex - 1)?.let { return (it - cur).coerceAtLeast(4f) }
        }
        return fallback
    }

    // Horizontal rules belonging to/around the table that sit below `boundaryY`.
    private fun horizontalRulesBelow(parsed: ParsedPage, table: TableRegion, boundaryY: Float): List<DrawNode> {
        val pad = 24f
        return parsed.leaves.filter { leaf ->
            if (leaf.kind != NodeKind.PATH) return@filter false
            val b = leaf.bounds ?: return@filter false
            val horizontal = b.width >= 12f && b.width >= b.height * 4f
            horizontal &&
                b.centerX >= table.bounds.minX - pad && b.centerX <= table.bounds.maxX + pad &&
                b.centerY < boundaryY
        }
    }

    // Removes one table row, pulls the rows below (and their horizontal rules)
    // up by the row pitch so the table closes the gap.
    fun deleteRow(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        semantic: SemanticPage,
        tableId: String,
        rowIndex: Int,
    ): DirectResult {
        val table = semantic.tables.firstOrNull { it.id == tableId }
            ?: return DirectResult.Failed("This table is no longer on the page")
        val row = table.rows.getOrNull(rowIndex)
            ?: return DirectResult.Failed("This table row is no longer on the page")
        if (table.rows.size <= 1) return DirectResult.Failed("A table needs at least one row")
        val pitch = rowPitch(table, rowIndex)
        val boundaryY = row.bounds.minY
        val tableIndex = semantic.tables.indexOf(table)

        val slicesToDelete = row.cells.flatMap { it.slices }
        var changed = false
        var last: DirectResult = DirectResult.NoChange
        val del = DirectEditEngine.deleteSlices(document, page, parsed, slicesToDelete)
        if (del is DirectResult.Failed) return del
        if (del is DirectResult.Applied) {
            changed = true
            last = del
        }

        val parsed2 = if (changed) ContentStreamEngine.parse(page) else parsed
        val sem2 = TextStructureAnalyzer.analyze(parsed2)
        val located = locateTable(sem2, tableId, table.bounds, tableIndex)
        val table2 = located?.second
        // The deleted row is already gone from the new analysis, so the rows
        // that were below it now start at index `rowIndex`.
        val belowRows = table2?.rows?.drop(rowIndex) ?: emptyList()
        val belowSlices = belowRows.flatMap { r -> r.cells.flatMap { it.slices } }
        val rules = table2?.let { horizontalRulesBelow(parsed2, it, boundaryY) } ?: emptyList()
        if (belowSlices.isNotEmpty() || rules.isNotEmpty()) {
            val mv = DirectEditEngine.transformSelection(
                document, page, parsed2, belowSlices, rules, Affine.translate(0f, pitch),
            )
            if (mv is DirectResult.Failed) return mv
            if (mv is DirectResult.Applied) {
                changed = true
                last = mv
            }
        }
        return if (changed) last else DirectResult.NoChange
    }

    // Inserts a copy of the selected row directly below it, pushing the rows
    // below (and their horizontal rules) down by one row pitch.
    fun duplicateRowBelow(
        document: PDDocument,
        page: PDPage,
        pageIndex: Int,
        parsed: ParsedPage,
        semantic: SemanticPage,
        tableId: String,
        rowIndex: Int,
    ): DirectResult {
        val table = semantic.tables.firstOrNull { it.id == tableId }
            ?: return DirectResult.Failed("This table is no longer on the page")
        val row = table.rows.getOrNull(rowIndex)
            ?: return DirectResult.Failed("This table row is no longer on the page")
        val rowSlices = row.cells.flatMap { it.slices }
        if (rowSlices.isEmpty()) return DirectResult.Failed("This row has no text to duplicate")
        val clip = DirectEditEngine.copyToClipboard(parsed, pageIndex, page, rowSlices, emptyList())
            ?: return DirectResult.Failed("This row's font is unavailable for copying")
        val pitch = rowPitch(table, rowIndex)
        val boundaryY = row.bounds.minY

        val belowSlices = table.rows.drop(rowIndex + 1).flatMap { r -> r.cells.flatMap { it.slices } }
        val rules = horizontalRulesBelow(parsed, table, boundaryY)
        var parsedCur = parsed
        var last: DirectResult = DirectResult.NoChange
        if (belowSlices.isNotEmpty() || rules.isNotEmpty()) {
            val mv = DirectEditEngine.transformSelection(
                document, page, parsedCur, belowSlices, rules, Affine.translate(0f, -pitch),
            )
            if (mv is DirectResult.Failed) return mv
            if (mv is DirectResult.Applied) {
                last = mv
                parsedCur = ContentStreamEngine.parse(page)
            }
        }
        val paste = DirectEditEngine.pasteClipboard(document, page, parsedCur, clip, dx = 0f, dy = -pitch)
        if (paste is DirectResult.Failed) return paste
        if (paste is DirectResult.NoChange) return last
        return paste
    }
}
