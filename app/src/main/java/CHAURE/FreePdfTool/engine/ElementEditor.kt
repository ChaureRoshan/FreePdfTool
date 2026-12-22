// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import java.io.OutputStream

data class EditRequest(
    val dx: Float = 0f, val dy: Float = 0f,
    val scaleX: Float = 1f, val scaleY: Float = 1f,
    val fillArgb: Int? = null, val strokeArgb: Int? = null,
    val newText: String? = null, val fontEntryId: String? = null,
) {
    internal val moves get() = dx != 0f || dy != 0f || scaleX != 1f || scaleY != 1f
}

data class EditCaps(val canGeom: Boolean, val canFill: Boolean, val canStroke: Boolean, val canText: Boolean)

sealed interface EditResult {
    data class Applied(val tokens: List<Any>) : EditResult
    data object NoChange : EditResult
    data object Degenerate : EditResult
    data class TextEncodeFailed(val chars: String? = null) : EditResult
}

/** Prepare each patch in memory before replacing the page's contents. */
object ElementEditor {
    private val fills = setOf("f", "f*", "F", "B", "B*", "b", "b*")
    private val strokes = setOf("s", "S", "B", "B*", "b", "b*")

    fun capabilities(tokens: List<Any>, node: DrawNode): EditCaps {
        val paint = (tokens.getOrNull(node.endIndex) as? Operator)?.name
        val transformable = node.bounds != null && node.ctm?.inverse() != null
        return when (node.kind) {
            NodeKind.GROUP -> EditCaps(false, false, false, false)
            NodeKind.PATH -> EditCaps(transformable, paint in fills, paint in strokes, false)
            NodeKind.IMAGE -> EditCaps(transformable, false, false, false)
            NodeKind.TEXT -> {
                val whole = (tokens.getOrNull(node.startIndex) as? Operator)?.name == "BT"
                EditCaps(whole && transformable, node.colorArgb != null, false, !whole)
            }
        }
    }

    private fun publish(doc: PDDocument, sheet: PDPage, write: (OutputStream) -> Unit) {
        val replacement = PDStream(doc)
        replacement.createOutputStream(COSName.FLATE_DECODE).use(write)
        replacement.cosObject.setNeedToBeUpdated(true)
        sheet.setContents(replacement)
        // Incremental saves must reach the changed page even in a nested page tree.
        val visited = java.util.IdentityHashMap<COSDictionary, Boolean>()
        var current = sheet.cosObject
        while (visited.put(current, true) == null) {
            current.setNeedToBeUpdated(true)
            current = current.getDictionaryObject(COSName.PARENT) as? COSDictionary ?: break
        }
        doc.documentCatalog.cosObject.setNeedToBeUpdated(true)
    }

    fun snapshot(page: PDPage): ByteArray? = page.contents?.use { input -> input.readBytes() }

    fun restore(document: PDDocument, page: PDPage, content: ByteArray) =
        publish(document, page) { sink -> sink.write(content) }

    private fun splice(doc: PDDocument, sheet: PDPage, input: List<Any>, first: Int, last: Int,
                       patch: List<Any>): List<Any> {
        require(first in input.indices && last in first..input.lastIndex)
        val result = buildList<Any> {
            addAll(input.subList(0, first))
            addAll(patch)
            addAll(input.subList(last + 1, input.size))
        }
        publish(doc, sheet) { ContentStreamWriter(it).writeTokens(result) }
        return result
    }

    fun deleteRange(document: PDDocument, page: PDPage, tokens: List<Any>, start: Int, end: Int) =
        splice(document, page, tokens, start, end, emptyList())

    private fun MutableList<Any>.paint(value: Int?, operator: String) {
        if (value == null) return
        for (shift in 16 downTo 0 step 8) add(COSFloat((value ushr shift and 255) / 255f))
        add(Operator.getOperator(operator))
    }

