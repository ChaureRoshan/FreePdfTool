package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.PDXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

sealed class DirectResult {
    class Applied(val tokens: List<Any>) : DirectResult()
    object NoChange : DirectResult()
    class Failed(val message: String) : DirectResult()
}

enum class ZOrder { FRONT, BACK, FORWARD, BACKWARD }

sealed class TextAtom {
    class Str(val bytes: ByteArray, val text: String = "") : TextAtom()
    class Adjust(val value: Float) : TextAtom()
}

// A self-contained piece of text that can be re-emitted on any page of the
// document: the glyph bytes plus the text matrix at the first glyph and the
// source run's CTM, so page-space transforms compose exactly.
class TextPiece(
    val font: PDFont,
    val fontSize: Float,
    val colorArgb: Int?,
    val renderMode: Int,
    val atoms: List<TextAtom>,
    val matrix: Affine,
    val ctm: Affine,
    val bounds: Bounds,
    val text: String,
    val hScale: Float = 1f,
    val charSpacing: Float = 0f,
    val wordSpacing: Float = 0f,
    val rise: Float = 0f,
)

// A drawing (path or image/form) captured for the clipboard.
class LeafPiece(
    val kind: SemanticKind,
    val rawTokens: List<Any>,
    val ctm: Affine,
    val bounds: Bounds,
    val fillArgb: Int?,
    val strokeArgb: Int?,
    val xobject: PDXObject?,
)

class ClipboardContent(
    val sourcePageIndex: Int,
    val pieces: List<TextPiece>,
    val leaves: List<LeafPiece>,
    val width: Float,
    val height: Float,
    val text: String,
) {
    val isEmpty: Boolean get() = pieces.isEmpty() && leaves.isEmpty()
}

// One text replacement in a batch (used for editing a whole table row).
class TextReplacement(
    val slices: List<TextSlice>,
    val newText: String?,
    val font: PDFont? = null,
    val fontScale: Float = 1f,
    val colorArgb: Int? = null,
)

internal data class ByteSpan(val start: Int, val end: Int)
internal data class TokenEdit(val start: Int, val end: Int, val tokens: List<Any>)

// Real content-stream editing for the semantic layer: text slices are removed
// with exact TJ spacing compensation (so surrounding text does not reflow) and
// replacements are emitted as new BT..ET text objects wrapped in explicit
// CTM / color / font state. No white overlays or duplicated hidden text.
object DirectEditEngine {

    /* ======================= public operations ======================= */

