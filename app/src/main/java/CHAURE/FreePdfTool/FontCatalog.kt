// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.fontbox.ttf.TTFParser
import com.tom_roush.fontbox.ttf.TrueTypeCollection
import com.tom_roush.fontbox.ttf.TrueTypeFont
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import java.io.File
import java.util.Locale

const val AUTO_FONT_ID = "auto"
enum class FontSource { BUNDLED, SYSTEM, CUSTOM }
data class FontOption(val id: String, val displayName: String, val source: FontSource)

class FontCatalog(private val appContext: Context) {
    sealed interface FaceSource {
        data class Asset(val path: String) : FaceSource
        data class FileFace(val file: File) : FaceSource
    }
    data class MatchExplain(val original: String, val step: String, val match: String?,
                            val confident: Boolean, val detail: String?)
    private data class Record(val option: FontOption, val location: FaceSource)
    private val imports = appContext.filesDir.resolve("fonts")
    private val available = linkedMapOf<String, Record>()
    private val embedded = mutableMapOf<String, PDFont>()
    private var owner: PDDocument? = null
    private val profiles = mutableMapOf<String, FloatArray>()
    private val probe = "WMijAa0n9pTrm"

    init {
        appContext.assets.list("fonts").orEmpty().sorted().filter { it.endsWith(".ttf", true) }.forEach {
            index(it, FontSource.BUNDLED, FaceSource.Asset("fonts/" + it))
        }
        scan(File("/system/fonts"), FontSource.SYSTEM)
        scan(imports, FontSource.CUSTOM)
    }

    private fun scan(folder: File, source: FontSource) {
        folder.listFiles().orEmpty().sortedBy { it.name }.forEach { f ->
            if (f.isFile && f.canRead() && f.extension.lowercase() in setOf("ttf", "ttc"))
                index(f.name, source, FaceSource.FileFace(f))
        }
    }

    @Synchronized private fun index(name: String, source: FontSource, face: FaceSource) {
        val stem = name.substringBeforeLast('.')
        val key = when (source) {
            FontSource.BUNDLED -> "bundled:" + stem
            FontSource.SYSTEM -> "system:" + (face as FaceSource.FileFace).file.absolutePath
            FontSource.CUSTOM -> "custom:" + name
        }
        val label = stem.replace('-', ' ').replace('_', ' ')
        available[key] = Record(FontOption(key, label, source), face)
    }

    @Synchronized fun options() = available.values.map { it.option }
    @Synchronized fun faceFor(id: String): FaceSource? = available[id]?.location?.takeUnless {
        it is FaceSource.FileFace && it.file.extension.equals("ttc", true)
    }
    fun autoMatchFace(original: PDFont?) = autoMatchId(original)?.let(::faceFor)

    @Synchronized fun resolve(doc: PDDocument, id: String): PDFont? {
        if (doc !== owner) {
            embedded.clear()
            owner = doc
        }
        embedded[id]?.let { return it }
        val face = available[id]?.location ?: return null
        return runCatching {
            when (face) {
                is FaceSource.Asset -> appContext.assets.open(face.path).use {
                    PDType0Font.load(doc, it, false).also { font -> embedded[id] = font }
                }
                is FaceSource.FileFace -> {
                    val file = face.file
                    if (file.extension.equals("ttc", true)) {
                        val collection = TrueTypeCollection(file)
                        var selected: TrueTypeFont? = null
                        collection.processAllFonts { if (selected == null) selected = it }
                        PDType0Font.load(doc, requireNotNull(selected), true)
                    } else {
                        val large = file.length() > 4194304L
                        file.inputStream().use { PDType0Font.load(doc, it, large) }
                            .also { if (!large) embedded[id] = it }
                    }
                }
            }
        }.getOrNull()
    }

    // Measure actual installed faces instead of relying on a fixed width table.
    @Synchronized private fun widths(key: String): FloatArray? {
        val font = available[key]?.location as? FaceSource.Asset ?: return null
        return runCatching {
            profiles.getOrPut(key) {
                appContext.assets.open(font.path).use { input ->
                    TTFParser().parse(input).use { ttf ->
                        val cmap = ttf.unicodeCmapLookup
                        FloatArray(probe.length) { i ->
                            ttf.getAdvanceWidth(cmap.getGlyphId(probe[i].code)) * 1000f / ttf.unitsPerEm
                        }
                    }
                }
            }
        }.getOrNull()
    }

    private fun metrics(original: PDFont?, key: String): Pair<Float, Float>? {
        original ?: return null
        val reference = widths(key) ?: return null
        val ratios = probe.indices.mapNotNull { i ->
            val width = runCatching { original.getStringWidth(probe[i].toString()) }.getOrNull()
            if (width != null && width > 0 && reference[i] > 0) width / reference[i] else null
        }.sorted()
        if (ratios.size < 4) return null
        val median = ratios[ratios.size / 2]
        return median.coerceIn(.5f, 2f) to ratios.map { kotlin.math.abs(it - median) }.average().toFloat()
    }
    fun widthScale(original: PDFont?, id: String) = metrics(original, id)?.first ?: 1f

