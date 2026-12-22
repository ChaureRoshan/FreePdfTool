package CHAURE.FreePdfTool.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

// What a tap can select in Direct Edit mode.
enum class SemanticKind(val key: String, val title: String) {
    WORD("word", "Word"),
    LINE("line", "Line"),
    BLOCK("block", "Paragraph"),
    TABLE("table", "Table"),
    TABLE_CELL("cell", "Cell"),
    TABLE_ROW("row", "Table row"),
    PATH("path", "Shape"),
    IMAGE("image", "Image"),
    FORM("form", "Form XObject"),
    OCR_WORD("ocr", "OCR word"),
}

enum class TextAlignment(val title: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right"),
    JUSTIFY("Justified"),
    MIXED("Mixed"),
}

// Which text/row level a tap picks.
enum class Granularity(val title: String, val short: String) {
    BLOCK("Block / paragraph", "Block"),
    LINE("Line", "Line"),
    WORD("Word", "Word"),
    ROW("Table row", "Row"),
}

// Byte range inside one text-show run. startByte/endByte index the run's
// concatenated shown bytes (ShowAtom.Str payloads in order).
class TextSlice(
    val runId: Int,
    val startByte: Int,
    val endByte: Int,
    val text: String,
) {
    val length: Int get() = endByte - startByte
}

class TextStyleInfo(
    val fontName: String,
    val fontSize: Float,
    val colorArgb: Int?,
    val bold: Boolean,
    val italic: Boolean,
    val alignment: TextAlignment? = null,
    val renderMode: Int = 0,
)

// One detected word, line, paragraph, table cell, row or drawing object.
class SemanticObject(
    val id: String,
    val kind: SemanticKind,
    val text: String,
    val bounds: Bounds,
    val slices: List<TextSlice> = emptyList(),
    val style: TextStyleInfo? = null,
    val leafId: Int? = null,
    val colorArgb: Int? = null,
    val tableId: String? = null,
    val rowIndex: Int = -1,
    val colIndex: Int = -1,
    val childrenIds: List<String> = emptyList(),
    val wordCount: Int = 0,
    // Set for vector drawing leaves that form a circle / ellipse.
    val shape: PathShape? = null,
) {
    val isText: Boolean get() = slices.isNotEmpty()
    val centerX: Float get() = bounds.centerX
    val centerY: Float get() = bounds.centerY
    val width: Float get() = bounds.width
    val height: Float get() = bounds.height

    fun copyWith(
        id: String = this.id,
        text: String = this.text,
        bounds: Bounds = this.bounds,
        slices: List<TextSlice> = this.slices,
        style: TextStyleInfo? = this.style,
        tableId: String? = this.tableId,
        rowIndex: Int = this.rowIndex,
        colIndex: Int = this.colIndex,
        childrenIds: List<String> = this.childrenIds,
        wordCount: Int = this.wordCount,
    ): SemanticObject = SemanticObject(
        id = id, kind = kind, text = text, bounds = bounds, slices = slices, style = style,
        leafId = leafId, colorArgb = colorArgb, tableId = tableId, rowIndex = rowIndex,
        colIndex = colIndex, childrenIds = childrenIds, wordCount = wordCount, shape = shape,
    )
}

class TableRowInfo(
    val index: Int,
    val objectId: String,
    val bounds: Bounds,
    val cells: List<SemanticObject>,
)

class TableRegion(
    val id: String,
    val bounds: Bounds,
    val rows: List<TableRowInfo>,
    val columnBounds: List<Bounds>,
    val ruleLeafIds: List<Int>,
)

// An OCR word on a scanned page, in PDF user space.
class OcrWordBox(
    val text: String,
    val bounds: Bounds,
    val confidence: Int = 0,
    val lineIndex: Int = -1,
)

