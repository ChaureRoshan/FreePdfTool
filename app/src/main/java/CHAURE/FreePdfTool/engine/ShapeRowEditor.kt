package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import kotlin.math.abs
import kotlin.math.max

// One horizontal row of vector circle/ellipse shapes (shapes whose vertical
// centres line up within a tolerance proportional to their height).
class ShapeRow(
    val index: Int,
    val leaves: List<DrawNode>,
    val centerY: Float,
    val bounds: Bounds,
) {
    val height: Float get() = leaves.maxOfOrNull { it.bounds?.height ?: 0f } ?: 0f
}

class ShapeRowLayout(
    val rows: List<ShapeRow>,
    val rowIndex: Int,
    // Vertical distance to the nearest row above / below (or a sensible default
    // when the selected row is the only row).
    val gapAbove: Float,
    val gapBelow: Float,
) {
    val row: ShapeRow get() = rows[rowIndex]
    val hasAbove: Boolean get() = rowIndex > 0
    val hasBelow: Boolean get() = rowIndex < rows.lastIndex
}

// Content-stream row operations for vector circles / ellipses, mirroring what
// TableRowEditor does for text tables: duplicate a row above/below (pushing the
// rows below the insertion point) and delete a row (pulling rows below up).
// Only detected circle/ellipse paths are shifted; raster images, text labels and
// other shapes are left untouched (reported as a known limitation).
object ShapeRowEditor {

    fun detectRows(parsed: ParsedPage): List<ShapeRow> {
        val circles = parsed.leaves
            .filter { it.pathShape != null && it.bounds != null && it.bounds.isValid }
            .sortedWith(
                compareByDescending<DrawNode> { it.bounds!!.centerY }
                    .thenBy { it.bounds!!.centerX },
            )
        if (circles.isEmpty()) return emptyList()
        val groups = ArrayList<MutableList<DrawNode>>()
        val anchorY = ArrayList<Float>()
        val anchorH = ArrayList<Float>()
        for (leaf in circles) {
            val b = leaf.bounds!!
            var placed = false
            for (i in groups.indices) {
                val tol = max(3f, 0.35f * max(anchorH[i], b.height))
                if (abs(b.centerY - anchorY[i]) <= tol) {
                    groups[i].add(leaf)
                    if (b.height > anchorH[i]) anchorH[i] = b.height
                    placed = true
                    break
                }
            }
            if (!placed) {
                groups.add(mutableListOf(leaf))
                anchorY.add(b.centerY)
                anchorH.add(b.height)
            }
        }
        val order = groups.indices.sortedByDescending { anchorY[it] }
        val rows = ArrayList<ShapeRow>(order.size)
        for ((newIndex, gi) in order.withIndex()) {
            val leaves = groups[gi].sortedBy { it.bounds!!.centerX }
            val bounds = Bounds.unionOf(leaves.map { it.bounds!! })
            val centerY = (leaves.sumOf { it.bounds!!.centerY.toDouble() } / leaves.size).toFloat()
            rows.add(ShapeRow(newIndex, leaves, centerY, bounds))
        }
        return rows
    }

    fun layout(parsed: ParsedPage, leafId: Int): ShapeRowLayout? {
        val target = parsed.leaves.firstOrNull { it.id == leafId && it.pathShape != null } ?: return null
        val rows = detectRows(parsed)
        val idx = rows.indexOfFirst { row -> row.leaves.any { it.id == target.id } }
        if (idx < 0) return null
        val row = rows[idx]
        val fallback = max(24f, row.height * 1.8f)
        val prev = rows.getOrNull(idx - 1)
        val next = rows.getOrNull(idx + 1)
        val gapBelow = when {
            next != null -> (row.centerY - next.centerY).coerceAtLeast(1f)
            prev != null -> (prev.centerY - row.centerY).coerceAtLeast(1f)
            else -> fallback
        }
        val gapAbove = when {
            prev != null -> (prev.centerY - row.centerY).coerceAtLeast(1f)
            next != null -> (row.centerY - next.centerY).coerceAtLeast(1f)
            else -> fallback
        }
        return ShapeRowLayout(rows, idx, gapAbove, gapBelow)
    }

