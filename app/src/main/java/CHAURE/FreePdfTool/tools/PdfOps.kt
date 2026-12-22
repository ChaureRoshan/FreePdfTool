package CHAURE.FreePdfTool.tools

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBuffer
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class PageSlot(val title: String) {
    TOP_LEFT("Top left"), TOP_CENTER("Top center"), TOP_RIGHT("Top right"),
    BOTTOM_LEFT("Bottom left"), BOTTOM_CENTER("Bottom center"), BOTTOM_RIGHT("Bottom right"),
}

enum class CompressLevel(val title: String, val scale: Float, val quality: Float) {
    LIGHT("Light", 1f, 0.82f),
    MEDIUM("Medium", 0.75f, 0.62f),
    HEAVY("Heavy", 0.50f, 0.45f),
}

enum class ColorEffect(val title: String) {
    INVERT("Dark / invert"), GRAYSCALE("Grayscale"), SEPIA("Sepia"),
}

enum class WatermarkLayout(val title: String) {
    CENTER("Center"), TILED("Tiled"), CORNER("Bottom-right corner"),
}

data class WatermarkSpec(
    val text: String = "",
    val imageBytes: ByteArray? = null,
    val opacity: Float = 0.18f,
    val rotationDeg: Float = -35f,
    val fontSize: Float = 46f,
    val colorArgb: Int = 0xFF4B5563.toInt(),
    val layout: WatermarkLayout = WatermarkLayout.CENTER,
    val imageWidthFraction: Float = 0.35f,
)

data class PageNumberSpec(
    val format: String = "{n} / {total}",
    val startAt: Int = 1,
    val fontSize: Float = 9f,
    val colorArgb: Int = 0xFF4B5563.toInt(),
    val slot: PageSlot = PageSlot.BOTTOM_CENTER,
    val margin: Float = 28f,
    val pages: String = "",
    val bold: Boolean = false,
)

data class HeaderFooterSpec(
    val headerText: String = "",
    val footerText: String = "",
    val headerAlign: FlowAlign = FlowAlign.CENTER,
    val footerAlign: FlowAlign = FlowAlign.CENTER,
    val fontSize: Float = 9f,
    val colorArgb: Int = 0xFF4B5563.toInt(),
    val margin: Float = 26f,
    val skipFirst: Boolean = false,
    val pages: String = "",
)

data class PagePlacement(val sourceIndex: Int, val rotationDelta: Int = 0)

data class CropResizeSpec(
    val cropLeft: Float = 0f,
    val cropBottom: Float = 0f,
    val cropRight: Float = 0f,
    val cropTop: Float = 0f,
    val targetWidth: Float? = null,
    val targetHeight: Float? = null,
    val stretch: Boolean = false,
)

data class PdfPermissions(
    val allowPrint: Boolean = true,
    val allowCopy: Boolean = true,
    val allowModify: Boolean = true,
    val allowAnnotate: Boolean = true,
    val allowFillForms: Boolean = true,
    val allowAssemble: Boolean = true,
)

data class PrivacyFinding(val severity: String, val label: String, val detail: String)

data class PrivacyReport(
    val pageCount: Int,
    val findings: List<PrivacyFinding>,
    val info: Map<String, String>,
) {
    val riskCount: Int get() = findings.count { it.severity == "HIGH" }
    val mediumCount: Int get() = findings.count { it.severity == "MEDIUM" }
}

data class RepairResult(
    val bytes: ByteArray,
    val strategy: String,
    val pageCount: Int,
    val warning: String? = null,
)

data class FingerprintInfo(val traceId: String, val recipient: String, val source: String)

object PdfOps {

    /* ======================= basics ======================= */

    fun load(bytes: ByteArray): PDDocument = PDDocument.load(bytes)

    fun save(doc: PDDocument): ByteArray {
        val out = ByteArrayOutputStream()
        doc.save(out)
        return out.toByteArray()
    }

    fun zipFiles(entries: List<Pair<String, ByteArray>>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /* ======================= merge / split / organize ======================= */

    fun merge(pdfs: List<ByteArray>): ByteArray {
        require(pdfs.isNotEmpty()) { "Add at least one PDF to merge" }
        if (pdfs.size == 1) return pdfs[0]
        val merger = PDFMergerUtility()
        for (p in pdfs) merger.addSource(ByteArrayInputStream(p))
        val out = ByteArrayOutputStream()
        merger.destinationStream = out
        merger.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly())
        return out.toByteArray()
    }