class SemanticPage(
    val objects: List<SemanticObject>,
    val words: List<SemanticObject>,
    val lines: List<SemanticObject>,
    val blocks: List<SemanticObject>,
    val tables: List<TableRegion>,
    val ocrWords: List<SemanticObject> = emptyList(),
    val leaves: List<SemanticObject> = emptyList(),
) {
    private val byId: Map<String, SemanticObject> = objects.associateBy { it.id }

    fun byId(id: String?): SemanticObject? = if (id == null) null else byId[id]

    // What a tap at a user-space point picks for the chosen granularity.
    fun hit(granularity: Granularity, x: Float, y: Float): SemanticObject? {
        // OCR words only exist on scanned pages; they take priority there.
        if (ocrWords.isNotEmpty()) {
            ocrWords.lastOrNull { it.bounds.inflated(2f).contains(x, y) }?.let { return it }
        }
        when (granularity) {
            Granularity.WORD -> {
                hitList(words, x, y)?.let { return it }
            }
            Granularity.LINE -> {
                hitList(lines, x, y)?.let { return it }
            }
            Granularity.BLOCK -> {
                hitList(blocks, x, y)?.let { return it }
            }
            Granularity.ROW -> {
                // Rows win inside a table; prose outside a table falls back to
                // paragraphs so Row mode is still useful on ordinary pages.
                val row = tables.asSequence()
                    .flatMap { it.rows.asSequence() }
                    .mapNotNull { r -> byId(r.objectId) }
                    .filter { it.bounds.contains(x, y) }
                    .minByOrNull { it.bounds.area }
                if (row != null) return row
                hitList(blocks, x, y)?.let { return it }
            }
        }
        // Tapping a glyph in the gap between words of a line/block: fall back
        // to the finest containing text box so text is never hard to select.
        if (ocrWords.isEmpty()) {
            hitList(words, x, y)?.let { return it }
            hitList(lines, x, y)?.let { return it }
            hitList(blocks, x, y)?.let { return it }
        }
        // Then drawing objects, topmost (painted last) first.
        return leaves.asReversed().firstOrNull { leaf ->
            val b = leaf.bounds
            b.contains(x, y) && b.area < 0.85f * 612f * 792f
        }
    }

    private fun hitList(list: List<SemanticObject>, x: Float, y: Float): SemanticObject? {
        // Prefer the tightest box at the point (word inside line inside block).
        return list.asSequence()
            .filter { it.bounds.inflated(1.5f).contains(x, y) }
            .minByOrNull { it.bounds.area }
    }

    fun leavesFor(ids: Collection<String>): List<SemanticObject> =
        ids.mapNotNull { byId[it] }.filter { it.leafId != null }

    companion object {
        val EMPTY = SemanticPage(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
}

// Adds every group that touches the given ids, transitively, so selecting one
// member of a group selects (and edits) the whole group.
fun expandGroups(ids: Collection<String>, groups: List<Set<String>>): Set<String> {
    val out = LinkedHashSet(ids)
    var changed = true
    while (changed) {
        changed = false
        for (g in groups) {
            if (g.any { it in out } && !out.containsAll(g)) {
                out.addAll(g)
                changed = true
            }
        }
    }
    return out
}

// Maps semantic ids from one analysis onto the next after an edit, so the
// selection, locks and groups follow an object that was moved or re-encoded.
class SemanticReconciler(private val before: SemanticPage?, private val after: SemanticPage?) {

    private val cache = HashMap<String, String?>()
    private val claimed = HashSet<String>()

    fun map(id: String): String? = cache.getOrPut(id) { resolve(id) }

    fun mapAll(ids: Collection<String>): Set<String> {
        val out = LinkedHashSet<String>()
        for (id in ids) map(id)?.let { out.add(it) }
        return out
    }

    private fun resolve(id: String): String? {
        if (after == null) return null
        val old = before?.byId(id)
        val direct = after.byId(id)
        if (direct != null && id !in claimed) {
            if (old == null) {
                claimed.add(id)
                return id
            }
            // Same id only counts when the object is still the same kind/text
            // near where it was; otherwise identical words that were re-emitted
            // elsewhere in the stream can reuse the id.
            val dist = hypot(direct.centerX - old.centerX, direct.centerY - old.centerY)
            val tol = max(24f, max(old.width, old.height) * 0.5f)
            if (direct.kind == old.kind && direct.text == old.text && dist <= tol) {
                claimed.add(id)
                return id
            }
        }
        if (old == null) return null
        var best: SemanticObject? = null
        var bestScore = Float.MAX_VALUE
        for (cand in after.objects) {
            if (cand.kind != old.kind || cand.id in claimed) continue
            val dist = hypot(cand.centerX - old.centerX, cand.centerY - old.centerY)
            if (cand.text != old.text) {
                // Text objects change identity when their text changes; only
                // drawings (paths/images) are safe to follow by geometry alone.
                if (old.slices.isNotEmpty() || cand.slices.isNotEmpty()) continue
            }
            val size = max(1f, max(old.width, old.height))
            val score = if (cand.text == old.text) dist else dist + size * 4f
            if (dist <= size * 6f + 100f && score < bestScore) {
                bestScore = score
                best = cand
            }
        }
        val picked = best?.id
        if (picked != null) claimed.add(picked)
        return picked
    }

    private fun checkTie(id: String, kind: SemanticKind, text: String, cx: Float, cy: Float): SemanticObject? {
        return after?.objects?.firstOrNull {
            it.kind == kind && it.text == text && abs(it.centerX - cx) < 1f && abs(it.centerY - cy) < 1f && it.id !in claimed
        }
    }

    fun remember(id: String, kind: SemanticKind, text: String, cx: Float, cy: Float): String? {
        val found = checkTie(id, kind, text, cx, cy) ?: return null
        claimed.add(found.id)
        cache[id] = found.id
        return found.id
    }
}