    // Copies the row of circles/ellipses above or below itself. Rows below the
    // insertion point move by one row gap so the new row fits between them.
    fun duplicateRow(
        document: PDDocument,
        page: PDPage,
        pageIndex: Int,
        parsed: ParsedPage,
        semantic: SemanticPage,
        leafId: Int,
        above: Boolean,
    ): DirectResult {
        val lay = layout(parsed, leafId)
            ?: return DirectResult.Failed("This circle is no longer on the page")
        val row = lay.row
        val rowLeafIds = row.leaves.map { it.id }.toSet()
        val rowObjects = semantic.leaves.filter { it.leafId in rowLeafIds }
        if (rowObjects.size != rowLeafIds.size) {
            return DirectResult.Failed("This circle row cannot be copied")
        }
        val clip = DirectEditEngine.copyToClipboard(parsed, pageIndex, page, emptyList(), rowObjects)
            ?: return DirectResult.Failed("This circle row cannot be copied")
        if (clip.isEmpty) return DirectResult.Failed("This circle row cannot be copied")

        val dy = if (above) lay.gapAbove else lay.gapBelow
        val shiftIds = if (above) {
            lay.rows.drop(lay.rowIndex).flatMap { r -> r.leaves.map { it.id } }.toSet()
        } else {
            lay.rows.drop(lay.rowIndex + 1).flatMap { r -> r.leaves.map { it.id } }.toSet()
        }
        var parsedCur = parsed
        var last: DirectResult = DirectResult.NoChange
        if (shiftIds.isNotEmpty()) {
            val shiftLeaves = parsed.leaves.filter { it.id in shiftIds }
            val mv = DirectEditEngine.transformSelection(
                document, page, parsedCur, emptyList(), shiftLeaves, Affine.translate(0f, -dy),
            )
            if (mv is DirectResult.Failed) return mv
            if (mv is DirectResult.Applied) {
                last = mv
                parsedCur = ContentStreamEngine.parse(page)
            }
        }
        // Above: selected row and rows below moved down by dy, so pasting at the
        // original spot fills the freed slot above the selected row.
        // Below: rows below moved down by dy, so the copy sits in the new gap.
        val pasteDy = if (above) 0f else -dy
        val paste = DirectEditEngine.pasteClipboard(document, page, parsedCur, clip, 0f, pasteDy)
        if (paste is DirectResult.Failed) return paste
        return if (paste is DirectResult.Applied) paste else last
    }

    // Deletes every circle/ellipse in the selected row, then pulls the circle
    // rows below up by one row gap.
    fun deleteRow(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        leafId: Int,
    ): DirectResult {
        val lay = layout(parsed, leafId)
            ?: return DirectResult.Failed("This circle is no longer on the page")
        val row = lay.row
        val hasBelow = lay.hasBelow
        val del = DirectEditEngine.deleteLeaves(document, page, parsed, row.leaves.map { it.id })
        if (del is DirectResult.Failed) return del
        if (del is DirectResult.NoChange) return DirectResult.Failed("This circle is no longer on the page")
        if (!hasBelow) return del
        val parsed2 = ContentStreamEngine.parse(page)
        // Leaf ids are renumbered after the deletion, so rows below are matched
        // by their exact geometry as detected before the delete. Matching the
        // whole bounds avoids grabbing a same-row circle that sat slightly
        // lower inside the row's vertical tolerance.
        val belowBounds = lay.rows.drop(lay.rowIndex + 1)
            .flatMap { r -> r.leaves.mapNotNull { it.bounds } }
        val belowLeaves = parsed2.leaves.filter { leaf ->
            val b = leaf.bounds ?: return@filter false
            leaf.pathShape != null && b.isValid && belowBounds.any { e ->
                abs(b.minX - e.minX) <= 0.75f && abs(b.minY - e.minY) <= 0.75f &&
                    abs(b.maxX - e.maxX) <= 0.75f && abs(b.maxY - e.maxY) <= 0.75f
            }
        }
        if (belowLeaves.isEmpty()) return del
        val mv = DirectEditEngine.transformSelection(
            document, page, parsed2, emptyList(), belowLeaves, Affine.translate(0f, lay.gapBelow),
        )
        return when (mv) {
            is DirectResult.Failed -> mv
            is DirectResult.Applied -> mv
            DirectResult.NoChange -> del
        }
    }
}