    // 1-based page specification: "1-3, 5, 8-" (empty = all pages).
    fun parsePageList(spec: String, pageCount: Int): List<Int> {
        if (pageCount <= 0) throw IllegalArgumentException("The PDF has no pages")
        val s = spec.trim()
        if (s.isEmpty()) return (0 until pageCount).toList()
        val out = ArrayList<Int>()
        for (raw in s.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }) {
            val dash = raw.indexOf('-')
            if (dash > 0) {
                val a = raw.substring(0, dash).trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid range '$raw'")
                val tail = raw.substring(dash + 1).trim()
                val b = if (tail.isEmpty()) pageCount else tail.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid range '$raw'")
                if (a < 1 || b < a || b > pageCount) {
                    throw IllegalArgumentException("Range '$raw' is outside 1–$pageCount")
                }
                for (i in a..b) out.add(i - 1)
            } else {
                val n = raw.toIntOrNull() ?: throw IllegalArgumentException("Invalid page '$raw'")
                if (n < 1 || n > pageCount) throw IllegalArgumentException("Page $n is outside 1–$pageCount")
                out.add(n - 1)
            }
        }
        if (out.isEmpty()) throw IllegalArgumentException("Select at least one page")
        return out
    }

    fun extractPages(bytes: ByteArray, indices: List<Int>): ByteArray {
        require(indices.isNotEmpty()) { "Select at least one page" }
        load(bytes).use { src ->
            if (src.numberOfPages == 0) throw IOException("The PDF has no pages")
            for (i in indices) {
                if (i !in 0 until src.numberOfPages) throw IllegalArgumentException("Page ${i + 1} does not exist")
            }
            PDDocument().use { dst ->
                for (i in indices) dst.importPage(src.getPage(i))
                return save(dst)
            }
        }
    }

    fun splitEachPage(bytes: ByteArray): List<Pair<String, ByteArray>> {
        load(bytes).use { src ->
            val n = src.numberOfPages
            if (n == 0) throw IOException("The PDF has no pages")
            val out = ArrayList<Pair<String, ByteArray>>()
            for (i in 0 until n) {
                PDDocument().use { dst ->
                    dst.importPage(src.getPage(i))
                    out.add("page_${(i + 1).toString().padStart(3, '0')}.pdf" to save(dst))
                }
            }
            return out
        }
    }

    fun rotatePages(bytes: ByteArray, indices: List<Int>, degrees: Int): ByteArray {
        load(bytes).use { doc ->
            val n = doc.numberOfPages
            val targets = indices.ifEmpty { (0 until n).toList() }
            for (i in targets) {
                val page = doc.getPage(i)
                page.rotation = (((page.rotation + degrees) % 360) + 360) % 360
            }
            return save(doc)
        }
    }

    fun organizePages(bytes: ByteArray, placements: List<PagePlacement>): ByteArray {
        require(placements.isNotEmpty()) { "Keep at least one page" }
        load(bytes).use { src ->
            val n = src.numberOfPages
            PDDocument().use { dst ->
                for (p in placements) {
                    if (p.sourceIndex !in 0 until n) throw IllegalArgumentException("Source page out of range")
                    val page = dst.importPage(src.getPage(p.sourceIndex))
                    if (p.rotationDelta != 0) {
                        page.rotation = (((page.rotation + p.rotationDelta) % 360) + 360) % 360
                    }
                }
                return save(dst)
            }
        }
    }

    /* ======================= crop / resize ======================= */

    private fun rewritePageContent(doc: PDDocument, page: PDPage, prefix: String, suffix: String) {
        val old = page.contents?.use { it.readBytes() } ?: ByteArray(0)
        val head = (prefix + "\n").toByteArray(Charsets.ISO_8859_1)
        val tail = ("\n" + suffix).toByteArray(Charsets.ISO_8859_1)
        val combined = ByteArray(head.size + old.size + tail.size)
        System.arraycopy(head, 0, combined, 0, head.size)
        System.arraycopy(old, 0, combined, head.size, old.size)
        System.arraycopy(tail, 0, combined, head.size + old.size, tail.size)
        page.setContents(PDStream(doc, ByteArrayInputStream(combined), COSName.FLATE_DECODE))
    }

    fun cropAndResize(bytes: ByteArray, spec: CropResizeSpec): ByteArray {
        load(bytes).use { doc ->
            for (page in doc.pages) {
                val mb = page.mediaBox
                val baseX = mb.lowerLeftX
                val baseY = mb.lowerLeftY
                val baseW = mb.width
                val baseH = mb.height
                val x0 = baseX + spec.cropLeft
                val y0 = baseY + spec.cropBottom
                val x1 = baseX + baseW - spec.cropRight
                val y1 = baseY + baseH - spec.cropTop
                val cw = x1 - x0
                val ch = y1 - y0
                if (cw < 5f || ch < 5f) throw IllegalArgumentException("Crop margins are larger than the page")
                val tw = spec.targetWidth
                val th = spec.targetHeight
                if (tw == null || th == null) {
                    page.cropBox = PDRectangle(x0, y0, cw, ch)
                } else {
                    if (tw < 18f || th < 18f) throw IllegalArgumentException("Target size is too small")
                    val sx: Float
                    val sy: Float
                    if (spec.stretch) {
                        sx = tw / cw
                        sy = th / ch
                    } else {
                        sx = min(tw / cw, th / ch)
                        sy = sx
                    }
                    val tx = (tw - cw * sx) / 2f - x0 * sx
                    val ty = (th - ch * sy) / 2f - y0 * sy
                    rewritePageContent(
                        doc, page,
                        String.format(Locale.US, "q %.5f 0 0 %.5f %.4f %.4f cm", sx, sy, tx, ty),
                        "Q",
                    )
                    page.mediaBox = PDRectangle(0f, 0f, tw, th)
                    page.cropBox = PDRectangle(0f, 0f, tw, th)
                }
            }
            return save(doc)
        }
    }

    /* ======================= watermarks / numbers / headers ======================= */

    private fun drawRotatedText(
        cs: PDPageContentStream,
        font: com.tom_roush.pdfbox.pdmodel.font.PDFont,
        size: Float,
        text: String,
        cx: Float,
        cy: Float,
        rotationDeg: Float,
        alreadyBegun: Boolean = false,
    ) {
        val safe = PdfTextUtil.safe(font, text)
        val w = PdfTextUtil.width(font, size, safe)
        val rad = Math.toRadians(rotationDeg.toDouble())
        val csR = cos(rad).toFloat()
        val sn = sin(rad).toFloat()
        val half = w / 2f
        val vertical = size * 0.34f
        // Baseline start so the text's visual centre lands on (cx, cy).
        val bx = cx - csR * half + sn * vertical
        val by = cy - sn * half - csR * vertical
        if (!alreadyBegun) cs.beginText()
        cs.setFont(font, size)
        cs.setTextMatrix(Matrix.getRotateInstance(rad, bx, by))
        cs.showText(safe)
        if (!alreadyBegun) cs.endText()
    }

    fun addWatermark(bytes: ByteArray, spec: WatermarkSpec, sources: FontSources = FontSources.STANDARD): ByteArray {
        val text = spec.text.trim()
        if (text.isEmpty() && spec.imageBytes == null) throw IllegalArgumentException("Enter watermark text or choose an image")
        load(bytes).use { doc ->
            val fonts = DocFonts(doc, sources)
            val font = fonts.bold
            val (cr, cg, cb) = PdfTextUtil.argb(spec.colorArgb)
            val opacity = spec.opacity.coerceIn(0.02f, 1f)
            var image: PDImageXObject? = null
            if (spec.imageBytes != null) {
                image = runCatching { PDImageXObject.createFromByteArray(doc, spec.imageBytes!!, "watermark") }.getOrNull()
                    ?: throw IllegalArgumentException("Unsupported watermark image (use PNG or JPG)")
            }
            for (page in doc.pages) {
                val box = page.mediaBox
                val pw = box.width
                val ph = box.height
                val ox = box.lowerLeftX
                val oy = box.lowerLeftY
                val gs = PDExtendedGraphicsState()
                gs.setStrokingAlphaConstant(opacity)
                gs.setNonStrokingAlphaConstant(opacity)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.setGraphicsStateParameters(gs)
                    cs.setNonStrokingColor(cr, cg, cb)
                    if (image != null) {
                        val aspect = image.height.toFloat() / max(1, image.width)
                        when (spec.layout) {
                            WatermarkLayout.CENTER -> {
                                val iw = pw * spec.imageWidthFraction.coerceIn(0.05f, 1f)
                                val ih = iw * aspect
                                cs.drawImage(image, ox + (pw - iw) / 2f, oy + (ph - ih) / 2f, iw, ih)
                            }
                            WatermarkLayout.CORNER -> {
                                val iw = pw * spec.imageWidthFraction.coerceIn(0.05f, 0.6f)
                                val ih = iw * aspect
                                cs.drawImage(image, ox + pw - iw - 20f, oy + 20f, iw, ih)
                            }
                            WatermarkLayout.TILED -> {
                                val iw = pw * spec.imageWidthFraction.coerceIn(0.05f, 0.4f)
                                val ih = iw * aspect
                                var y = oy + ih * 0.25f
                                while (y < oy + ph) {
                                    var x = ox + iw * 0.25f
                                    while (x < ox + pw) {
                                        cs.drawImage(image, x, y, iw, ih)
                                        x += iw * 1.6f
                                    }
                                    y += ih * 1.8f
                                }
                            }
                        }
                    } else {
                        when (spec.layout) {
                            WatermarkLayout.CENTER -> {
                                var size = spec.fontSize
                                val w = PdfTextUtil.width(font, size, text)
                                if (w > pw * 0.9f) size *= (pw * 0.9f) / w
                                drawRotatedText(cs, font, size, text, ox + pw / 2f, oy + ph / 2f, spec.rotationDeg)
                            }
                            WatermarkLayout.CORNER -> {
                                var size = spec.fontSize.coerceAtMost(28f)
                                val w = PdfTextUtil.width(font, size, text)
                                if (w > pw * 0.8f) size *= (pw * 0.8f) / w
                                cs.beginText()
                                cs.setFont(font, size)
                                cs.setTextMatrix(
                                    Matrix.getRotateInstance(
                                        Math.toRadians(spec.rotationDeg.toDouble()),
                                        ox + pw - 24f - PdfTextUtil.width(font, size, text) * 0.707f,
                                        oy + 24f + size,
                                    )
                                )
                                cs.showText(PdfTextUtil.safe(font, text))
                                cs.endText()
                            }
                            WatermarkLayout.TILED -> {
                                val size = (spec.fontSize * 0.55f).coerceIn(12f, 40f)
                                val w = PdfTextUtil.width(font, size, text)
                                val stepX = max(w + 70f, 190f)
                                val stepY = 105f
                                val rad = Math.toRadians(spec.rotationDeg.toDouble())
                                var row = 0
                                var y = oy - 10f
                                cs.beginText()
                                while (y < oy + ph + stepY) {
                                    var x = ox - stepX + (if (row % 2 == 0) 0f else stepX / 2f) - 60f
                                    while (x < ox + pw) {
                                        cs.setFont(font, size)
                                        cs.setTextMatrix(Matrix.getRotateInstance(rad, x, y))
                                        cs.showText(PdfTextUtil.safe(font, text))
                                        x += stepX
                                    }
                                    y += stepY
                                    row++
                                }
                                cs.endText()
                            }
                        }
                    }
                    cs.restoreGraphicsState()
                }
            }
            return save(doc)
        }
    }

    private fun placeText(
        cs: PDPageContentStream,
        font: com.tom_roush.pdfbox.pdmodel.font.PDFont,
        size: Float,
        text: String,
        slot: PageSlot,
        box: PDRectangle,
        margin: Float,
    ) {
        val w = PdfTextUtil.width(font, size, text)
        val x = when (slot) {
            PageSlot.TOP_LEFT, PageSlot.BOTTOM_LEFT -> box.lowerLeftX + margin
            PageSlot.TOP_CENTER, PageSlot.BOTTOM_CENTER -> box.lowerLeftX + (box.width - w) / 2f
            PageSlot.TOP_RIGHT, PageSlot.BOTTOM_RIGHT -> box.upperRightX - margin - w
        }
        val y = when (slot) {
            PageSlot.TOP_LEFT, PageSlot.TOP_CENTER, PageSlot.TOP_RIGHT ->
                box.upperRightY - margin - size * 0.85f
            else -> box.lowerLeftY + margin
        }
        cs.beginText()
        cs.setFont(font, size)
        cs.setTextMatrix(Matrix.getTranslateInstance(x, y))
        cs.showText(PdfTextUtil.safe(font, text))
        cs.endText()
    }

    fun addPageNumbers(bytes: ByteArray, spec: PageNumberSpec, sources: FontSources = FontSources.STANDARD): ByteArray {
        load(bytes).use { doc ->
            val total = doc.numberOfPages
            val targets = if (spec.pages.isBlank()) (0 until total).toList() else parsePageList(spec.pages, total)
            val fonts = DocFonts(doc, sources)
            val font = if (spec.bold) fonts.bold else fonts.regular
            val (r, g, b) = PdfTextUtil.argb(spec.colorArgb)
            var counter = spec.startAt
            for (idx in targets.distinct()) {
                val page = doc.getPage(idx)
                val label = spec.format
                    .replace("{n}", counter.toString())
                    .replace("{total}", total.toString())
                if (label.isNotEmpty()) {
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.setNonStrokingColor(r, g, b)
                        placeText(cs, font, spec.fontSize, label, spec.slot, page.mediaBox, spec.margin)
                    }
                }
                counter++
            }
            return save(doc)
        }
    }

    fun formatHeaderFooter(
        template: String,
        page: Int,
        total: Int,
        date: String,
        title: String,
        fileName: String,
    ): String = template
        .replace("{page}", page.toString())
        .replace("{total}", total.toString())
        .replace("{date}", date)
        .replace("{title}", title)
        .replace("{name}", fileName)

    fun addHeadersFooters(
        bytes: ByteArray,
        spec: HeaderFooterSpec,
        title: String = "",
        fileName: String = "",
        date: String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
        sources: FontSources = FontSources.STANDARD,
    ): ByteArray {
        if (spec.headerText.isBlank() && spec.footerText.isBlank()) {
            throw IllegalArgumentException("Enter header or footer text")
        }
        load(bytes).use { doc ->
            val total = doc.numberOfPages
            val targets = if (spec.pages.isBlank()) (0 until total).toList() else parsePageList(spec.pages, total)
            val docTitle = title.ifBlank { runCatching { doc.documentInformation.title }.getOrNull().orEmpty() }
            val fonts = DocFonts(doc, sources)
            val font = fonts.regular
            val (r, g, b) = PdfTextUtil.argb(spec.colorArgb)
            for (idx in targets.distinct()) {
                if (spec.skipFirst && idx == 0) continue
                val page = doc.getPage(idx)
                val box = page.mediaBox
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.setNonStrokingColor(r, g, b)
                    if (spec.headerText.isNotBlank()) {
                        val text = formatHeaderFooter(spec.headerText, idx + 1, total, date, docTitle, fileName)
                        val slot = when (spec.headerAlign) {
                            FlowAlign.LEFT -> PageSlot.TOP_LEFT
                            FlowAlign.CENTER -> PageSlot.TOP_CENTER
                            FlowAlign.RIGHT -> PageSlot.TOP_RIGHT
                        }
                        placeText(cs, font, spec.fontSize, text, slot, box, spec.margin)
                    }
                    if (spec.footerText.isNotBlank()) {
                        val text = formatHeaderFooter(spec.footerText, idx + 1, total, date, docTitle, fileName)
                        val slot = when (spec.footerAlign) {
                            FlowAlign.LEFT -> PageSlot.BOTTOM_LEFT
                            FlowAlign.CENTER -> PageSlot.BOTTOM_CENTER
                            FlowAlign.RIGHT -> PageSlot.BOTTOM_RIGHT
                        }
                        placeText(cs, font, spec.fontSize, text, slot, box, spec.margin)
                    }
                }
            }
            return save(doc)
        }
    }

    /* ======================= text extraction ======================= */

    fun extractPagesText(bytes: ByteArray): List<String> {
        load(bytes).use { doc ->
            val out = ArrayList<String>()
            for (i in 0 until doc.numberOfPages) {
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                    startPage = i + 1
                    endPage = i + 1
                }
                out.add(stripper.getText(doc).trim())
            }
            return out
        }
    }

    fun extractText(bytes: ByteArray, withPageMarkers: Boolean = true): String {
        val pages = extractPagesText(bytes)
        return if (withPageMarkers) {
            pages.mapIndexed { i, t -> "----- Page ${i + 1} -----\n$t" }.joinToString("\n\n")
        } else {
            pages.joinToString("\n\n")
        }
    }

    /* ======================= compress ======================= */

    fun clearMetadata(doc: PDDocument) {
        runCatching { doc.documentInformation = PDDocumentInformation() }
        runCatching { doc.documentCatalog.metadata = null }
        runCatching { doc.documentCatalog.names?.embeddedFiles = null }
        runCatching { doc.documentCatalog.names?.setJavascript(null) }
    }

    fun compress(bytes: ByteArray, level: CompressLevel): ByteArray {
        load(bytes).use { doc ->
            for (page in doc.pages) {
                val res = page.resources ?: continue
                val names = runCatching { res.xObjectNames.toList() }.getOrDefault(emptyList())
                for (name in names) {
                    val x = runCatching { res.getXObject(name) }.getOrNull()
                    if (x !is PDImageXObject) continue
                    runCatching {
                        if (x.isStencil || x.width < 48 || x.height < 48) return@runCatching
                        if (runCatching { x.softMask }.getOrNull() != null) return@runCatching
                        val bmp = x.image ?: return@runCatching
                        val scaled: Bitmap = if (level.scale < 0.99f) {
                            val w = max(1, (bmp.width * level.scale).toInt())
                            val h = max(1, (bmp.height * level.scale).toInt())
                            if (w == bmp.width && h == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
                        } else bmp
                        val newImage = JPEGFactory.createFromImage(doc, scaled, level.quality)
                        res.put(name, newImage)
                    }
                }
            }
            clearMetadata(doc)
            return save(doc)
        }
    }

    /* ======================= privacy scanner / flatten ======================= */

    fun scanPrivacy(bytes: ByteArray): PrivacyReport {
        val findings = ArrayList<PrivacyFinding>()
        val info = LinkedHashMap<String, String>()
        load(bytes).use { doc ->
            info["Pages"] = doc.numberOfPages.toString()
            info["Encrypted"] = if (doc.isEncrypted) "Yes" else "No"
            val di = doc.documentInformation
            fun meta(label: String, value: String?, severity: String = "HIGH") {
                if (!value.isNullOrBlank()) {
                    info[label] = value
                    findings.add(PrivacyFinding(severity, label, value))
                }
            }
            meta("Author", di.author)
            meta("Title", di.title, "MEDIUM")
            meta("Subject", di.subject, "MEDIUM")
            meta("Keywords", di.keywords, "MEDIUM")
            meta("Creator app", di.creator, "MEDIUM")
            meta("Producer app", di.producer, "MEDIUM")
            meta("Created", di.creationDate?.time?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(it) }, "MEDIUM")
            meta("Modified", di.modificationDate?.time?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(it) }, "MEDIUM")
            val custom = runCatching { di.metadataKeys?.filter { it !in setOf("Author", "Title", "Subject", "Keywords", "Creator", "Producer", "CreationDate", "ModDate", "Trapped") }.orEmpty() }.getOrDefault(emptyList())
            for (k in custom) {
                val v = runCatching { di.getCustomMetadataValue(k) }.getOrNull()
                if (!v.isNullOrBlank()) meta("Custom: $k", v, "HIGH")
            }
            val xmpSize = runCatching {
                doc.documentCatalog.metadata?.exportXMPMetadata()?.use { it.readBytes().size } ?: 0
            }.getOrDefault(0)
            if (xmpSize > 0) {
                info["XMP metadata"] = "$xmpSize bytes"
                findings.add(PrivacyFinding("MEDIUM", "XMP metadata stream", "Embedded XMP packet ($xmpSize bytes) may contain authoring, GPS or editing history"))
            }
            runCatching {
                val emb = doc.documentCatalog.names?.embeddedFiles
                if (emb != null) {
                    info["Embedded files"] = "Present"
                    findings.add(PrivacyFinding("HIGH", "Embedded files", "Attachments are embedded inside the PDF"))
                }
            }
            runCatching {
                val js = doc.documentCatalog.names?.javaScript
                if (js != null) {
                    info["JavaScript"] = "Present"
                    findings.add(PrivacyFinding("HIGH", "JavaScript", "Document-level JavaScript name tree is present"))
                }
            }
            var annotations = 0
            for (page in doc.pages) {
                annotations += runCatching { page.annotations?.size ?: 0 }.getOrDefault(0)
                if (runCatching { page.metadata != null }.getOrDefault(false)) {
                    findings.add(PrivacyFinding("MEDIUM", "Page metadata", "A page carries its own metadata stream"))
                }
            }
            if (annotations > 0) {
                info["Annotations"] = annotations.toString()
                findings.add(PrivacyFinding("MEDIUM", "Annotations", "$annotations annotation(s) may contain author names or hidden notes"))
            }
            val form = runCatching { doc.documentCatalog.acroForm }.getOrNull()
            val fields = runCatching { form?.fields?.size ?: 0 }.getOrDefault(0)
            if (fields > 0) {
                info["Form fields"] = fields.toString()
                findings.add(PrivacyFinding("MEDIUM", "Form fields", "$fields interactive form field(s) present"))
            }
            val sigs = runCatching { doc.signatureDictionaries.size }.getOrDefault(0)
            if (sigs > 0) {
                info["Signatures"] = sigs.toString()
                findings.add(PrivacyFinding("MEDIUM", "Digital signatures", "$sigs signature(s) contain signer certificate details"))
            }
            if (doc.documentId != null) {
                findings.add(PrivacyFinding("INFO", "Document ID", "Trailer has a document identifier"))
            }
        }
        return PrivacyReport(0, findings, info).let { it.copy(pageCount = it.info["Pages"]?.toIntOrNull() ?: 0) }
    }

    fun stripPrivacy(bytes: ByteArray): ByteArray {
        load(bytes).use { doc ->
            clearMetadata(doc)
            for (page in doc.pages) runCatching { page.metadata = null }
            return save(doc)
        }
    }

    fun flatten(bytes: ByteArray): ByteArray {
        load(bytes).use { doc ->
            val catalog = doc.documentCatalog
            val form = runCatching { catalog.acroForm }.getOrNull()
            if (form != null) {
                runCatching { if (form.fields.isNotEmpty()) form.flatten() }
                    .onFailure { throw IOException("Could not flatten form fields: ${it.message}") }
            }
            runCatching { catalog.acroForm = null }
            runCatching { catalog.setOpenAction(null) }
            runCatching { catalog.names?.setJavascript(null) }
            runCatching { catalog.names?.embeddedFiles = null }
            for (page in doc.pages) {
                runCatching { page.annotations = emptyList() }
                runCatching { page.setTransition(null) }
            }
            return save(doc)
        }
    }

    /* ======================= encryption ======================= */

    fun encrypt(bytes: ByteArray, userPassword: String, ownerPassword: String, perms: PdfPermissions): ByteArray {
        if (userPassword.isEmpty() && ownerPassword.isEmpty()) throw IllegalArgumentException("Enter a password")
        load(bytes).use { doc ->
            val ap = AccessPermission()
            ap.setCanPrint(perms.allowPrint)
            ap.setCanPrintFaithful(perms.allowPrint)
            ap.setCanPrintDegraded(perms.allowPrint)
            ap.setCanExtractContent(perms.allowCopy)
            ap.setCanExtractForAccessibility(perms.allowCopy)
            ap.setCanModify(perms.allowModify)
            ap.setCanModifyAnnotations(perms.allowAnnotate)
            ap.setCanFillInForm(perms.allowFillForms)
            ap.setCanAssembleDocument(perms.allowAssemble)
            val owner = ownerPassword.ifEmpty { userPassword + "-owner" }
            val policy = StandardProtectionPolicy(owner, userPassword, ap)
            policy.setEncryptionKeyLength(256)
            policy.setPreferAES(true)
            doc.protect(policy)
            return save(doc)
        }
    }

    fun decrypt(bytes: ByteArray, password: String): ByteArray {
        PDDocument.load(bytes, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            return save(doc)
        }
    }

    /* ======================= color effects ======================= */

    fun applyColorEffect(bytes: ByteArray, effect: ColorEffect): ByteArray {
        load(bytes).use { doc ->
            for (page in doc.pages) {
                val box = page.mediaBox
                val x = box.lowerLeftX
                val y = box.lowerLeftY
                val w = box.width
                val h = box.height
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    if (effect == ColorEffect.SEPIA) {
                        val sat = PDExtendedGraphicsState()
                        sat.setBlendMode(BlendMode.SATURATION)
                        cs.saveGraphicsState()
                        cs.setGraphicsStateParameters(sat)
                        cs.setNonStrokingColor(0.5f, 0.5f, 0.5f)
                        cs.addRect(x, y, w, h)
                        cs.fill()
                        cs.restoreGraphicsState()
                    }
                    val gs = PDExtendedGraphicsState()
                    val fill: Triple<Float, Float, Float>
                    when (effect) {
                        ColorEffect.INVERT -> {
                            gs.setBlendMode(BlendMode.DIFFERENCE)
                            fill = Triple(1f, 1f, 1f)
                        }
                        ColorEffect.GRAYSCALE -> {
                            gs.setBlendMode(BlendMode.SATURATION)
                            fill = Triple(0.5f, 0.5f, 0.5f)
                        }
                        ColorEffect.SEPIA -> {
                            gs.setBlendMode(BlendMode.MULTIPLY)
                            fill = Triple(1f, 0.886f, 0.702f)
                        }
                    }
                    cs.saveGraphicsState()
                    cs.setGraphicsStateParameters(gs)
                    cs.setNonStrokingColor(fill.first, fill.second, fill.third)
                    cs.addRect(x, y, w, h)
                    cs.fill()
                    cs.restoreGraphicsState()
                }
            }
            return save(doc)
        }
    }

    /* ======================= fingerprinting ======================= */

    fun fingerprintId(recipient: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(("FreePdfTool|" + recipient.trim().lowercase(Locale.ROOT)).toByteArray(Charsets.UTF_8))
        return digest.take(5).joinToString("") { "%02x".format(it) }
    }

    private fun hexEncode(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun hexDecode(hex: String): String? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val v = hex.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
            out[i] = v.toByte()
        }
        return runCatching { String(out, Charsets.UTF_8) }.getOrNull()
    }

    fun addFingerprint(bytes: ByteArray, recipient: String): ByteArray {
        val norm = recipient.trim()
        require(norm.isNotEmpty()) { "Enter the recipient name or email to fingerprint" }
        val id = fingerprintId(norm)
        val marker = "FPT-$id-${hexEncode(norm.toByteArray(Charsets.UTF_8))}"
        load(bytes).use { doc ->
            val font = PDType1Font.HELVETICA
            for (page in doc.pages) {
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.beginText()
                    cs.setFont(font, 1f)
                    cs.setRenderingMode(RenderingMode.NEITHER)
                    cs.setTextMatrix(Matrix.getTranslateInstance(1f, 1f))
                    cs.showText(marker)
                    cs.endText()
                }
            }
            val di = doc.documentInformation
            runCatching { di.setCustomMetadataValue("FingerprintTraceId", id) }
            runCatching { di.setCustomMetadataValue("FingerprintRecipient", norm) }
            return save(doc)
        }
    }

    fun detectFingerprint(bytes: ByteArray): FingerprintInfo? {
        load(bytes).use { doc ->
            val text = runCatching {
                PDFTextStripper().apply { sortByPosition = true }.getText(doc)
            }.getOrDefault("")
            val m = Regex("FPT-([0-9a-f]{8,16})-([0-9a-fA-F]+)").find(text)
            if (m != null) {
                val rec = hexDecode(m.groupValues[2])
                if (rec != null) return FingerprintInfo(m.groupValues[1], rec, "hidden text layer")
            }
            val di = doc.documentInformation
            val id = runCatching { di.getCustomMetadataValue("FingerprintTraceId") }.getOrNull()
            val rec = runCatching { di.getCustomMetadataValue("FingerprintRecipient") }.getOrNull()
            if (!id.isNullOrBlank() || !rec.isNullOrBlank()) {
                return FingerprintInfo(id.orEmpty().ifBlank { "unknown" }, rec.orEmpty().ifBlank { "unknown" }, "document metadata")
            }
        }
        return null
    }

    /* ======================= repair ======================= */

    private fun indexOfBytes(hay: ByteArray, needle: ByteArray, from: Int = 0): Int {
        if (needle.isEmpty() || hay.size < needle.size) return -1
        outer@ for (i in from..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun lastIndexOfBytes(hay: ByteArray, needle: ByteArray, before: Int = hay.size): Int {
        if (needle.isEmpty() || hay.size < needle.size) return -1
        val end = min(before, hay.size) - needle.size
        outer@ for (i in end downTo 0) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun lenientParse(bytes: ByteArray): PDDocument? {
        val rab = RandomAccessBuffer(bytes)
        val parser = PDFParser(rab)
        parser.isLenient = true
        parser.parse()
        val doc = parser.pdDocument ?: return null
        return doc
    }

    private fun validate(doc: PDDocument): ByteArray? {
        return try {
            if (doc.numberOfPages <= 0) return null
            // Force page-tree and content access so lazy corruption fails here.
            val first = doc.getPage(0)
            first.mediaBox
            doc.getPage(doc.numberOfPages - 1).mediaBox
            save(doc)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { doc.close() }
        }
    }

    private fun salvageText(input: ByteArray): String {
        // Extract literal strings from content streams (Tj / TJ) and BT..ET text.
        val raw = String(input, Charsets.ISO_8859_1)
        val out = ArrayList<String>()
        val literal = Regex("\\((?:\\\\.|[^\\\\()])*\\)\\s*Tj|\\[(?:[^\\[\\]]|\\\\.)*\\]\\s*TJ")
        for (m in literal.findAll(raw)) {
            val chunk = m.value
            val strings = Regex("\\(((?:\\\\.|[^\\\\()])*)\\)").findAll(chunk).map { it.groupValues[1] }
            val sb = StringBuilder()
            for (s in strings) sb.append(unescapePdfLiteral(s))
            val line = sb.toString().trim()
            if (line.isNotEmpty()) out.add(line)
        }
        if (out.isNotEmpty()) return out.joinToString("\n")
        // Fallback: printable runs of 4+ characters.
        val runs = Regex("[\\x20-\\x7E]{4,}").findAll(raw).map { it.value.trim() }.filter { it.isNotBlank() }
        return runs.joinToString("\n")
    }

    private fun unescapePdfLiteral(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                when (n) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append(' '); i += 2 }
                    'b' -> { sb.append(' '); i += 2 }
                    'f' -> { sb.append(' '); i += 2 }
                    '(', ')', '\\' -> { sb.append(n); i += 2 }
                    '\n' -> { i += 2 }
                    else -> {
                        if (n in '0'..'7') {
                            var oct = 0
                            var k = 0
                            while (k < 3 && i + 1 + k < s.length && s[i + 1 + k] in '0'..'7') {
                                oct = oct * 8 + (s[i + 1 + k] - '0')
                                k++
                            }
                            sb.append((oct and 0xFF).toChar())
                            i += 1 + k
                        } else {
                            sb.append(n); i += 2
                        }
                    }
                }
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }

    fun repair(input: ByteArray): RepairResult {
        if (input.isEmpty()) throw IOException("The file is empty")
        var lastError = "unknown error"

        fun attempt(label: String, builder: () -> PDDocument?): RepairResult? {
            try {
                val d = builder() ?: return null
                val saved = validate(d)
                if (saved != null && saved.isNotEmpty()) {
                    val n = runCatching { PDDocument.load(saved).use { it.numberOfPages } }.getOrDefault(0)
                    return RepairResult(saved, label, n)
                }
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
            }
            return null
        }

        // Strategy 1: normal load.
        attempt("Standard load") { PDDocument.load(input) }?.let { return it }

        // Strategy 2: strip junk before %PDF header and after last %%EOF.
        val headerBytes = "%PDF-".toByteArray(Charsets.ISO_8859_1)
        val eofBytes = "%%EOF".toByteArray(Charsets.ISO_8859_1)
        val headerIdx = indexOfBytes(input, headerBytes)
        val eofIdx = lastIndexOfBytes(input, eofBytes)
        val start = if (headerIdx > 0) headerIdx else 0
        val end = if (eofIdx >= start) (eofIdx + eofBytes.size).coerceAtMost(input.size) else input.size
        val cleaned = input.copyOfRange(start, end)
        if (cleaned.size != input.size && cleaned.isNotEmpty()) {
            attempt("Trimmed garbage outside %PDF header / %%EOF") { PDDocument.load(cleaned) }?.let { return it }
        }
        if (eofIdx < start) {
            val withEof = cleaned + "\n%%EOF\n".toByteArray(Charsets.ISO_8859_1)
            attempt("Appended missing %%EOF marker") { PDDocument.load(withEof) }?.let { return it }
        }

        // Strategy 3: lenient xref reconstruction parser.
        attempt("Lenient xref reconstruction") { lenientParse(cleaned) }?.let { return it }

        // Strategy 4: progressive tail truncation (recover objects up to the last usable endobj).
        val endObj = "endobj".toByteArray(Charsets.ISO_8859_1)
        var cursor = cleaned.size
        var tries = 0
        while (tries < 60) {
            val pos = lastIndexOfBytes(cleaned, endObj, cursor)
            if (pos < 0) break
            val cut = pos + endObj.size
            val candidate = cleaned.copyOfRange(0, cut) + "\n%%EOF\n".toByteArray(Charsets.ISO_8859_1)
            attempt("Recovered objects up to byte $cut") { lenientParse(candidate) }?.let { return it }
            cursor = pos
            tries++
        }

        // Strategy 5: salvage raw text strings into a clean PDF (layout is lost).
        val salvaged = runCatching { salvageText(input) }.getOrDefault("")
        if (salvaged.isNotBlank()) {
            runCatching {
                PDDocument().use { doc ->
                    val fonts = DocFonts(doc)
                    val writer = RichDocWriter(doc, fonts, showPageNumbers = true)
                    writer.addParagraph("Recovered text (partial)", ParaStyle(size = 17f, bold = true, spaceAfter = 12f))
                    for (line in salvaged.split("\n").take(8000)) {
                        if (line.isNotBlank()) writer.addParagraph(line.trim(), ParaStyle(size = 10f, spaceAfter = 3f))
                    }
                    writer.finish()
                    val saved = save(doc)
                    return RepairResult(
                        saved,
                        "Text salvage",
                        runCatching { PDDocument.load(saved).use { it.numberOfPages } }.getOrDefault(1),
                        "The binary structure was too damaged: only recoverable text was rebuilt (layout and images are lost).",
                    )
                }
            }.onFailure { lastError = it.message ?: lastError }
        }
        throw IOException("Could not repair this PDF ($lastError)")
    }
}
