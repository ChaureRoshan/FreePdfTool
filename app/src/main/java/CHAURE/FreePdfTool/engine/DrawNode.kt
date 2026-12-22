// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.pdmodel.font.PDFont

enum class NodeKind { GROUP, TEXT, PATH, IMAGE }

// Vector path shapes recognised from their path construction operators.
// Classification happens in the path's own (pre-CTM) coordinate space.
enum class PathShape { CIRCLE, ELLIPSE }

// One shown glyph with its page-space quad bounds and baseline advance. byteStart /
// byteEnd index the run's concatenated shown bytes so a word can be carved back out
// of a Tj/TJ operator when it has to be moved, deleted or duplicated on its own.
class GlyphBox(
    val text: String,
    val bounds: Bounds,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val byteStart: Int,
    val byteEnd: Int,
    val isWhitespace: Boolean,
    // Advance in text-space units (font size, spacing and Tz already applied)
    // and the text matrix in effect at this glyph's origin, so a copied slice
    // can be re-emitted at its exact place and removed slices can be replaced
    // by a matching TJ gap adjustment.
    val advance: Float = 0f,
    val textMatrix: Affine = Affine.IDENTITY,
)

// One element of a Tj/TJ show operator, kept alongside the glyphs so a run can be
// split at a glyph boundary without decoding it again.
sealed class ShowAtom {
    class Str(val bytes: ByteArray, val byteStart: Int) : ShowAtom()
    class Adjust(val value: Float) : ShowAtom()
}

/** IDs are local to the parsed page. Both ends of the token interval are inclusive. */
class DrawNode(
    val id: Int, val kind: NodeKind,
    val label: String, val detail: String,
    val startIndex: Int, val endIndex: Int,
    val bounds: Bounds?, val colorArgb: Int?,
    val raw: String, val children: List<DrawNode>,
    val text: String? = null, val ctm: Affine? = null,
    val font: PDFont? = null, val fontResourceName: String? = null, val fontSize: Float = 0f,
    val colorSpace: String? = null,
    val glyphs: List<GlyphBox> = emptyList(),
    val effMatrix: Affine? = null,
    val showAtoms: List<ShowAtom> = emptyList(),
    val textRenderMode: Int = 0,
    val strokeWidth: Float? = null,
    val pathShape: PathShape? = null,
    val hScale: Float = 1f,
    val charSpacing: Float = 0f,
    val wordSpacing: Float = 0f,
    val rise: Float = 0f,
    val strokeColorArgb: Int? = null,
) {
    fun glyphsDeep(): List<GlyphBox> {
        if (kind != NodeKind.TEXT || children.isEmpty()) return glyphs
        return buildList {
            visitObjects(this@DrawNode) { if (it.children.isEmpty()) addAll(it.glyphs) }
        }
    }
}

class ParsedPage(val tokens: List<Any>, val root: DrawNode, val leaves: List<DrawNode>)

private inline fun visitObjects(root: DrawNode, action: (DrawNode) -> Unit) {
    val stack = ArrayDeque<DrawNode>()
    stack.addLast(root)
    while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        action(current)
        for (index in current.children.indices.reversed()) stack.addLast(current.children[index])
    }
}

fun findNode(node: DrawNode, id: Int?): DrawNode? {
    id ?: return null
    visitObjects(node) { if (it.id == id) return it }
    return null
}

fun collectGroupIds(node: DrawNode, into: MutableSet<Int> = mutableSetOf()): Set<Int> =
    into.apply { visitObjects(node) { if (it.kind == NodeKind.GROUP) add(it.id) } }
