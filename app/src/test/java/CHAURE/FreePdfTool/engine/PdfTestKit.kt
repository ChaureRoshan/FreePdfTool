package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayOutputStream

// Builds tiny in-memory PDFs for the engine tests without touching Android
// assets: two pages resources (F1 Helvetica, F2 Helvetica-Bold), one content
// stream per supplied page.
object PdfTestKit {

    fun pdf(pages: List<String>): ByteArray {
        val objects = ArrayList<String>()
        val firstPage = 5
        val kids = pages.indices.joinToString(" ") { "${firstPage + it * 2} 0 R" }
        objects += "<< /Type /Catalog /Pages 2 0 R >>"
        objects += "<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>"
        objects += "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"
        objects += "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>"
        for ((i, content) in pages.withIndex()) {
            val pageObj = firstPage + i * 2
            val contentObj = pageObj + 1
            objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] " +
                "/Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents $contentObj 0 R >>"
            val bytes = content.toByteArray(Charsets.ISO_8859_1)
            objects += "<< /Length ${bytes.size} >>\nstream\n$content\nendstream"
        }
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = IntArray(objects.size + 1)
        for ((i, obj) in objects.withIndex()) {
            offsets[i + 1] = sb.toString().toByteArray(Charsets.ISO_8859_1).size
            sb.append("${i + 1} 0 obj\n").append(obj).append("\nendobj\n")
        }
        val xref = sb.toString().toByteArray(Charsets.ISO_8859_1).size
        sb.append("xref\n0 ${objects.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        for (i in 1..objects.size) sb.append(String.format("%010d 00000 n \n", offsets[i]))
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        sb.append("startxref\n$xref\n%%EOF")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    fun load(pages: List<String>): PDDocument = PDDocument.load(pdf(pages))

    // One horizontal Helvetica line positioned with Tm.
    fun line(x: Float, y: Float, text: String, size: Float = 12f, font: String = "F1"): String =
        "BT /$font $size Tf 1 0 0 1 $x $y Tm ($text) Tj ET\n"

    // One line with horizontal scaling (Tz percent), used to force exact widths.
    fun scaledLine(x: Float, y: Float, text: String, hScalePercent: Float, size: Float = 12f): String =
        "BT /F1 $size Tf ${String.format(java.util.Locale.US, "%.3f", hScalePercent)} Tz " +
            "1 0 0 1 $x $y Tm ($text) Tj ET\n"

    fun runs(parsed: ParsedPage): List<DrawNode> =
        parsed.leaves.filter { it.kind == NodeKind.TEXT }.flatMap { it.children }

    fun origin(run: DrawNode, glyph: GlyphBox): Pair<Float, Float> {
        val m = glyph.textMatrix.then(run.ctm ?: Affine.IDENTITY)
        return m.mapX(0f, 0f) to m.mapY(0f, 0f)
    }

    fun findGlyph(parsed: ParsedPage, ch: String): GlyphBox? {
        for (run in runs(parsed)) for (g in run.glyphs) if (!g.isWhitespace && g.text == ch) return g
        return null
    }

    fun firstGlyphOriginOf(parsed: ParsedPage, text: String): Pair<Float, Float>? {
        for (run in runs(parsed)) {
            val t = run.text ?: continue
            if (!t.contains(text)) continue
            val idx = t.indexOf(text)
            // Locate the glyph at the same character index (whitespace glyphs are
            // present in glyph lists as spaces).
            val g = run.glyphs.getOrNull(idx) ?: continue
            return origin(run, g)
        }
        return null
    }

    fun saveReload(doc: PDDocument, incremental: Boolean = false): PDDocument {
        val out = ByteArrayOutputStream()
        if (incremental) doc.saveIncremental(out) else doc.save(out)
        doc.close()
        return PDDocument.load(out.toByteArray())
    }

    fun word(semantic: SemanticPage, text: String): SemanticObject? =
        semantic.words.firstOrNull { it.text == text }

    fun boundsNear(a: Bounds, b: Bounds, tol: Float = 0.6f): Boolean =
        kotlin.math.abs(a.minX - b.minX) <= tol && kotlin.math.abs(a.minY - b.minY) <= tol &&
            kotlin.math.abs(a.maxX - b.maxX) <= tol && kotlin.math.abs(a.maxY - b.maxY) <= tol
}
