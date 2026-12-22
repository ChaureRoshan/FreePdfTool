package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.ByteArrayInputStream

// Font bytes for the offline document tools. On the device these are loaded
// from the bundled font assets (Liberation / Selawik, all OFL/Apache); unit
// tests leave them null and fall back to the PDF standard-14 Helvetica family.
class FontSources(
    val regular: ByteArray? = null,
    val bold: ByteArray? = null,
    val italic: ByteArray? = null,
    val boldItalic: ByteArray? = null,
    val mono: ByteArray? = null,
    val monoBold: ByteArray? = null,
) {
    companion object {
        val STANDARD = FontSources()
    }
}

// Lazily embedded fonts for one output document. Each PDType0Font is created
// from the byte arrays once and subset on save by PDFBox.
class DocFonts(private val doc: PDDocument, private val sources: FontSources = FontSources.STANDARD) {

    val regular: PDFont by lazy { type0(sources.regular) ?: PDType1Font.HELVETICA }
    val bold: PDFont by lazy { type0(sources.bold) ?: PDType1Font.HELVETICA_BOLD }
    val italic: PDFont by lazy { type0(sources.italic) ?: PDType1Font.HELVETICA_OBLIQUE }
    val boldItalic: PDFont by lazy { type0(sources.boldItalic) ?: PDType1Font.HELVETICA_BOLD_OBLIQUE }
    val mono: PDFont by lazy { type0(sources.mono) ?: PDType1Font.COURIER }
    val monoBold: PDFont by lazy { type0(sources.monoBold) ?: PDType1Font.COURIER_BOLD }

    private fun type0(bytes: ByteArray?): PDFont? {
        if (bytes == null) return null
        return try {
            PDType0Font.load(doc, ByteArrayInputStream(bytes))
        } catch (_: Throwable) {
            null
        }
    }

    fun font(bold: Boolean = false, italic: Boolean = false, mono: Boolean = false): PDFont =
        if (mono) (if (bold) this.monoBold else this.mono)
        else if (bold && italic) this.boldItalic
        else if (bold) this.bold
        else if (italic) this.italic
        else this.regular
}

object PdfTextUtil {

    fun argb(argb: Int): Triple<Float, Float, Float> {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return Triple(r, g, b)
    }

    fun hex(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

    fun parseColor(input: String?, fallback: Int): Int {
        val s = input?.trim()?.removePrefix("#") ?: return fallback
        return try {
            when (s.length) {
                6 -> (0xFF000000.toInt()) or s.toInt(16)
                8 -> s.toLong(16).toInt()
                3 -> {
                    val r = s[0].digitToInt(16) * 17
                    val g = s[1].digitToInt(16) * 17
                    val b = s[2].digitToInt(16) * 17
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                else -> fallback
            }
        } catch (_: Exception) {
            fallback
        }
    }

    // Replaces characters the font (or the WinAnsi standard-14 encoding) cannot
    // encode with '?', so no tool crashes on a stray emoji or unsupported glyph.
    fun safe(font: PDFont, text: String): String {
        val clean = buildString(text.length) {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                i += Character.charCount(cp)
                when {
                    cp == '\n'.code || cp == '\r'.code || cp == '\t'.code -> append(' ')
                    cp < 0x20 -> {}
                    cp == 0xA0 -> append(' ')
                    cp == 0x200B || cp == 0x200C || cp == 0x200D || cp == 0xFEFF -> {}
                    else -> appendCodePoint(cp)
                }
            }
        }
        if (clean.isEmpty()) return ""
        val sb = StringBuilder(clean.length)
        var i = 0
        while (i < clean.length) {
            val cp = clean.codePointAt(i)
            val n = Character.charCount(cp)
            i += n
            val s = String(Character.toChars(cp))
            val ok = try {
                font.encode(s)
                true
            } catch (_: Throwable) {
                false
            }
            sb.append(if (ok) s else "?")
        }
        return sb.toString()
    }

    fun width(font: PDFont, size: Float, text: String): Float {
        if (text.isEmpty()) return 0f
        val s = try {
            safe(font, text)
        } catch (_: Throwable) {
            text
        }
        return try {
            font.getStringWidth(s) / 1000f * size
        } catch (_: Throwable) {
            s.length * size * 0.52f
        }
    }

    fun isCjk(codePoint: Int): Boolean =
        codePoint in 0x2E80..0x9FFF || codePoint in 0xAC00..0xD7AF || codePoint in 0xF900..0xFAFF ||
            codePoint in 0xFF00..0xFFEF || codePoint in 0x20000..0x2FA1F
}