    private val separators = Regex("[^a-z0-9]")
    private val styles = Regex("(bold|italic|oblique|regular|medium|psmt|mt|ps)+$")
    private fun family(name: String) = name.lowercase(Locale.ROOT)
        .replace(separators, "").replace(styles, "")

    private val aliases = mapOf(
        "arial" to "LiberationSans", "helvetica" to "LiberationSans",
        "times" to "LiberationSerif", "timesnewroman" to "LiberationSerif",
        "courier" to "LiberationMono", "couriernew" to "LiberationMono",
        "calibri" to "Carlito", "cambria" to "Caladea", "segoeui" to "Selawik",
        "georgia" to "Gelasio", "avantgarde" to "URWGothic", "bookman" to "URWBookman",
        "palatino" to "P052", "zapfchancery" to "Z003", "newcenturyschlbk" to "C059"
    )
    fun explainMatch(original: PDFont?): MatchExplain {
        val desc = runCatching { original?.fontDescriptor }.getOrNull()
        val name = (desc?.fontName ?: runCatching { original?.name }.getOrNull()).orEmpty().substringAfterLast('+')
        val key = family(name)
        val bold = name.contains("bold", true) || desc?.isForceBold == true || (desc?.fontWeight ?: 0f) >= 600 ||
            key.startsWith("cmb")
        val italic = desc?.isItalic == true || Regex("italic|oblique|^cmti", RegexOption.IGNORE_CASE).containsMatchIn(name)
        val style = when {
            bold && italic -> "BoldItalic"
            bold -> "Bold"
            italic -> "Italic"
            else -> "Regular"
        }
        val candidates = options()
        val wanted = when {
            key.startsWith("cmtt") -> "LatinModernMono"
            key.startsWith("cmss") -> "LatinModernSans"
            key.matches(Regex("cm(r|bx|ti|sl|b)[0-9]+")) -> "LatinModernRoman"
            else -> aliases[key] ?: key
        }
        val normalized = family(wanted)
        val exact = candidates.filter { normalized.isNotBlank() && family(it.displayName) == normalized }
            .minByOrNull { option ->
                val label = option.displayName.lowercase()
                (if (label.contains("bold") != bold) 2 else 0) +
                    (if (label.contains("italic") != italic) 1 else 0)
            }
        if (exact != null) return MatchExplain(name, "family", exact.id, true, exact.displayName)
        val fallback = when {
            desc?.isFixedPitch == true -> "LiberationMono"
            desc?.isSerif == true || desc?.isSymbolic == true -> "LiberationSerif"
            else -> "LiberationSans"
        }
        val shortlist = listOf(fallback, "LiberationSans", "LiberationMono", "LiberationSerif", "Carlito", "Caladea")
            .distinct().map { "bundled:" + it + "-" + style }
        val best = shortlist.mapNotNull { id -> metrics(original, id)?.let { id to it.second } }.minByOrNull { it.second }
        val measured = best != null && best.second < .08f
        return MatchExplain(name, if (measured) "metrics" else "classification",
            if (measured) best?.first else shortlist.first(), false, style)
    }
    fun autoMatchId(original: PDFont?) = explainMatch(original).match
    fun confidentMatchId(original: PDFont?) = explainMatch(original).takeIf { it.confident }?.match

    @Synchronized fun importFont(uri: Uri): Boolean {
        val resolver = appContext.contentResolver
        val label = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: "Imported.ttf"
        val stem = label.substringBeforeLast('.').filter { it.isLetterOrDigit() || it in " _-" }.take(80).ifBlank { "Font" }
        imports.mkdirs()
        val temp = runCatching { File.createTempFile("face", ".tmp", imports) }.getOrNull() ?: return false
        return try {
            resolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } } ?: return false
            val collection = temp.inputStream().use { it.readNBytesCompat() == "ttcf" }
            if (collection) TrueTypeCollection(temp).use { faces ->
                var count = 0
                faces.processAllFonts { count++ }
                require(count > 0)
            } else TTFParser().parse(temp).use { require(it.numberOfGlyphs > 0) }
            val ext = if (collection) ".ttc" else ".ttf"
            var destination = imports.resolve(stem + ext)
            var suffix = 1
            while (destination.exists()) destination = imports.resolve(stem + "-" + suffix++ + ext)
            check(temp.renameTo(destination))
            index(destination.name, FontSource.CUSTOM, FaceSource.FileFace(destination))
            true
        } catch (_: Exception) { false } finally { temp.delete() }
    }

    private fun java.io.InputStream.readNBytesCompat(): String {
        val bytes = ByteArray(4)
        java.io.DataInputStream(this).readFully(bytes)
        return String(bytes, Charsets.US_ASCII)
    }
}