    private fun localMatrix(item: DrawNode, change: EditRequest): Affine? {
        val box = item.bounds ?: return null
        val basis = item.ctm ?: return null
        val reverse = basis.inverse() ?: return null
        val pageMap = Affine(change.scaleX, 0f, 0f, change.scaleY,
            change.dx + box.minX * (1 - change.scaleX),
            change.dy + box.minY * (1 - change.scaleY))
        return basis.then(pageMap).then(reverse)
    }

    private fun missing(face: PDFont, value: String): String =
        value.codePoints().toArray().distinct().map { String(Character.toChars(it)) }
            .filter { it.isNotBlank() && runCatching { face.encode(it) }.isFailure }
            .joinToString(" ")

    private fun register(page: PDPage, face: PDFont): COSName {
        val resources = page.resources ?: PDResources().also { page.resources = it }
        val key = resources.fontNames.firstOrNull { resources.getFont(it)?.cosObject === face.cosObject }
            ?: resources.add(face)
        resources.cosObject.setNeedToBeUpdated(true)
        (resources.cosObject.getDictionaryObject(COSName.FONT) as? COSDictionary)?.setNeedToBeUpdated(true)
        return key
    }

    fun editElement(document: PDDocument, page: PDPage, tokens: List<Any>, node: DrawNode,
                    request: EditRequest, substituteFont: PDFont? = null, subScale: Float = 1f): EditResult {
        val first = node.startIndex
        val last = node.endIndex
        if (first !in tokens.indices || last !in first..tokens.lastIndex || node.kind == NodeKind.GROUP)
            return EditResult.NoChange
        val original = tokens.subList(first, last + 1)
        val patch = mutableListOf<Any>()
        if (capabilities(tokens, node).canText) {
            val value = request.newText
            if (value == null && request.fillArgb == null) return EditResult.NoChange
            patch.paint(request.fillArgb, "rg")
            if (value == null) patch.addAll(original) else {
                val face = substituteFont ?: node.font ?: return EditResult.TextEncodeFailed()
                val encoded = try { face.encode(value) } catch (_: Exception) {
                    return EditResult.TextEncodeFailed(missing(face, value))
                }
                if (original.size < 2) return EditResult.NoChange
                if (substituteFont != null) {
                    patch.addAll(listOf(register(page, face), COSFloat(subScale * node.fontSize), Operator.getOperator("Tf")))
                }
                // Preserve the two spacing operands of the double-quote operator.
                patch.addAll(original.dropLast(2))
                patch.add(COSString(encoded))
                val end = original.last()
                patch.add(if ((end as? Operator)?.name == "TJ") Operator.getOperator("Tj") else end)
                if (substituteFont != null && !node.fontResourceName.isNullOrEmpty()) {
                    patch.addAll(listOf(COSName.getPDFName(node.fontResourceName), COSFloat(node.fontSize), Operator.getOperator("Tf")))
                }
            }
            if (request.fillArgb != null) patch.paint(node.colorArgb, "rg")
        } else {
            if (!request.moves && request.fillArgb == null && request.strokeArgb == null) return EditResult.NoChange
            patch.add(Operator.getOperator("q"))
            if (request.moves) {
                val m = localMatrix(node, request) ?: return EditResult.Degenerate
                for (v in floatArrayOf(m.a, m.b, m.c, m.d, m.e, m.f)) {
                    if (!v.isFinite()) return EditResult.Degenerate
                    patch.add(COSFloat(v))
                }
                patch.add(Operator.getOperator("cm"))
            }
            if (node.kind == NodeKind.TEXT && request.fillArgb != null) {
                val starts = node.children.map { it.startIndex }.toSet()
                for (index in first..last) {
                    if (starts.contains(index)) patch.paint(request.fillArgb, "rg")
                    patch.add(tokens[index])
                }
            } else {
                patch.paint(request.strokeArgb, "RG")
                patch.paint(request.fillArgb, "rg")
                patch.addAll(original)
            }
            patch.add(Operator.getOperator("Q"))
        }
        return EditResult.Applied(splice(document, page, tokens, first, last, patch))
    }
}
