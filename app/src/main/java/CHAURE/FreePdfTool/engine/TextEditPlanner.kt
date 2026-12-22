package CHAURE.FreePdfTool.engine

// Result of turning a text edit into per-line targets.
class TextEditPlan(
    val lines: List<SemanticObject>,
    val texts: List<String>,
)

// Pure planning for direct text editing: slice de-duplication and splitting an
// edited string across the detected lines of the selected object.
object TextEditPlanner {

    // Removes nested/overlapping slices inside the same run, keeping the widest
    // span so a block + its lines + words are not rewritten several times.
    fun dedupeSlices(raw: List<TextSlice>): List<TextSlice> {
        val out = ArrayList<TextSlice>()
        for ((_, list) in raw.filter { it.endByte > it.startByte }.groupBy { it.runId }) {
            val accepted = ArrayList<TextSlice>()
            for (s in list.sortedByDescending { it.length }) {
                if (accepted.any { it.startByte <= s.startByte && s.endByte <= it.endByte }) continue
                accepted.add(s)
            }
            accepted.sortBy { it.startByte }
            out.addAll(accepted)
        }
        return out.sortedWith(compareBy<TextSlice> { it.runId }.thenBy { it.startByte })
    }

    // The line-level objects that make up the object: other kinds edit as a
    // single target; a multi-line paragraph splits into its detected lines.
    fun linesFor(semantic: SemanticPage, obj: SemanticObject, parsed: ParsedPage): List<SemanticObject> {
        if (obj.kind != SemanticKind.BLOCK) return listOf(obj)
        val lines = semantic.lines.filter { line ->
            line.slices.any { s ->
                obj.slices.any { o -> o.runId == s.runId && o.startByte < s.endByte && s.startByte < o.endByte }
            }
        }
        if (lines.size <= 1) return listOf(obj)
        return lines.sortedWith(
            compareByDescending<SemanticObject> { it.bounds.centerY }
                .thenBy { it.bounds.minX },
        )
    }

    // Splits newText across lines: one part per line, extra lines fold into the
    // last target with a space, missing parts clear the remaining lines.
    fun plan(semantic: SemanticPage, obj: SemanticObject, parsed: ParsedPage, newText: String): TextEditPlan {
        val lines = linesFor(semantic, obj, parsed)
        val parts = newText.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val texts = ArrayList<String>(lines.size)
        for (i in lines.indices) {
            val text = if (i < lines.size - 1) {
                parts.getOrNull(i)?.trimEnd() ?: ""
            } else {
                parts.subList(i, parts.size).joinToString(" ") { it.trimEnd() }.trim()
            }
            texts.add(text)
        }
        return TextEditPlan(lines, texts)
    }
}