    // Removes the selected text ranges. If a whole show operator disappears its
    // line-advance side effect (' and ") is preserved for the following runs.
    fun deleteSlices(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
    ): DirectResult {
        if (slices.isEmpty()) return DirectResult.NoChange
        val edits = removalEdits(parsed, slices) ?: return DirectResult.Failed(STALE)
        if (edits.isEmpty()) return DirectResult.NoChange
        val out = applyWithInsert(parsed.tokens, edits, emptyList(), parsed.tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Moves / scales / rotates text: the original bytes are lifted out of the
    // run (keeping surrounding glyphs in place) and re-emitted under the page
    // space transform, re-using each run's own font bytes so subset fonts work.
    fun transformSlices(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
        transform: Affine,
    ): DirectResult = transformSelection(document, page, parsed, slices, emptyList(), transform)

    fun recolorSlices(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
        argb: Int,
    ): DirectResult {
        if (slices.isEmpty()) return DirectResult.NoChange
        val edits = removalEdits(parsed, slices) ?: return DirectResult.Failed(STALE)
        val pieces = extractPieces(parsed, slices, colorOverride = argb, forceColor = true)
            ?: return DirectResult.Failed("This text's font is unavailable")
        if (pieces.isEmpty()) return DirectResult.NoChange
        val resources = ensureResources(page)
        val appended = emitPieceBlocks(parsed.tokens, parsed.tokens.size, pieces, Affine.IDENTITY, resources)
            ?: return DirectResult.Failed("Cannot recolor this text")
        val out = applyWithInsert(parsed.tokens, edits, appended, parsed.tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Combined transform of text slices plus drawing leaves (paths/images) in a
    // single content-stream rewrite.
    fun transformSelection(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
        leafNodes: List<DrawNode>,
        transform: Affine,
    ): DirectResult {
        if (slices.isEmpty() && leafNodes.isEmpty()) return DirectResult.NoChange
        val edits = ArrayList<TokenEdit>()
        if (slices.isNotEmpty()) {
            val textEdits = removalEdits(parsed, slices) ?: return DirectResult.Failed(STALE)
            edits.addAll(textEdits)
        }
        for (leaf in leafNodes) {
            if (!isWrappableLeaf(leaf)) return DirectResult.Failed("This object cannot be transformed")
            val c = leaf.ctm ?: return DirectResult.Failed("This object has no transform")
            val inv = c.inverse() ?: return DirectResult.Failed("Degenerate transform")
            val m = c.then(transform).then(inv)
            val raw = parsed.tokens.subList(leaf.startIndex, leaf.endIndex + 1)
            val block = ArrayList<Any>(raw.size + 16)
            block.add(Operator.getOperator("q"))
            appendAffine(block, m)
            block.add(Operator.getOperator("cm"))
            block.addAll(raw)
            block.add(Operator.getOperator("Q"))
            edits.add(TokenEdit(leaf.startIndex, leaf.endIndex, block))
        }
        val appended = ArrayList<Any>()
        if (slices.isNotEmpty()) {
            val pieces = extractPieces(parsed, slices) ?: return DirectResult.Failed("This text's font is unavailable")
            if (pieces.isNotEmpty()) {
                val resources = ensureResources(page)
                val emitted = emitPieceBlocks(parsed.tokens, parsed.tokens.size, pieces, transform, resources)
                    ?: return DirectResult.Failed("Cannot transform this element")
                appended.addAll(emitted)
            }
        }
        val out = applyWithInsert(parsed.tokens, edits, appended, parsed.tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Replaces the text of one semantic object (keeps its position, size, color
    // and font; falls back to a supplied substitute font with width scale).
    fun replaceSliceText(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
        newText: String,
        font: PDFont? = null,
        fontScale: Float = 1f,
        colorArgb: Int? = null,
    ): DirectResult = replaceTexts(
        document, page, parsed,
        listOf(TextReplacement(slices, newText, font, fontScale, colorArgb)),
    )

    // Batch replacement (table row editing): all removals and synthesized text
    // commit in one stream write.
    fun replaceTexts(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        replacements: List<TextReplacement>,
    ): DirectResult {
        if (replacements.isEmpty()) return DirectResult.NoChange
        val allSlices = replacements.flatMap { it.slices }
        if (allSlices.isEmpty()) return DirectResult.Failed(STALE)
        val edits = removalEdits(parsed, allSlices) ?: return DirectResult.Failed(STALE)
        val pieces = ArrayList<TextPiece>()
        for (rep in replacements) {
            val text = rep.newText ?: continue
            if (text.isEmpty()) continue
            val first = firstGlyphPiece(parsed, rep.slices) ?: continue
            val encodeFont = rep.font ?: first.run.font
                ?: return DirectResult.Failed("No font available to encode this text")
            val bytes = try {
                encodeFont.encode(text)
            } catch (_: Exception) {
                val miss = missingChars(encodeFont, text)
                return DirectResult.Failed(
                    if (miss.isBlank()) "This font cannot encode that text"
                    else "This font lacks: $miss",
                )
            }
            val run = first.run
            val color = rep.colorArgb ?: first.run.colorArgb ?: 0xFF000000.toInt()
            val size = first.run.fontSize * rep.fontScale
            pieces.add(
                TextPiece(
                    font = encodeFont,
                    fontSize = size,
                    colorArgb = color,
                    renderMode = 0,
                    atoms = listOf(TextAtom.Str(bytes, text)),
                    matrix = first.glyph.textMatrix,
                    ctm = run.ctm ?: Affine.IDENTITY,
                    bounds = syntheticBounds(first.glyph, encodeFont, size, text),
                    text = text,
                    hScale = run.hScale,
                    charSpacing = run.charSpacing,
                    wordSpacing = run.wordSpacing,
                    rise = run.rise,
                ),
            )
        }
        val resources = ensureResources(page)
        val appended = if (pieces.isNotEmpty()) {
            emitPieceBlocks(parsed.tokens, parsed.tokens.size, pieces, Affine.IDENTITY, resources)
                ?: return DirectResult.Failed("Cannot place the new text")
        } else emptyList()
        val out = applyWithInsert(parsed.tokens, edits, appended, parsed.tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Typesets brand-new text at a page-space point (the "Add text" tool, and
    // the way a freshly inserted table row gets its cell contents).
    fun insertText(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        text: String,
        font: PDFont,
        fontSize: Float,
        colorArgb: Int,
        x: Float,
        y: Float,
        rotationDeg: Float = 0f,
    ): DirectResult {
        if (text.isBlank()) return DirectResult.Failed("Enter some text")
        if (fontSize <= 0f) return DirectResult.Failed("Font size must be positive")
        val bytes = try {
            font.encode(text)
        } catch (_: Exception) {
            val miss = missingChars(font, text)
            return DirectResult.Failed(
                if (miss.isBlank()) "This font cannot encode that text" else "This font lacks: $miss",
            )
        }
        val matrix = Affine.rotate(rotationDeg).then(Affine.translate(x, y))
        val piece = TextPiece(
            font = font,
            fontSize = fontSize,
            colorArgb = colorArgb,
            renderMode = 0,
            atoms = listOf(TextAtom.Str(bytes, text)),
            matrix = matrix,
            ctm = Affine.IDENTITY,
            bounds = pieceBounds(matrix, Affine.IDENTITY, font, fontSize, text),
            text = text,
        )
        val resources = ensureResources(page)
        val appended = emitPieceBlocks(parsed.tokens, parsed.tokens.size, listOf(piece), Affine.IDENTITY, resources)
            ?: return DirectResult.Failed("Cannot place this text")
        val out = ArrayList<Any>(parsed.tokens.size + appended.size)
        out.addAll(parsed.tokens)
        out.addAll(appended)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Embeds a new raster image XObject into the page resources and paints it
    // once, in page space, with a `q w 0 0 h x y cm /Name Do Q` block. The
    // image is real page content, so selection/move/resize/delete all work on
    // the resulting IMAGE leaf afterwards.
    fun insertImage(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        image: PDImageXObject,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
    ): DirectResult {
        if (width <= 0f || height <= 0f) {
            return DirectResult.Failed("Image width and height must be positive")
        }
        val tokens = parsed.tokens
        val resources = ensureResources(page)
        var name: COSName? = null
        var i = 0
        while (name == null) {
            val candidate = COSName.getPDFName("ImFreePdf$i")
            i++
            if (resources.xObjectNames.none { it.name == candidate.name }) name = candidate
        }
        resources.put(name, image)
        resources.cosObject.setNeedToBeUpdated(true)
        image.cosObject.setNeedToBeUpdated(true)
        val e = ctmAt(tokens, tokens.size)
        val eInv = e.inverse() ?: return DirectResult.Failed("Degenerate page transform")
        val m = Affine(width, 0f, 0f, height, x, y).then(eInv)
        val block = ArrayList<Any>(16)
        block.add(Operator.getOperator("q"))
        appendAffine(block, m)
        block.add(Operator.getOperator("cm"))
        block.add(name)
        block.add(Operator.getOperator("Do"))
        block.add(Operator.getOperator("Q"))
        val out = ArrayList<Any>(tokens.size + block.size)
        out.addAll(tokens)
        out.addAll(block)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Copies text slices and/or drawing leaves into a clipboard snapshot that
    // can be pasted on any page of the same document.
    fun copyToClipboard(
        parsed: ParsedPage,
        pageIndex: Int,
        page: PDPage?,
        slices: List<TextSlice>,
        leaves: List<SemanticObject>,
    ): ClipboardContent? {
        val pieces = if (slices.isNotEmpty()) extractPieces(parsed, slices) ?: return null else emptyList()
        val leafPieces = ArrayList<LeafPiece>()
        for (obj in leaves) {
            val leaf = parsed.leaves.firstOrNull { it.id == obj.leafId } ?: continue
            if (!isWrappableLeaf(leaf)) continue
            val raw = ArrayList(parsed.tokens.subList(leaf.startIndex, leaf.endIndex + 1))
            var xobj: PDXObject? = null
            if (leaf.kind == NodeKind.IMAGE) {
                val name = xObjectNameOf(raw)
                if (name != null) {
                    xobj = try {
                        page?.resources?.getXObject(name)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            val fill = if (leaf.kind == NodeKind.PATH) leaf.colorArgb else null
            val stroke = if (leaf.kind == NodeKind.PATH) (leaf.strokeColorArgb ?: leaf.colorArgb) else null
            leafPieces.add(
                LeafPiece(
                    kind = if (leaf.kind == NodeKind.PATH) SemanticKind.PATH else
                        if (leaf.label == "Form") SemanticKind.FORM else SemanticKind.IMAGE,
                    rawTokens = raw,
                    ctm = leaf.ctm ?: Affine.IDENTITY,
                    bounds = leaf.bounds?.copy() ?: continue,
                    fillArgb = fill,
                    strokeArgb = stroke,
                    xobject = xobj,
                ),
            )
        }
        val allBounds = pieces.map { it.bounds } + leafPieces.map { it.bounds }
        if (allBounds.isEmpty()) return null
        val union = Bounds.unionOf(allBounds)
        val textOut = buildString {
            if (pieces.isNotEmpty()) append(pieces.joinToString("\n") { it.text })
        }
        return ClipboardContent(
            sourcePageIndex = pageIndex,
            pieces = pieces,
            leaves = leafPieces,
            width = union.width,
            height = union.height,
            text = textOut,
        )
    }

    // Pastes a clipboard onto a page, offset by (dx, dy) in page points. Text
    // keeps exact original bytes (fonts are re-registered in the destination
    // resources) and images are re-registered as XObjects.
    fun pasteClipboard(
        document: PDDocument,
        destPage: PDPage,
        destParsed: ParsedPage,
        clip: ClipboardContent,
        dx: Float = 0f,
        dy: Float = 0f,
    ): DirectResult {
        if (clip.isEmpty) return DirectResult.NoChange
        val tokens = destParsed.tokens
        val resources = ensureResources(destPage)
        val t = Affine.translate(dx, dy)
        val appended = ArrayList<Any>()
        val e = ctmAt(tokens, tokens.size)
        val eInv = e.inverse() ?: return DirectResult.Failed("Degenerate page transform")
        // Drawings first, text on top.
        for (leaf in clip.leaves) {
            val raw = remapLeafTokens(leaf, resources)
            val m = leaf.ctm.then(t).then(eInv)
            val block = ArrayList<Any>()
            block.add(Operator.getOperator("q"))
            appendAffine(block, m)
            block.add(Operator.getOperator("cm"))
            if (leaf.kind == SemanticKind.PATH) appendLeafColors(block, leaf.fillArgb, leaf.strokeArgb)
            block.addAll(raw)
            block.add(Operator.getOperator("Q"))
            appended.addAll(block)
        }
        if (clip.pieces.isNotEmpty()) {
            val emitted = emitPieceBlocks(tokens, tokens.size, clip.pieces, t, resources)
                ?: return DirectResult.Failed("Cannot paste this text")
            appended.addAll(emitted)
        }
        if (appended.isEmpty()) return DirectResult.NoChange
        val out = ArrayList<Any>(tokens.size + appended.size)
        out.addAll(tokens)
        out.addAll(appended)
        commit(document, destPage, out)
        return DirectResult.Applied(out)
    }

    // Changes paint order of selected text relative to the page's leaf objects.
    fun reorderSlices(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
        mode: ZOrder,
    ): DirectResult {
        if (slices.isEmpty()) return DirectResult.NoChange
        val edits = removalEdits(parsed, slices) ?: return DirectResult.Failed(STALE)
        val pieces = extractPieces(parsed, slices) ?: return DirectResult.Failed("This text's font is unavailable")
        if (pieces.isEmpty()) return DirectResult.NoChange
        val ownerIds = ownerLeafIds(parsed, slices)
        val leaves = parsed.leaves
        val ownerIdx = leaves.indices.filter { leaves[it].id in ownerIds }
        val tokens = parsed.tokens
        val insertAt = when (mode) {
            ZOrder.FRONT -> tokens.size
            ZOrder.BACK -> 0
            ZOrder.FORWARD -> {
                val top = ownerIdx.maxOrNull() ?: -1
                val next = leaves.indices.firstOrNull { it > top && leaves[it].id !in ownerIds }
                if (next == null) tokens.size else leaves[next].endIndex + 1
            }
            ZOrder.BACKWARD -> {
                val bottom = ownerIdx.minOrNull() ?: 1
                val prev = leaves.indices.lastOrNull { it < bottom && leaves[it].id !in ownerIds }
                if (prev == null) 0 else leaves[prev].startIndex
            }
        }
        val resources = ensureResources(page)
        val appended = emitPieceBlocks(tokens, insertAt, pieces, Affine.IDENTITY, resources)
            ?: return DirectResult.Failed("Cannot reorder this text")
        val out = applyWithInsert(tokens, edits, appended, insertAt)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Changes paint order of whole drawing leaves (paths/images).
    fun reorderLeaves(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        leafIds: List<Int>,
        mode: ZOrder,
    ): DirectResult {
        val tokens = parsed.tokens
        val leaves = parsed.leaves
        val targets = leaves.filter { it.id in leafIds && isWrappableLeaf(it) }
        if (targets.isEmpty()) return DirectResult.NoChange
        val targetIds = targets.map { it.id }.toSet()
        val targetIdx = leaves.indices.filter { leaves[it].id in targetIds }
        val insertAt = when (mode) {
            ZOrder.FRONT -> tokens.size
            ZOrder.BACK -> 0
            ZOrder.FORWARD -> {
                val top = targetIdx.maxOrNull() ?: return DirectResult.NoChange
                val next = leaves.indices.firstOrNull { it > top && leaves[it].id !in targetIds }
                if (next == null) tokens.size else leaves[next].endIndex + 1
            }
            ZOrder.BACKWARD -> {
                val bottom = targetIdx.minOrNull() ?: return DirectResult.NoChange
                val prev = leaves.indices.lastOrNull { it < bottom && leaves[it].id !in targetIds }
                if (prev == null) 0 else leaves[prev].startIndex
            }
        }
        val e = ctmAt(tokens, insertAt)
        val eInv = e.inverse() ?: return DirectResult.Failed("Degenerate page transform")
        val edits = ArrayList<TokenEdit>()
        val blocks = ArrayList<Any>()
        for (leaf in targets.sortedBy { it.startIndex }) {
            val c = leaf.ctm ?: continue
            val raw = tokens.subList(leaf.startIndex, leaf.endIndex + 1)
            val m = c.then(eInv)
            blocks.add(Operator.getOperator("q"))
            appendAffine(blocks, m)
            blocks.add(Operator.getOperator("cm"))
            if (leaf.kind == NodeKind.PATH) {
                appendLeafColors(blocks, leaf.colorArgb, leaf.strokeColorArgb ?: leaf.colorArgb)
            }
            blocks.addAll(raw)
            blocks.add(Operator.getOperator("Q"))
            edits.add(TokenEdit(leaf.startIndex, leaf.endIndex, emptyList()))
        }
        if (edits.isEmpty()) return DirectResult.NoChange
        val out = applyWithInsert(tokens, edits, blocks, insertAt)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Recolors whole drawing leaves in place (paths; images keep their pixels).
    fun recolorLeaves(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        leafIds: List<Int>,
        fillArgb: Int?,
        strokeArgb: Int?,
    ): DirectResult {
        if (fillArgb == null && strokeArgb == null) return DirectResult.NoChange
        val tokens = parsed.tokens
        val edits = ArrayList<TokenEdit>()
        for (leaf in parsed.leaves) {
            if (leaf.id !in leafIds) continue
            if (leaf.kind == NodeKind.IMAGE) continue
            val raw = tokens.subList(leaf.startIndex, leaf.endIndex + 1)
            val block = ArrayList<Any>(raw.size + 8)
            block.add(Operator.getOperator("q"))
            appendLeafColors(block, fillArgb, strokeArgb)
            block.addAll(raw)
            block.add(Operator.getOperator("Q"))
            edits.add(TokenEdit(leaf.startIndex, leaf.endIndex, block))
        }
        if (edits.isEmpty()) return DirectResult.NoChange
        val out = applyWithInsert(tokens, edits, emptyList(), tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Deletes text slices and drawing leaves (paths/images) in one rewrite.
    fun deleteSelection(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
        leafIds: List<Int>,
    ): DirectResult {
        val edits = ArrayList<TokenEdit>()
        if (slices.isNotEmpty()) {
            val textEdits = removalEdits(parsed, slices) ?: return DirectResult.Failed(STALE)
            edits.addAll(textEdits)
        }
        for (leaf in parsed.leaves) {
            if (leaf.id in leafIds && isWrappableLeaf(leaf)) {
                edits.add(TokenEdit(leaf.startIndex, leaf.endIndex, emptyList()))
            }
        }
        if (edits.isEmpty()) return DirectResult.NoChange
        val out = applyWithInsert(parsed.tokens, edits, emptyList(), parsed.tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Recolors text slices and drawing paths together in one rewrite. Images
    // keep their pixels; OCR words are patched separately by the caller.
    fun recolorSelection(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        slices: List<TextSlice>,
        leafIds: List<Int>,
        argb: Int,
    ): DirectResult {
        val edits = ArrayList<TokenEdit>()
        if (slices.isNotEmpty()) {
            val textEdits = removalEdits(parsed, slices) ?: return DirectResult.Failed(STALE)
            edits.addAll(textEdits)
        }
        for (leaf in parsed.leaves) {
            if (leaf.id !in leafIds || leaf.kind != NodeKind.PATH) continue
            val raw = parsed.tokens.subList(leaf.startIndex, leaf.endIndex + 1)
            val block = ArrayList<Any>(raw.size + 10)
            block.add(Operator.getOperator("q"))
            appendColor(block, argb, stroke = false)
            appendColor(block, argb, stroke = true)
            block.addAll(raw)
            block.add(Operator.getOperator("Q"))
            edits.add(TokenEdit(leaf.startIndex, leaf.endIndex, block))
        }
        if (edits.isEmpty()) return DirectResult.NoChange
        val pieces = if (slices.isNotEmpty()) {
            extractPieces(parsed, slices, colorOverride = argb, forceColor = true)
                ?: return DirectResult.Failed("This text's font is unavailable")
        } else emptyList()
        val resources = ensureResources(page)
        val emitted = if (pieces.isNotEmpty()) {
            emitPieceBlocks(parsed.tokens, parsed.tokens.size, pieces, Affine.IDENTITY, resources)
                ?: return DirectResult.Failed("Cannot recolor this text")
        } else emptyList()
        val out = applyWithInsert(parsed.tokens, edits, emitted, parsed.tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Drops whole drawing leaves (paths/images) from the content stream.
    fun deleteLeaves(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        leafIds: List<Int>,
    ): DirectResult {
        if (leafIds.isEmpty()) return DirectResult.NoChange
        val edits = parsed.leaves
            .filter { it.id in leafIds && isWrappableLeaf(it) }
            .map { TokenEdit(it.startIndex, it.endIndex, emptyList()) }
        if (edits.isEmpty()) return DirectResult.NoChange
        val out = applyWithInsert(parsed.tokens, edits, emptyList(), parsed.tokens.size)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    // Scanned/raster pages have no text operator to rewrite. Editing an OCR word
    // paints a background-coloured rectangle over its old pixels, then typesets
    // the replacement text on top in the requested font. The visual patch is
    // limited to the word's own bounding box.
    fun patchOcrWord(
        document: PDDocument,
        page: PDPage,
        parsed: ParsedPage,
        bounds: Bounds,
        backgroundArgb: Int,
        newText: String?,
        font: PDFont?,
        colorArgb: Int = 0xFF000000.toInt(),
        fontSize: Float? = null,
    ): DirectResult {
        if (bounds.width <= 0f || bounds.height <= 0f) return DirectResult.NoChange
        val tokens = parsed.tokens
        val resources = ensureResources(page)
        val block = ArrayList<Any>()
        block.add(Operator.getOperator("q"))
        appendColor(block, backgroundArgb, false)
        block.add(COSFloat(bounds.minX))
        block.add(COSFloat(bounds.minY))
        block.add(COSFloat(bounds.width))
        block.add(COSFloat(bounds.height))
        block.add(Operator.getOperator("re"))
        block.add(Operator.getOperator("f"))
        block.add(Operator.getOperator("Q"))
        if (!newText.isNullOrEmpty()) {
            if (font == null) return DirectResult.Failed("No font available to typeset this OCR text")
            val bytes = try {
                font.encode(newText)
            } catch (_: Exception) {
                val miss = missingChars(font, newText)
                return DirectResult.Failed(
                    if (miss.isBlank()) "This font cannot encode that text" else "This font lacks: $miss",
                )
            }
            val size = fontSize?.takeIf { it > 0f } ?: max(6f, bounds.height * 0.82f)
            val m = Affine.translate(bounds.minX, bounds.minY + bounds.height * 0.18f)
            val piece = TextPiece(
                font = font,
                fontSize = size,
                colorArgb = colorArgb,
                renderMode = 0,
                atoms = listOf(TextAtom.Str(bytes, newText)),
                matrix = m,
                ctm = Affine.IDENTITY,
                bounds = bounds.copy(),
                text = newText,
            )
            val emitted = emitPieceBlocks(tokens, tokens.size, listOf(piece), Affine.IDENTITY, resources)
                ?: return DirectResult.Failed("Cannot place the edited OCR text")
            block.addAll(emitted)
        }
        val out = ArrayList<Any>(tokens.size + block.size)
        out.addAll(tokens)
        out.addAll(block)
        commit(document, page, out)
        return DirectResult.Applied(out)
    }

    /* ======================= text run rewriting ======================= */

    // Builds token replacements for removing the given slices from their runs.
    // Returns null when a run referenced by the slices no longer exists.
    internal fun removalEdits(parsed: ParsedPage, slices: List<TextSlice>): List<TokenEdit>? {
        val byRun = LinkedHashMap<Int, MutableList<ByteSpan>>()
        for (s in slices) {
            if (s.endByte <= s.startByte) continue
            byRun.getOrPut(s.runId) { ArrayList() }.add(ByteSpan(s.startByte, s.endByte))
        }
        val edits = ArrayList<TokenEdit>()
        val tokens = parsed.tokens
        for ((runId, spans) in byRun) {
            val node = findNode(parsed.root, runId) ?: return null
            if (node.kind != NodeKind.TEXT) return null
            val merged = mergeSpans(spans)
            val replacement = rewriteRunRemove(tokens, node, merged) ?: continue
            edits.add(TokenEdit(node.startIndex, node.endIndex, replacement))
        }
        return edits.sortedBy { it.start }
    }

    private fun mergeSpans(spans: List<ByteSpan>): List<ByteSpan> {
        val sorted = spans.sortedBy { it.start }
        val out = ArrayList<ByteSpan>()
        var cur = sorted.first()
        for (i in 1 until sorted.size) {
            val s = sorted[i]
            cur = if (s.start <= cur.end) ByteSpan(cur.start, max(cur.end, s.end)) else {
                out.add(cur)
                s
            }
        }
        out.add(cur)
        return out
    }

    // Glyph origins along the run's baseline plus the final cursor position,
    // all relative to the text matrix at the start of the run, replayed from
    // the show atoms (glyph advances and TJ adjustments). This is what lets a
    // removal express the missing advance as an exact TJ number so trailing
    // text stays at its original place.
    private fun replayRun(run: DrawNode): Pair<FloatArray, Float> {
        val glyphs = run.glyphs
        val positions = FloatArray(glyphs.size + 1)
        val denom = run.fontSize * run.hScale
        var gi = 0
        var pos = 0f
        if (run.showAtoms.isEmpty()) {
            for (g in glyphs) {
                positions[gi] = pos
                pos += g.advance
                gi++
            }
            positions[glyphs.size] = pos
            return positions to pos
        }
        for (atom in run.showAtoms) {
            when (atom) {
                is ShowAtom.Adjust -> pos += -atom.value / 1000f * denom
                is ShowAtom.Str -> {
                    val aStart = atom.byteStart
                    val aEnd = aStart + atom.bytes.size
                    while (gi < glyphs.size && glyphs[gi].byteStart < aEnd) {
                        val g = glyphs[gi]
                        if (g.byteStart >= aStart) {
                            positions[gi] = pos
                            pos += g.advance
                        }
                        gi++
                    }
                }
            }
        }
        while (gi < glyphs.size) {
            positions[gi] = pos
            pos += glyphs[gi].advance
            gi++
        }
        positions[glyphs.size] = pos
        return positions to pos
    }

    internal fun runNetAdvance(run: DrawNode): Float = replayRun(run).second

    private fun rewriteRunRemove(
        tokens: List<Any>,
        run: DrawNode,
        spans: List<ByteSpan>,
    ): List<Any>? {
        if (run.endIndex >= tokens.size || run.startIndex < 0) return null
        val op = (tokens.getOrNull(run.endIndex) as? Operator)?.name ?: return null
        if (op != "Tj" && op != "TJ" && op != "'" && op != "\"") return null
        val orig = run.glyphs
        if (orig.isEmpty()) return null
        val keptIdx = orig.indices.filter { i ->
            val g = orig[i]
            spans.none { g.byteStart < it.end && g.byteEnd > it.start }
        }
        if (keptIdx.size == orig.size) return null

        // ' and " first advance to the next line; keep that side effect.
        val lineMove: List<Any> = when (op) {
            "'" -> listOf(Operator.getOperator("T*"))
            "\"" -> if (run.endIndex >= 3) listOf(
                tokens[run.endIndex - 3], Operator.getOperator("Tw"),
                tokens[run.endIndex - 2], Operator.getOperator("Tc"),
                Operator.getOperator("T*"),
            ) else listOf(Operator.getOperator("T*"))
            else -> emptyList()
        }
        val (positions, total) = replayRun(run)
        val denom = run.fontSize * run.hScale
        val arr = ArrayList<COSBase>()
        val pendingBytes = ByteArrayOutputStream()
        fun flushStr() {
            if (pendingBytes.size() > 0) {
                arr.add(COSString(pendingBytes.toByteArray()))
                pendingBytes.reset()
            }
        }
        fun addAdjust(gap: Float) {
            if (abs(gap) <= 0.012f) return
            if (denom <= 1e-5f) return
            flushStr()
            arr.add(COSFloat(-gap * 1000f / denom))
        }
        if (keptIdx.isEmpty()) {
            // The whole run goes away, but following show operators in the same
            // BT/ET inherit the text matrix, so advance the cursor to where this
            // run would have left it.
            addAdjust(total)
            if (arr.isEmpty()) return lineMove
            val arrObj = COSArray()
            arrObj.addAll(arr)
            val out = ArrayList<Any>(lineMove.size + 2)
            out.addAll(lineMove)
            out.add(arrObj)
            out.add(Operator.getOperator("TJ"))
            return out
        }

        val allBytes = runShownBytes(run)
        var prev = -1
        for (i in keptIdx) {
            val g = orig[i]
            val gap = if (prev < 0) {
                positions[i]
            } else {
                positions[i] - (positions[prev] + orig[prev].advance)
            }
            addAdjust(gap)
            if (g.byteEnd > g.byteStart && g.byteEnd <= allBytes.size) {
                pendingBytes.write(allBytes, g.byteStart, g.byteEnd - g.byteStart)
            }
            prev = i
        }
        flushStr()
        val lastKept = keptIdx.last()
        if (lastKept != orig.lastIndex) {
            // Trailing glyphs were removed: leave the cursor where the run would
            // have ended so the next operator starts at the original position.
            addAdjust(total - (positions[lastKept] + orig[lastKept].advance))
        }
        if (arr.isEmpty()) return lineMove
        val arrObj = COSArray()
        arrObj.addAll(arr)
        val out = ArrayList<Any>(lineMove.size + 2)
        out.addAll(lineMove)
        out.add(arrObj)
        out.add(Operator.getOperator("TJ"))
        return out
    }

    internal fun runShownBytes(run: DrawNode): ByteArray {
        val out = ByteArrayOutputStream()
        for (atom in run.showAtoms) {
            if (atom is ShowAtom.Str) out.write(atom.bytes)
        }
        return out.toByteArray()
    }

    // Slices specific atoms out of a run. Adjusts are kept only between two
    // kept strings, so leading/trailing kerning never shifts the fragment.
    internal fun sliceAtoms(run: DrawNode, start: Int, end: Int): List<TextAtom> {
        val out = ArrayList<TextAtom>()
        val pending = ArrayList<Float>()
        var hasKept = false
        for (atom in run.showAtoms) {
            when (atom) {
                is ShowAtom.Str -> {
                    val aStart = atom.byteStart
                    val aEnd = aStart + atom.bytes.size
                    val oStart = max(aStart, start)
                    val oEnd = kotlin.math.min(aEnd, end)
                    if (oStart < oEnd) {
                        if (hasKept) {
                            for (v in pending) out.add(TextAtom.Adjust(v))
                        }
                        pending.clear()
                        val sub = atom.bytes.copyOfRange(oStart - aStart, oEnd - aStart)
                        out.add(TextAtom.Str(sub))
                        hasKept = true
                    }
                }
                is ShowAtom.Adjust -> if (hasKept) pending.add(atom.value)
            }
        }
        return out
    }

    /* ======================= pieces ======================= */

    internal fun extractPieces(
        parsed: ParsedPage,
        slices: List<TextSlice>,
        colorOverride: Int? = null,
        forceColor: Boolean = false,
    ): List<TextPiece>? {
        val out = ArrayList<TextPiece>()
        val ordered = slices.sortedWith(compareBy({ runStart(parsed, it.runId) }, { it.startByte }))
        for (s in ordered) {
            if (s.endByte <= s.startByte) continue
            val run = findNode(parsed.root, s.runId) ?: return null
            if (run.kind != NodeKind.TEXT) return null
            val font = run.font ?: return null
            val glyphsIn = run.glyphs.filter { it.byteStart < s.endByte && it.byteEnd > s.startByte }
            if (glyphsIn.isEmpty()) continue
            val atoms = sliceAtoms(run, s.startByte, s.endByte)
            if (atoms.isEmpty()) continue
            val first = glyphsIn.firstOrNull { !it.isWhitespace } ?: glyphsIn.first()
            val bounds = Bounds.unionOf(glyphsIn.map { it.bounds })
            val color = when {
                forceColor -> colorOverride
                colorOverride != null -> colorOverride
                else -> run.colorArgb
            }
            out.add(
                TextPiece(
                    font = font,
                    fontSize = run.fontSize,
                    colorArgb = color,
                    renderMode = if (run.textRenderMode == 3) 0 else run.textRenderMode.coerceIn(0, 2),
                    atoms = atoms,
                    matrix = first.textMatrix,
                    ctm = run.ctm ?: Affine.IDENTITY,
                    bounds = bounds,
                    text = s.text,
                    hScale = run.hScale,
                    charSpacing = run.charSpacing,
                    wordSpacing = run.wordSpacing,
                    rise = run.rise,
                ),
            )
        }
        return out
    }

    private fun runStart(parsed: ParsedPage, runId: Int): Int =
        findNode(parsed.root, runId)?.startIndex ?: Int.MAX_VALUE

    private class FirstGlyph(val run: DrawNode, val glyph: GlyphBox)

    private fun firstGlyphPiece(parsed: ParsedPage, slices: List<TextSlice>): FirstGlyph? {
        val ordered = slices.filter { it.endByte > it.startByte }
            .sortedWith(compareBy({ runStart(parsed, it.runId) }, { it.startByte }))
        for (s in ordered) {
            val run = findNode(parsed.root, s.runId) ?: continue
            val glyph = run.glyphs.firstOrNull { it.byteStart < s.endByte && it.byteEnd > s.startByte } ?: continue
            return FirstGlyph(run, glyph)
        }
        return null
    }

    private fun syntheticBounds(glyph: GlyphBox, font: PDFont, fontSize: Float, text: String): Bounds {
        return pieceBounds(glyph.textMatrix, Affine.IDENTITY, font, fontSize, text)
    }

    private fun pieceBounds(matrix: Affine, ctm: Affine, font: PDFont, fontSize: Float, text: String): Bounds {
        val width = try {
            font.getStringWidth(text) / 1000f * fontSize
        } catch (_: Exception) {
            text.length * fontSize * 0.5f
        }
        val m = matrix.then(ctm)
        val b = Bounds.empty()
        val ascent = fontSize * 0.75f
        val descent = -fontSize * 0.25f
        b.include(m.mapX(0f, descent), m.mapY(0f, descent))
        b.include(m.mapX(width, descent), m.mapY(width, descent))
        b.include(m.mapX(width, ascent), m.mapY(width, ascent))
        b.include(m.mapX(0f, ascent), m.mapY(0f, ascent))
        return b
    }

    internal fun missingChars(font: PDFont, text: String): String {
        val bad = LinkedHashSet<String>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            try {
                font.encode(s)
            } catch (_: Exception) {
                if (s.isNotBlank()) bad.add(s)
            }
            i += Character.charCount(cp)
        }
        return bad.joinToString(" ")
    }

    /* ======================= emitting blocks ======================= */

    // Emits one self-contained `q <M> cm BT ... ET Q` block per piece at
    // insertionIndex. The CTM active at that point is compensated so the final
    // page-space mapping is exactly sourceCTM * transform.
    internal fun emitPieceBlocks(
        tokens: List<Any>,
        insertionIndex: Int,
        pieces: List<TextPiece>,
        transform: Affine,
        resources: PDResources,
    ): List<Any>? {
        val e = ctmAt(tokens, insertionIndex)
        val eInv = e.inverse() ?: return null
        val out = ArrayList<Any>()
        for (piece in pieces) {
            val atoms = piece.atoms.filter { a ->
                a is TextAtom.Adjust || (a is TextAtom.Str && a.bytes.isNotEmpty())
            }
            if (atoms.isEmpty()) continue
            val fontName = ensureFontResource(resources, piece.font)
            val m = piece.ctm.then(transform).then(eInv)
            val p = piece.matrix
            out.add(Operator.getOperator("q"))
            appendAffine(out, m)
            out.add(Operator.getOperator("cm"))
            out.add(Operator.getOperator("BT"))
            val mode = piece.renderMode
            if (mode != 0) {
                out.add(COSFloat(mode.toFloat()))
                out.add(Operator.getOperator("Tr"))
            }
            val color = piece.colorArgb ?: 0xFF000000.toInt()
            if (mode != 3) {
                val strokeMode = mode == 1 || mode == 5
                if (strokeMode) {
                    appendColor(out, color, stroke = true)
                } else {
                    appendColor(out, color, stroke = false)
                    if (mode == 2 || mode == 6) appendColor(out, color, stroke = true)
                }
            }
            if (piece.hScale != 1f) {
                out.add(COSFloat(piece.hScale * 100f))
                out.add(Operator.getOperator("Tz"))
            }
            if (piece.charSpacing != 0f) {
                out.add(COSFloat(piece.charSpacing))
                out.add(Operator.getOperator("Tc"))
            }
            if (piece.wordSpacing != 0f) {
                out.add(COSFloat(piece.wordSpacing))
                out.add(Operator.getOperator("Tw"))
            }
            if (piece.rise != 0f) {
                out.add(COSFloat(piece.rise))
                out.add(Operator.getOperator("Ts"))
            }
            out.add(fontName)
            out.add(COSFloat(piece.fontSize))
            out.add(Operator.getOperator("Tf"))
            appendAffine(out, p)
            out.add(Operator.getOperator("Tm"))
            if (atoms.size == 1 && atoms[0] is TextAtom.Str) {
                out.add(COSString((atoms[0] as TextAtom.Str).bytes))
                out.add(Operator.getOperator("Tj"))
            } else {
                val arr = COSArray()
                for (a in atoms) {
                    when (a) {
                        is TextAtom.Str -> arr.add(COSString(a.bytes))
                        is TextAtom.Adjust -> arr.add(COSFloat(a.value))
                    }
                }
                out.add(arr)
                out.add(Operator.getOperator("TJ"))
            }
            out.add(Operator.getOperator("ET"))
            out.add(Operator.getOperator("Q"))
        }
        return out
    }

    internal fun appendAffine(out: MutableList<Any>, m: Affine) {
        out.add(COSFloat(m.a)); out.add(COSFloat(m.b)); out.add(COSFloat(m.c))
        out.add(COSFloat(m.d)); out.add(COSFloat(m.e)); out.add(COSFloat(m.f))
    }

    internal fun appendColor(out: MutableList<Any>, argb: Int, stroke: Boolean) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        out.add(COSFloat(r)); out.add(COSFloat(g)); out.add(COSFloat(b))
        out.add(Operator.getOperator(if (stroke) "RG" else "rg"))
    }

    private fun appendLeafColors(out: MutableList<Any>, fillArgb: Int?, strokeArgb: Int?) {
        if (fillArgb != null) appendColor(out, fillArgb, stroke = false)
        if (strokeArgb != null) appendColor(out, strokeArgb, stroke = true)
    }

    internal fun ensureResources(page: PDPage): PDResources {
        return page.resources ?: PDResources().also { page.resources = it }
    }

    internal fun ensureFontResource(resources: PDResources, font: PDFont): COSName {
        for (name in resources.fontNames) {
            val existing = try {
                resources.getFont(name)
            } catch (_: Exception) {
                null
            }
            if (existing != null && existing.cosObject === font.cosObject) return name
        }
        val name = resources.add(font)
        resources.cosObject.setNeedToBeUpdated(true)
        // Flag the new font object too so incremental saves that keep the same
        // font object (no full re-embed) can still reach it.
        font.cosObject.setNeedToBeUpdated(true)
        return name
    }

    /* ======================= CTM / token helpers ======================= */

    // CTM in effect just before token `index` (or after the last token).
    fun ctmAt(tokens: List<Any>, index: Int): Affine {
        var ctm = Affine.IDENTITY
        val stack = ArrayDeque<Affine>()
        val nums = ArrayList<Float>()
        val end = index.coerceIn(0, tokens.size)
        var i = 0
        while (i < end) {
            when (val t = tokens[i]) {
                is Operator -> {
                    when (t.name) {
                        "q" -> stack.addLast(ctm)
                        "Q" -> if (stack.isNotEmpty()) ctm = stack.removeLast()
                        "cm" -> if (nums.size >= 6) {
                            val n = nums.size
                            val m = Affine(
                                nums[n - 6], nums[n - 5], nums[n - 4],
                                nums[n - 3], nums[n - 2], nums[n - 1],
                            )
                            ctm = m.then(ctm)
                        }
                    }
                    nums.clear()
                }
                is COSNumber -> nums.add(t.floatValue())
                else -> {}
            }
            i++
        }
        return ctm
    }

    // Applies token replacements and inserts `insertTokens` before original
    // token `insertAt` in one pass. Edits must not overlap each other.
    internal fun applyWithInsert(
        tokens: List<Any>,
        editsIn: List<TokenEdit>,
        insertTokens: List<Any>,
        insertAt: Int,
    ): List<Any> {
        val edits = editsIn.sortedBy { it.start }
        val at = insertAt.coerceIn(0, tokens.size)
        val out = ArrayList<Any>(tokens.size + insertTokens.size + edits.size * 2)
        var pos = 0
        var ei = 0
        var inserted = false
        while (pos <= tokens.size) {
            if (!inserted && pos == at && (ei >= edits.size || edits[ei].start >= pos)) {
                out.addAll(insertTokens)
                inserted = true
            }
            if (pos == tokens.size) break
            val edit = edits.getOrNull(ei)
            if (edit != null && pos == edit.start) {
                if (!inserted && at in (edit.start + 1)..edit.end) {
                    out.addAll(insertTokens)
                    inserted = true
                }
                out.addAll(edit.tokens)
                pos = edit.end + 1
                ei++
                continue
            }
            out.add(tokens[pos])
            pos++
        }
        if (!inserted) out.addAll(insertTokens)
        return out
    }

    private fun isWrappableLeaf(leaf: DrawNode): Boolean =
        leaf.kind == NodeKind.PATH || leaf.kind == NodeKind.IMAGE

    private fun ownerLeafIds(parsed: ParsedPage, slices: List<TextSlice>): Set<Int> {
        val runIds = slices.map { it.runId }.toSet()
        val out = HashSet<Int>()
        for (leaf in parsed.leaves) {
            if (leaf.children.any { it.id in runIds }) out.add(leaf.id)
        }
        return out
    }

    private fun xObjectNameOf(raw: List<Any>): COSName? {
        val doIdx = raw.indexOfLast { it is Operator && it.name == "Do" }
        if (doIdx >= 1) return raw[doIdx - 1] as? COSName
        return null
    }

    private fun remapLeafTokens(leaf: LeafPiece, resources: PDResources): List<Any> {
        val xobj = leaf.xobject ?: return leaf.rawTokens
        var name: COSName? = null
        for (n in resources.xObjectNames) {
            val existing = try {
                resources.getXObject(n)
            } catch (_: Exception) {
                null
            }
            if (existing != null && existing.cosObject === xobj.cosObject) {
                name = n
                break
            }
        }
        if (name == null) {
            var i = 0
            var candidate: COSName
            do {
                candidate = COSName.getPDFName("PastedX$i")
                i++
            } while (resources.xObjectNames.any { it.name == candidate.name })
            resources.put(candidate, xobj)
            resources.cosObject.setNeedToBeUpdated(true)
            name = candidate
        }
        val doIdx = leaf.rawTokens.indexOfLast { it is Operator && it.name == "Do" }
        if (doIdx < 1) return leaf.rawTokens
        val out = ArrayList(leaf.rawTokens)
        out[doIdx - 1] = name
        return out
    }

    /* ======================= commit ======================= */

    // Same incremental-save flag chain as ElementEditor: the whole
    // catalog -> pages -> page -> stream chain must be flagged or the
    // incremental writer cannot reach the new stream.
    internal fun commit(document: PDDocument, page: PDPage, tokens: List<Any>) {
        val stream = PDStream(document)
        stream.createOutputStream(COSName.FLATE_DECODE).use { out ->
            ContentStreamWriter(out).writeTokens(tokens)
        }
        clearContentsFlag(page.cosObject.getDictionaryObject(COSName.CONTENTS))
        page.setContents(stream)
        stream.cosObject.setNeedToBeUpdated(true)
        var dict: com.tom_roush.pdfbox.cos.COSDictionary? = page.cosObject
        while (dict != null) {
            dict.setNeedToBeUpdated(true)
            dict = dict.getDictionaryObject(COSName.PARENT) as? com.tom_roush.pdfbox.cos.COSDictionary
        }
        document.documentCatalog.cosObject.setNeedToBeUpdated(true)
    }

    private fun clearContentsFlag(contents: COSBase?) {
        when (contents) {
            is COSStream -> contents.setNeedToBeUpdated(false)
            is COSArray -> for (i in 0 until contents.size()) {
                (contents.getObject(i) as? COSStream)?.setNeedToBeUpdated(false)
            }
            else -> {}
        }
    }

    private const val STALE = "The selection is out of date — tap the object again"
}
