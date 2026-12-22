package CHAURE.FreePdfTool.tools

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import CHAURE.FreePdfTool.ui.ToolSpec
import java.io.File
import java.io.IOException
import java.util.Locale

// Android-side orchestration for the PDF tool hub. Pure engine logic lives in
// the sibling files of this package; this file handles SAF input reading,
// output files in the cache and friendly error messages.

data class PickedInput(val uri: Uri, val name: String)

data class ResultFile(val name: String, val mime: String, val file: File, val label: String = "Save")

data class ToolResult(
    val title: String,
    val summary: String,
    val details: List<String> = emptyList(),
    val infoLines: List<String> = emptyList(),
    val files: List<ResultFile> = emptyList(),
    val longText: String? = null,
    val note: String? = null,
)

typealias ProgressFn = (String, Float?) -> Unit

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return if (m > 0) "${m}m ${s.toString().padStart(2, '0')}s" else "${s}s"
}

fun baseNameOf(fileName: String, fallback: String = "document"): String {
    val n = fileName.substringBeforeLast('.', fileName).ifBlank { fallback }
    return ToolFiles.sanitizeName(n, fallback).ifBlank { fallback }
}

object ToolExec {

    /* ============================== helpers ============================== */

    private fun raw(v: Map<String, Any>, key: String, def: String = ""): String {
        val s = (v[key] as? String)?.trim()
        return if (s.isNullOrEmpty()) def else s
    }

    private fun rawOpt(v: Map<String, Any>, key: String): String? = (v[key] as? String)?.trim()?.takeIf { it.isNotEmpty() }

    private fun dec(v: Map<String, Any>, key: String, def: Double): Double = (v[key] as? String)?.trim()?.toDoubleOrNull() ?: def

    private fun intv(v: Map<String, Any>, key: String, def: Int): Int = (v[key] as? String)?.trim()?.toIntOrNull() ?: dec(v, key, def.toDouble()).toInt()

    private fun bool(v: Map<String, Any>, key: String, def: Boolean): Boolean = (v[key] as? Boolean) ?: def

    fun friendlyError(t: Throwable): String {
        val m = t.message?.trim().orEmpty()
        return when {
            t is OutOfMemoryError -> "Not enough memory. Try fewer pages, a lower DPI or a smaller file."
            t is InvalidPasswordException -> "This PDF is password-protected. Unlock it with the Unlock PDF tool first."
            m.isNotBlank() -> m
            else -> "Something went wrong (${t.javaClass.simpleName})."
        }
    }

    fun saveOut(context: Context, name: String, bytes: ByteArray): ResultFile = outFile(context, name, bytes)

    // Copies an attachment into the cache for FileProvider sharing.
    fun saveShared(context: Context, name: String, bytes: ByteArray): ResultFile {
        val dir = File(ToolFiles.workDir(context), "share").apply { mkdirs() }
        val clean = ToolFiles.sanitizeName(name, "file")
        val f = File(dir, clean)
        f.writeBytes(bytes)
        return ResultFile(clean, ToolFiles.mimeFor(clean), f)
    }

    private fun outFile(context: Context, name: String, bytes: ByteArray): ResultFile {
        val dir = File(ToolFiles.workDir(context), "out").apply { mkdirs() }
        val clean = ToolFiles.sanitizeName(name, "output")
        val f = File(dir, clean)
        f.writeBytes(bytes)
        return ResultFile(clean, ToolFiles.mimeFor(clean), f)
    }

    fun singleResult(
        context: Context,
        title: String,
        summary: String,
        fileName: String,
        bytes: ByteArray,
        details: List<String> = emptyList(),
        infoLines: List<String> = emptyList(),
        note: String? = null,
        extraFiles: List<ResultFile> = emptyList(),
        longText: String? = null,
    ): ToolResult {
        val main = outFile(context, fileName, bytes)
        return ToolResult(title, summary, details, infoLines, listOf(main) + extraFiles, longText, note)
    }

    private fun readSlot(context: Context, inputs: Map<String, List<PickedInput>>, key: String = "file"): Pair<ByteArray, String> {
        val p = inputs[key]?.firstOrNull() ?: throw IOException("Choose a file first")
        return ToolFiles.readUri(context, p.uri) to p.name
    }

    private fun pdfLoad(bytes: ByteArray): PDDocument = try {
        PDDocument.load(bytes)
    } catch (e: InvalidPasswordException) {
        throw IOException("This PDF is password-protected. Unlock it with the Unlock PDF tool first.")
    }

    private fun pageCount(bytes: ByteArray): Int = pdfLoad(bytes).use { it.numberOfPages }

    // Returns the selected pages as a new PDF, or the original bytes when every page is kept.
    private fun subsetPdf(bytes: ByteArray, pagesSpec: String?): ByteArray {
        if (pagesSpec.isNullOrBlank()) return bytes
        pdfLoad(bytes).use { doc ->
            val n = doc.numberOfPages
            val idx = PdfOps.parsePageList(pagesSpec, n)
            return if (idx.size == n) bytes else PdfOps.extractPages(bytes, idx)
        }
    }

    private fun htmlTitle(html: String): String? {
        val m = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(html) ?: return null
        return HtmlBlocks.toPlainText(m.groupValues[1]).trim().takeIf { it.isNotEmpty() }
    }

    private fun decodeHtmlBytes(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
        val cs = Regex("charset\\s*=\\s*[\"']?([A-Za-z0-9_\\-]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
        val text = runCatching { cs?.let { String(bytes, java.nio.charset.Charset.forName(it)) } }.getOrNull()
        return text ?: runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault(String(bytes, Charsets.ISO_8859_1))
    }

    private fun plainTextBlocks(text: String): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        val norm = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (norm.isEmpty()) return blocks
        for (para in norm.split(Regex("\\n\\s*\\n"))) {
            val p = para.trim()
            if (p.isEmpty()) continue
            val joined = p.split('\n').joinToString(" ") { it.trim() }.replace(Regex(" {2,}"), " ")
            if (joined.isNotEmpty()) blocks.add(DocBlock.Paragraph(joined))
        }
        return blocks
    }

    private fun looksLikeMarkdown(text: String): Boolean =
        Regex("(?m)^(#{1,6}\\s|[-*+]\\s|\\d+[.)]\\s|>\\s|```|\\|.+\\|)").containsMatchIn(text) ||
            text.contains("**") || Regex("\\[[^\\]]+]\\([^)]+\\)").containsMatchIn(text)

    /* ============================== entry point ============================== */

    suspend fun execute(
        context: Context,
        spec: ToolSpec,
        inputs: Map<String, List<PickedInput>>,
        values: Map<String, Any>,
        progress: ProgressFn,
    ): ToolResult = withContext(Dispatchers.Default) {
        val fonts = FontAssets.load(context)
        when (spec.id) {

            /* ===================== Convert from PDF ===================== */

            "pdf-word" -> {
                val (bytes, name) = readSlot(context, inputs)
                val pages = rawOpt(values, "pages")
                progress("Reading text and tables…", null)
                val subset = subsetPdf(bytes, pages)
                pdfLoad(subset).use { doc ->
                    val blocks = PdfStructure.toBlocks(doc)
                    if (blocks.isEmpty()) throw IOException("No selectable text was found. This PDF is probably a scan — run OCR Searchable PDF first.")
                    val title = doc.documentInformation.title?.takeIf { it.isNotBlank() } ?: baseNameOf(name)
                    val author = doc.documentInformation.author.orEmpty()
                    progress("Building Word document…", 0.7f)
                    val docx = DocxWriter.write(title, author, blocks)
                    val tables = blocks.count { it is DocBlock.TableBlock }
                    val headings = blocks.count { it is DocBlock.Heading }
                    ToolResult(
                        "PDF to Word", "Word document created",
                        details = listOf("$headings heading(s), $tables table(s) rebuilt", "Images are not copied into Word"),
                        files = listOf(outFile(context, baseNameOf(name) + ".docx", docx)),
                        note = spec.note,
                    )
                }
            }

            "pdf-excel" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Detecting tables…", 0.3f)
                val subset = subsetPdf(bytes, rawOpt(values, "pages"))
                val sheets = pdfLoad(subset).use { doc -> PdfStructure.extractTables(doc) }
                progress("Writing workbook…", 0.8f)
                val xlsx = XlsxWriter.write(sheets)
                val rows = sheets.sumOf { it.rows.size }
                ToolResult(
                    "PDF to Excel", "Excel workbook created",
                    details = listOf("${sheets.size} sheet(s), $rows row(s)", sheets.take(6).joinToString(" · ") { s -> "${s.name}: ${s.rows.size} rows" }),
                    files = listOf(outFile(context, baseNameOf(name) + ".xlsx", xlsx)),
                    note = spec.note,
                )
            }

            "pdf-ppt" -> {
                val (bytes, name) = readSlot(context, inputs)
                val subset = subsetPdf(bytes, rawOpt(values, "pages"))
                val dpi = intv(values, "dpi", 150).coerceIn(72, 300)
                progress("Rendering pages…", 0f)
                val slides = AndroidPdf.pdfToSlideImages(context, subset, dpi) { d, t -> progress("Rendering page $d / $t…", if (t > 0) d.toFloat() / t * 0.85f else null) }
                progress("Building slides…", 0.9f)
                val pptx = PptxWriter.writeSlides(slides, baseNameOf(name))
                ToolResult(
                    "PDF to PowerPoint", "${slides.size} slide(s) created",
                    details = listOf("Rendered at $dpi DPI, one picture per slide", "Slide text is not editable (image slides)"),
                    files = listOf(outFile(context, baseNameOf(name) + ".pptx", pptx)),
                    note = spec.note,
                )
            }

            "pdf-jpg", "pdf-png" -> {
                val (bytes, name) = readSlot(context, inputs)
                val fmt = if (spec.id == "pdf-png") "png" else "jpg"
                val subset = subsetPdf(bytes, rawOpt(values, "pages"))
                val dpi = intv(values, "dpi", 150).coerceIn(72, 300)
                progress("Rendering pages…", 0f)
                val images = AndroidPdf.pdfToImages(context, subset, fmt, dpi, null) { d, t -> progress("Rendering page $d / $t…", if (t > 0) d.toFloat() / t * 0.85f else null) }
                progress("Packing ZIP…", 0.92f)
                val zip = PdfOps.zipFiles(images)
                val title = if (fmt == "png") "PDF to PNG" else "PDF to JPG"
                ToolResult(
                    title, "${images.size} image(s) packed into a ZIP",
                    details = listOf("Format: ${fmt.uppercase(Locale.US)} at $dpi DPI", "Filenames: page_001.$fmt, page_002.$fmt, …"),
                    files = listOf(outFile(context, baseNameOf(name) + "_${fmt}_images.zip", zip)),
                    note = spec.note,
                )
            }

            "pdf-txt" -> {
                val (bytes, name) = readSlot(context, inputs)
                val subset = subsetPdf(bytes, rawOpt(values, "pages"))
                val text = PdfOps.extractText(subset).trim()
                if (text.isEmpty()) throw IOException("No selectable text was found. This PDF is probably a scan — run OCR Searchable PDF first.")
                ToolResult(
                    "PDF to Text", "Text extracted",
                    details = listOf("${text.length} characters, ${text.lines().size} line(s)"),
                    files = listOf(outFile(context, baseNameOf(name) + ".txt", text.toByteArray(Charsets.UTF_8))),
                    note = spec.note,
                )
            }

            "pdf-html" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Structuring document…", 0.3f)
                val subset = subsetPdf(bytes, rawOpt(values, "pages"))
                val html = pdfLoad(subset).use { doc ->
                    val blocks = PdfStructure.toBlocks(doc)
                    if (blocks.isEmpty()) throw IOException("No selectable text was found. This PDF is probably a scan — run OCR Searchable PDF first.")
                    PdfStructure.toHtml(blocks, doc.documentInformation.title?.takeIf { it.isNotBlank() } ?: baseNameOf(name))
                }
                ToolResult(
                    "PDF to HTML", "HTML page created",
                    details = listOf("Self-contained responsive HTML with embedded CSS", "${html.length / 1024} KB"),
                    files = listOf(outFile(context, baseNameOf(name) + ".html", html.toByteArray(Charsets.UTF_8))),
                    note = spec.note,
                )
            }

            "pdf-epub" -> {
                val (bytes, name) = readSlot(context, inputs)
                val subset = subsetPdf(bytes, rawOpt(values, "pages"))
                progress("Building chapters…", 0.3f)
                pdfLoad(subset).use { doc ->
                    val blocks = PdfStructure.toBlocks(doc)
                    if (blocks.isEmpty()) throw IOException("No selectable text was found. This PDF is probably a scan — run OCR Searchable PDF first.")
                    val metaTitle = doc.documentInformation.title?.takeIf { it.isNotBlank() }
                    val metaAuthor = doc.documentInformation.author.orEmpty()
                    val title = raw(values, "title").ifBlank { metaTitle ?: baseNameOf(name) }
                    val author = raw(values, "author").ifBlank { metaAuthor }
                    val epub = PdfStructure.toEpub(title, author, blocks)
                    val chapters = epub.let { _ -> blocks.count { it == DocBlock.PageBreak } + 1 }
                    ToolResult(
                        "PDF to EPUB", "EPUB book created",
                        details = listOf("Title: $title", if (author.isNotBlank()) "Author: $author" else "Author: not set", "~$chapters page(s) → reflowable chapters"),
                        files = listOf(outFile(context, baseNameOf(name) + ".epub", epub)),
                        note = spec.note,
                    )
                }
            }

            "pdf-audio" -> {
                val (bytes, name) = readSlot(context, inputs)
                val subset = subsetPdf(bytes, rawOpt(values, "pages"))
                progress("Extracting text…", 0.02f)
                val pagesText = PdfOps.extractPagesText(subset)
                if (pagesText.all { it.isBlank() }) throw IOException("No readable text found. Scanned PDFs need OCR first.")
                val audio = TtsAudio.pdfToAudio(context, pagesText) { m, p -> progress(m, p) }
                val lines = ArrayList<String>()
                lines.add("Duration: ${formatDuration(audio.durationMs)}")
                lines.add("Spoken: ${audio.spokenPages} of ${audio.totalPages} page(s) · ${audio.characters} characters")
                if (audio.truncated) lines.add("Note: only the first ${audio.characters} characters were spoken (limit per file).")
                lines.add("Voice: device text-to-speech engine")
                ToolResult(
                    "PDF to Audio", "Audio ready — ${formatDuration(audio.durationMs)}",
                    details = lines,
                    files = listOf(outFile(context, baseNameOf(name) + ".wav", audio.bytes)),
                    infoLines = if (audio.truncated) listOf("Long documents are cut at ~45,000 characters. Split the PDF and convert the rest separately.") else emptyList(),
                    note = spec.note,
                )
            }

            /* ===================== Convert to PDF ===================== */

            "word-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Reading Word document…", 0.2f)
                val blocks = DocxParser.parse(bytes, includeImages = true)
                if (blocks.isEmpty()) throw IOException("The Word file contains no readable content")
                progress("Laying out PDF…", 0.6f)
                val pdf = DocRender.renderDocument(blocks, fonts, title = baseNameOf(name), pageNumbers = bool(values, "pageNumbers", true))
                ToolResult(
                    "Word to PDF", "PDF created",
                    details = listOf("${blocks.size} block(s) laid out", "Output: ${formatBytes(pdf.size.toLong())}"),
                    files = listOf(outFile(context, baseNameOf(name) + ".pdf", pdf)),
                    note = spec.note,
                )
            }

            "excel-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Reading workbook…", 0.2f)
                val sheets = XlsxParser.parse(bytes).filter { it.rows.isNotEmpty() }
                if (sheets.isEmpty()) throw IOException("The Excel file has no data to render")
                val landscape = bool(values, "landscape", true)
                val blocks = ArrayList<DocBlock>()
                for ((i, sh) in sheets.withIndex()) {
                    if (i > 0) blocks.add(DocBlock.PageBreak)
                    blocks.add(DocBlock.Heading(2, sh.name))
                    blocks.add(DocBlock.TableBlock(sh.rows.map { r -> r.map { FlowCell(it) } }, headerRow = false, fontSize = 8.4f))
                }
                progress("Laying out PDF…", 0.7f)
                val pdf = DocRender.renderDocument(blocks, fonts, title = baseNameOf(name), landscape = landscape, pageNumbers = bool(values, "pageNumbers", true))
                ToolResult(
                    "Excel to PDF", "PDF created",
                    details = listOf("${sheets.size} sheet(s), ${sheets.sumOf { it.rows.size }} row(s)", "Orientation: ${if (landscape) "landscape" else "portrait"}"),
                    files = listOf(outFile(context, baseNameOf(name) + ".pdf", pdf)),
                    note = spec.note,
                )
            }

            "ppt-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Reading slides…", 0.2f)
                val blocks = PptxParser.parse(bytes)
                progress("Laying out PDF…", 0.6f)
                val pdf = DocRender.renderDocument(blocks, fonts, title = baseNameOf(name), landscape = true, pageNumbers = bool(values, "pageNumbers", false))
                ToolResult(
                    "PowerPoint to PDF", "PDF created",
                    details = listOf("${blocks.count { it == DocBlock.PageBreak } + 1} slide(s) reflowed"),
                    files = listOf(outFile(context, baseNameOf(name) + ".pdf", pdf)),
                    note = spec.note,
                )
            }

            "epub-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Reading EPUB…", 0.2f)
                val book = EpubParser.parse(bytes)
                if (book.blocks.isEmpty()) throw IOException("The EPUB contains no readable content")
                progress("Laying out PDF…", 0.6f)
                val pdf = DocRender.renderDocument(book.blocks, fonts, title = book.title.ifBlank { baseNameOf(name) }, author = book.author, pageNumbers = bool(values, "pageNumbers", true))
                ToolResult(
                    "EPUB to PDF", "PDF created",
                    details = listOf("${book.blocks.size} block(s)", if (book.title.isNotBlank()) "Title: ${book.title}" else "Title from file name"),
                    files = listOf(outFile(context, baseNameOf(name) + ".pdf", pdf)),
                    note = spec.note,
                )
            }

            "html-pdf" -> runHtml(context, inputs, values, progress)

            "text-pdf" -> {
                val file = inputs["file"]?.firstOrNull()
                val titleField = raw(values, "title")
                var base = "document"
                var isMd = false
                val text: String
                if (file != null) {
                    val (bytes, name) = readSlot(context, inputs)
                    base = baseNameOf(name)
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    isMd = ext in setOf("md", "markdown", "mdown")
                    text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                } else {
                    text = (values["text"] as? String).orEmpty()
                    if (text.isBlank()) throw IOException("Type or paste some text, or choose a .txt / .md file")
                    isMd = looksLikeMarkdown(text)
                    val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().removePrefix("#").trim()
                    base = ToolFiles.sanitizeName(firstLine.take(40), "document").ifBlank { "document" }
                }
                progress("Laying out PDF…", 0.3f)
                val blocks = if (isMd) MarkdownParser.parse(text) else plainTextBlocks(text)
                if (blocks.isEmpty()) throw IOException("Not enough text to build a PDF")
                val title = titleField.ifBlank { if (isMd) "" else "" }.ifBlank { base }
                val pdf = DocRender.renderDocument(blocks, fonts, title = if (titleField.isNotBlank()) titleField else if (isMd) "" else "", pageNumbers = bool(values, "pageNumbers", true))
                val outBase = ToolFiles.sanitizeName(titleField.ifBlank { base }, "document")
                ToolResult(
                    "Text / Markdown to PDF", "PDF created",
                    details = listOf(if (isMd) "Rendered as Markdown" else "Rendered as plain text", "${text.length} characters", "Output: ${formatBytes(pdf.size.toLong())}"),
                    files = listOf(outFile(context, outBase + ".pdf", pdf)),
                    note = spec.note,
                )
            }

            "img-pdf" -> {
                val files = inputs["file"].orEmpty()
                if (files.isEmpty()) throw IOException("Choose at least one image")
                progress("Reading images…", 0.05f)
                val images = files.mapIndexed { i, p ->
                    progress("Loading image ${i + 1} / ${files.size}…", i.toFloat() / files.size * 0.2f)
                    ToolFiles.readUri(context, p.uri)
                }
                val pageSize = raw(values, "pageSize", "A4")
                val margin = dec(values, "margin", 0.0).coerceIn(0.0, 100.0).toFloat()
                val pdf = AndroidPdf.imagesToPdf(context, images, pageSize, margin) { d, t ->
                    progress("Placing image $d / $t…", 0.2f + 0.75f * d / t.coerceAtLeast(1))
                }
                val outBase = if (files.size == 1) baseNameOf(files[0].name) + "_pdf" else "images"
                ToolResult(
                    "Images to PDF", "PDF created from ${images.size} image(s)",
                    details = listOf("Page size: ${if (pageSize == "FIT") "fits each image" else "A4 portrait"}", "Margins: ${margin.toInt()} pt", "Output: ${formatBytes(pdf.size.toLong())}"),
                    files = listOf(outFile(context, outBase + ".pdf", pdf)),
                    note = spec.note,
                )
            }

            "ocr-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                val subsets = subsetPdf(bytes, rawOpt(values, "pages"))
                val dpi = intv(values, "dpi", 200).coerceIn(150, 300)
                progress("Starting OCR engine…", 0.02f)
                val out = AndroidPdf.ocrSearchable(context, subsets, dpi, null) { d, t ->
                    progress("Recognising page $d / $t…", 0.05f + 0.9f * d / t.coerceAtLeast(1))
                }
                ToolResult(
                    "OCR — Searchable PDF", "Searchable PDF created",
                    details = listOf("Invisible text layer added at $dpi DPI", "Original page images kept unchanged", "Output: ${formatBytes(out.size.toLong())}"),
                    files = listOf(outFile(context, baseNameOf(name) + "_searchable.pdf", out)),
                    note = spec.note,
                )
            }

            "audio-pdf" -> throw IOException(
                "Audio to PDF (speech-to-text) is not available offline: it needs a speech-recognition model and none is bundled with FreePdfTool. " +
                    "Alternatives: dictate with your keyboard's voice-typing into Text → PDF, or transcribe with a service you trust and print the transcript to PDF from the browser."
            )

            /* ===================== Organize ===================== */

            "split-pdf" -> runSplit(context, inputs, values, progress)

            "rotate-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                val count = pageCount(bytes)
                val spec2 = rawOpt(values, "pages")
                val idx = if (spec2 == null) emptyList() else PdfOps.parsePageList(spec2, count)
                val deg = (raw(values, "degrees", "90").toIntOrNull() ?: 90).let { ((it % 360) + 360) % 360 }
                if (deg == 0) throw IOException("Choose 90°, 180° or 270°")
                progress("Rotating pages…", 0.3f)
                val out = PdfOps.rotatePages(bytes, idx, deg)
                ToolResult(
                    "Rotate PDF", "Pages rotated by $deg°",
                    details = listOf("${(if (idx.isEmpty()) count else idx.size)} of $count page(s) rotated"),
                    files = listOf(outFile(context, baseNameOf(name) + "_rotated.pdf", out)),
                    note = spec.note,
                )
            }

            "crop-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                val left = dec(values, "left", 0.0).coerceAtLeast(0.0).toFloat()
                val bottom = dec(values, "bottom", 0.0).coerceAtLeast(0.0).toFloat()
                val right = dec(values, "right", 0.0).coerceAtLeast(0.0).toFloat()
                val top = dec(values, "top", 0.0).coerceAtLeast(0.0).toFloat()
                val w = rawOpt(values, "width")?.toFloatOrNull()?.takeIf { it > 0 }
                val h = rawOpt(values, "height")?.toFloatOrNull()?.takeIf { it > 0 }
                if (left + bottom + right + top <= 0f && w == null && h == null) throw IOException("Enter crop margins or a new width / height")
                val spec2 = CropResizeSpec(
                    cropLeft = left, cropBottom = bottom, cropRight = right, cropTop = top,
                    targetWidth = w, targetHeight = h, stretch = bool(values, "stretch", false),
                )
                progress("Cropping pages…", 0.3f)
                val out = PdfOps.cropAndResize(bytes, spec2)
                val parts = ArrayList<String>()
                if (left + bottom + right + top > 0f) parts.add("Crop L${left.toInt()} B${bottom.toInt()} R${right.toInt()} T${top.toInt()} pt")
                if (w != null || h != null) parts.add("New size ${w?.toInt()?.toString() ?: "auto"} × ${h?.toInt()?.toString() ?: "auto"} pt" + if (bool(values, "stretch", false)) " (stretched)" else " (proportional)")
                ToolResult(
                    "Crop / Resize PDF", "Pages cropped / resized",
                    details = parts,
                    files = listOf(outFile(context, baseNameOf(name) + "_cropped.pdf", out)),
                    note = spec.note,
                )
            }

            "page-numbers" -> {
                val (bytes, name) = readSlot(context, inputs)
                val count = pageCount(bytes)
                val pn = PageNumberSpec(
                    format = raw(values, "format", "{n} / {total}"),
                    startAt = intv(values, "startAt", 1),
                    fontSize = dec(values, "fontSize", 9.0).coerceIn(5.0, 48.0).toFloat(),
                    colorArgb = 0xFF4B5563.toInt(),
                    slot = runCatching { PageSlot.valueOf(raw(values, "slot", "BOTTOM_CENTER")) }.getOrDefault(PageSlot.BOTTOM_CENTER),
                    margin = 28f,
                    pages = rawOpt(values, "pages").orEmpty(),
                )
                val targets = if (pn.pages.isBlank()) count else PdfOps.parsePageList(pn.pages, count).size
                progress("Numbering pages…", 0.3f)
                val out = PdfOps.addPageNumbers(bytes, pn, fonts)
                ToolResult(
                    "Add Page Numbers", "Page numbers added",
                    details = listOf("$targets of $count page(s) numbered", "Format: ${pn.format} · ${pn.slot.title}"),
                    files = listOf(outFile(context, baseNameOf(name) + "_numbered.pdf", out)),
                    note = spec.note,
                )
            }

            "watermark" -> {
                val (bytes, name) = readSlot(context, inputs)
                val text = (values["text"] as? String).orEmpty().trim()
                val image = inputs["image"]?.firstOrNull()?.let { ToolFiles.readUri(context, it.uri) }
                if (text.isEmpty() && image == null) throw IOException("Enter watermark text or choose a watermark image")
                val wm = WatermarkSpec(
                    text = if (image != null && text.isEmpty()) "" else text,
                    imageBytes = image,
                    opacity = dec(values, "opacity", 0.18).coerceIn(0.03, 1.0).toFloat(),
                    rotationDeg = dec(values, "rotation", -35.0).toFloat(),
                    fontSize = dec(values, "fontSize", 46.0).coerceIn(8.0, 160.0).toFloat(),
                    colorArgb = 0xFF4B5563.toInt(),
                    layout = runCatching { WatermarkLayout.valueOf(raw(values, "layout", "CENTER")) }.getOrDefault(WatermarkLayout.CENTER),
                    imageWidthFraction = 0.35f,
                )
                progress("Stamping watermark…", 0.4f, )
                val out = PdfOps.addWatermark(bytes, wm, fonts)
                ToolResult(
                    "Add Watermark", "Watermark added",
                    details = listOf(if (wm.text.isNotBlank()) "Text: ${wm.text.take(40)}" else "Image watermark", "Layout: ${wm.layout.title} · opacity ${"%.0f".format(Locale.US, wm.opacity * 100)}%"),
                    files = listOf(outFile(context, baseNameOf(name) + "_watermarked.pdf", out)),
                    note = spec.note,
                )
            }

            "header-footer" -> {
                val (bytes, name) = readSlot(context, inputs)
                val hf = HeaderFooterSpec(
                    headerText = (values["header"] as? String).orEmpty().trim(),
                    footerText = (values["footer"] as? String).orEmpty().trim(),
                    fontSize = dec(values, "fontSize", 9.0).coerceIn(5.0, 36.0).toFloat(),
                    skipFirst = bool(values, "skipFirst", false),
                    pages = rawOpt(values, "pages").orEmpty(),
                )
                val docTitle = pdfLoad(bytes).use { runCatching { it.documentInformation.title }.getOrNull().orEmpty() }
                progress("Adding header / footer…", 0.4f)
                val out = PdfOps.addHeadersFooters(bytes, hf, title = docTitle.ifBlank { baseNameOf(name) }, fileName = name, sources = fonts)
                val parts = ArrayList<String>()
                if (hf.headerText.isNotBlank()) parts.add("Header: ${hf.headerText}")
                if (hf.footerText.isNotBlank()) parts.add("Footer: ${hf.footerText}")
                if (hf.skipFirst) parts.add("First page skipped")
                ToolResult(
                    "Header & Footer", "Header / footer added",
                    details = parts,
                    files = listOf(outFile(context, baseNameOf(name) + "_header_footer.pdf", out)),
                    note = spec.note,
                )
            }

            /* ===================== Optimize ===================== */

            "compress-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                val level = runCatching { CompressLevel.valueOf(raw(values, "level", "MEDIUM")) }.getOrDefault(CompressLevel.MEDIUM)
                progress("Recompressing PDF (${level.title})…", 0.2f)
                val out = PdfOps.compress(bytes, level)
                val pct = if (bytes.isNotEmpty()) out.size * 100 / bytes.size else 0
                val saved = bytes.size - out.size
                val summary = if (saved > 0) "Size reduced ${formatBytes(bytes.size.toLong())} → ${formatBytes(out.size.toLong())}" else "Compressed copy created"
                ToolResult(
                    "Compress PDF", summary,
                    details = listOf("${formatBytes(bytes.size.toLong())} → ${formatBytes(out.size.toLong())} ($pct% of original)", "Level: ${level.title}"),
                    files = listOf(outFile(context, baseNameOf(name) + "_compressed.pdf", out)),
                    infoLines = if (saved <= 0) listOf("This PDF was already well optimised — the compressed copy is slightly larger. Try a stronger level or keep the original.") else emptyList(),
                    note = spec.note,
                )
            }

            "flatten-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Flattening forms, annotations & layers…", 0.4f)
                val out = PdfOps.flatten(bytes)
                ToolResult(
                    "Flatten PDF", "PDF flattened",
                    details = listOf("Forms, annotations and optional layers merged into page content", "Output: ${formatBytes(out.size.toLong())}"),
                    files = listOf(outFile(context, baseNameOf(name) + "_flattened.pdf", out)),
                    note = spec.note,
                )
            }

            "repair-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Analysing file structure…", 0.2f)
                val res = PdfOps.repair(bytes)
                if (res.bytes.isEmpty() || res.pageCount <= 0) throw IOException("Could not recover any pages from this file. It may be truncated beyond repair.")
                val info = ArrayList<String>()
                info.add("Recovery strategy: ${res.strategy}")
                info.add("Pages recovered: ${res.pageCount}")
                if (!res.warning.isNullOrBlank()) info.add(res.warning!!)
                ToolResult(
                    "Repair PDF", "PDF repaired — ${res.pageCount} page(s) recovered",
                    details = listOf("Strategy: ${res.strategy}", "Output: ${formatBytes(res.bytes.size.toLong())}"),
                    infoLines = info,
                    files = listOf(outFile(context, baseNameOf(name) + "_repaired.pdf", res.bytes)),
                    note = spec.note,
                )
            }

            "invert-pdf", "grayscale-pdf", "sepia-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                val (effect, suffix, title) = when (spec.id) {
                    "invert-pdf" -> Triple(ColorEffect.INVERT, "_dark.pdf", "Invert Colors")
                    "grayscale-pdf" -> Triple(ColorEffect.GRAYSCALE, "_grayscale.pdf", "Grayscale PDF")
                    else -> Triple(ColorEffect.SEPIA, "_sepia.pdf", "Sepia PDF")
                }
                progress("Applying ${effect.title}…", 0.3f)
                val out = PdfOps.applyColorEffect(bytes, effect)
                ToolResult(
                    title, "${effect.title} applied to all pages",
                    details = listOf("Vector text stays selectable", "Output: ${formatBytes(out.size.toLong())}"),
                    files = listOf(outFile(context, baseNameOf(name) + suffix, out)),
                    note = spec.note,
                )
            }

            /* ===================== Secure ===================== */

            "protect-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                val user = (values["user"] as? String).orEmpty()
                val owner = (values["owner"] as? String).orEmpty()
                if (user.isEmpty() && owner.isEmpty()) throw IOException("Enter an open password")
                val perms = PdfPermissions(
                    allowPrint = bool(values, "allowPrint", true),
                    allowCopy = bool(values, "allowCopy", true),
                    allowModify = bool(values, "allowModify", false),
                    allowAnnotate = bool(values, "allowAnnotate", false),
                    allowFillForms = bool(values, "allowModify", false),
                    allowAssemble = bool(values, "allowAssemble", false),
                )
                progress("Encrypting with AES-256…", 0.4f)
                val out = PdfOps.encrypt(bytes, user, owner, perms)
                val allowed = ArrayList<String>()
                allowed.add(if (perms.allowPrint) "print" else "no print")
                allowed.add(if (perms.allowCopy) "copy" else "no copy")
                allowed.add(if (perms.allowModify) "edit" else "no edit")
                allowed.add(if (perms.allowAnnotate) "annotate" else "no annotations")
                ToolResult(
                    "Password Protect", "PDF protected with AES-256",
                    details = listOf("Permissions: ${allowed.joinToString(", ")}", "Open password: ${if (user.isEmpty()) "none (owner password only)" else "set (${user.length} characters)"}", "Output: ${formatBytes(out.size.toLong())}"),
                    infoLines = listOf("There is no password recovery. Store the password safely — without it the file cannot be opened."),
                    files = listOf(outFile(context, baseNameOf(name) + "_protected.pdf", out)),
                    note = spec.note,
                )
            }

            "unlock-pdf" -> {
                val (bytes, name) = readSlot(context, inputs)
                val pw = (values["password"] as? String).orEmpty()
                progress("Removing protection…", 0.3f)
                val out = try {
                    PdfOps.decrypt(bytes, pw)
                } catch (e: InvalidPasswordException) {
                    throw IOException("Incorrect password. Enter the current open password (leave empty only if the PDF opens without one).")
                }
                ToolResult(
                    "Unlock PDF", "Password and restrictions removed",
                    details = listOf("The output opens without a password", "Output: ${formatBytes(out.size.toLong())}"),
                    files = listOf(outFile(context, baseNameOf(name) + "_unlocked.pdf", out)),
                    note = spec.note,
                )
            }

            "clear-metadata" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Clearing metadata…", 0.3f)
                val out = pdfLoad(bytes).use { doc ->
                    PdfOps.clearMetadata(doc)
                    PdfOps.save(doc)
                }
                ToolResult(
                    "Remove Metadata", "Metadata removed",
                    details = listOf("Author, title, subject, keywords, creator, producer, XMP & page labels cleared", "Output: ${formatBytes(out.size.toLong())}"),
                    files = listOf(outFile(context, baseNameOf(name) + "_clean.pdf", out)),
                    note = spec.note,
                )
            }

            "privacy-scan" -> {
                val (bytes, name) = readSlot(context, inputs)
                progress("Scanning for hidden data…", 0.25f)
                val report = PdfOps.scanPrivacy(bytes)
                val files = ArrayList<ResultFile>()
                if (bool(values, "strip", true)) {
                    progress("Creating cleaned copy…", 0.65f)
                    val clean = PdfOps.stripPrivacy(bytes)
                    files.add(outFile(context, baseNameOf(name) + "_cleaned.pdf", clean))
                }
                val lines = ArrayList<String>()
                if (report.findings.isEmpty()) lines.add("No hidden metadata, scripts, attachments or risky annotations were found.")
                for (f in report.findings.take(80)) lines.add("[${f.severity}] ${f.label} — ${f.detail}")
                if (report.findings.size > 80) lines.add("…and ${report.findings.size - 80} more finding(s)")
                val summary = when {
                    report.findings.isEmpty() && files.isNotEmpty() -> "No privacy risks found — cleaned copy saved"
                    report.findings.isEmpty() -> "No privacy risks found"
                    else -> "${report.findings.size} finding(s): ${report.riskCount} high, ${report.mediumCount} medium"
                }
                ToolResult(
                    "Privacy Scanner & Cleaner", summary,
                    details = listOf("${report.pageCount} page(s) scanned", if (files.isNotEmpty()) "Cleaned copy saved (metadata, scripts, embedded files, annotations & hidden layers removed)" else "Scan only — cleaned copy not requested"),
                    infoLines = lines,
                    files = files,
                    note = spec.note,
                )
            }

            "fingerprint-add" -> {
                val (bytes, name) = readSlot(context, inputs)
                val recipient = raw(values, "recipient", "Confidential copy")
                progress("Embedding fingerprint…", 0.4f)
                val out = PdfOps.addFingerprint(bytes, recipient)
                val info = PdfOps.detectFingerprint(out)
                val lines = ArrayList<String>()
                if (info != null) {
                    lines.add("Trace ID: ${info.traceId}")
                    lines.add("Recipient: ${info.recipient}")
                    if (info.source.isNotBlank()) lines.add("Embedded in: ${info.source}")
                }
                ToolResult(
                    "Add Fingerprint", "Traceable fingerprint embedded",
                    details = listOf("Recipient label: $recipient", "Hidden trace stored in custom metadata & XMP"),
                    infoLines = lines,
                    files = listOf(outFile(context, baseNameOf(name) + "_fingerprinted.pdf", out)),
                    note = spec.note,
                )
            }

            "fingerprint-detect" -> {
                val (bytes, _) = readSlot(context, inputs)
                progress("Looking for fingerprints…", 0.3f)
                val info = PdfOps.detectFingerprint(bytes)
                if (info == null) {
                    ToolResult(
                        "Detect Fingerprint", "No FreePdfTool fingerprint found",
                        infoLines = listOf("This PDF does not contain a fingerprint created by FreePdfTool's Add Fingerprint tool. It may have been removed, or the copy was not fingerprinted with this app."),
                    )
                } else {
                    val lines = ArrayList<String>()
                    lines.add("Trace ID: ${info.traceId}")
                    lines.add("Recipient: ${info.recipient}")
                    lines.add("Embedded in: ${info.source}")
                    ToolResult("Detect Fingerprint", "Fingerprint found", infoLines = lines)
                }
            }

            else -> throw IOException("This tool is not available in the generic runner.")
        }
    }

    /* ============================== HTML (shared with custom panel) ============================== */

    suspend fun runHtml(context: Context, inputs: Map<String, List<PickedInput>>, values: Map<String, Any>, progress: ProgressFn): ToolResult = withContext(Dispatchers.Default) {
        val fonts = FontAssets.load(context)
        val url = (values["url"] as? String).orEmpty().trim()
        val fieldHtml = (values["html"] as? String).orEmpty()
        val file = inputs["file"]?.firstOrNull()
        val titleField = (values["title"] as? String).orEmpty().trim()
        var outName = "html.pdf"
        val title: String
        val pdf: ByteArray
        val sourceInfo: String
        when {
            url.isNotEmpty() -> {
                progress("Downloading website…", 0.1f)
                val (html, finalUrl) = HtmlToPdf.fetchPage(url)
                title = titleField.ifBlank { htmlTitle(html) ?: finalUrl.host }
                sourceInfo = "Website: ${finalUrl.host}"
                progress("Laying out page…", 0.5f)
                pdf = HtmlToPdf.convertHtml(context, html, title, finalUrl)
                outName = ToolFiles.sanitizeName(title.take(48), "website") + ".pdf"
            }
            file != null -> {
                progress("Reading HTML file…", 0.2f)
                val bytes = ToolFiles.readUri(context, file.uri)
                val html = decodeHtmlBytes(bytes)
                title = titleField.ifBlank { htmlTitle(html) ?: baseNameOf(file.name) }
                sourceInfo = "File: ${file.name}"
                progress("Laying out page…", 0.5f)
                pdf = HtmlToPdf.convertHtml(context, html, title, null)
                outName = baseNameOf(file.name) + ".pdf"
            }
            fieldHtml.isNotBlank() -> {
                title = titleField.ifBlank { htmlTitle(fieldHtml) ?: "html" }
                sourceInfo = "Pasted HTML"
                progress("Laying out page…", 0.4f)
                pdf = HtmlToPdf.convertHtml(context, fieldHtml, title, null)
                outName = ToolFiles.sanitizeName(title.take(48), "html") + ".pdf"
            }
            else -> throw IOException("Enter a website URL, choose an .html file, or paste HTML code")
        }
        ToolResult(
            "HTML / Website to PDF", "PDF created",
            details = listOf(sourceInfo, "Title: $title", "Output: ${formatBytes(pdf.size.toLong())}"),
            files = listOf(outFile(context, outName, pdf)),
            note = "Text, headings, lists, tables, quotes and images are reflowed by the built-in HTML layout engine. CSS layout and JavaScript are not executed, so the output is a clean reading copy rather than a pixel-perfect screenshot.",
        )
    }

    /* ============================== Split ============================== */

    private fun runSplit(context: Context, inputs: Map<String, List<PickedInput>>, values: Map<String, Any>, progress: ProgressFn): ToolResult {
        val (bytes, name) = readSlot(context, inputs)
        val count = pageCount(bytes)
        val mode = raw(values, "mode", "extract")
        val pagesField = (values["pages"] as? String).orEmpty().trim()
        val base = baseNameOf(name)
        return when (mode) {
            "each" -> {
                progress("Splitting every page…", 0.3f)
                val parts = PdfOps.splitEachPage(bytes)
                progress("Packing ZIP…", 0.8f)
                val zip = PdfOps.zipFiles(parts)
                ToolResult(
                    "Split / Extract PDF", "${parts.size} separate PDF(s) packed into a ZIP",
                    details = listOf("page_001.pdf … page_${parts.size.toString().padStart(3, '0')}.pdf"),
                    files = listOf(outFile(context, base + "_pages.zip", zip)),
                )
            }
            "ranges" -> {
                if (pagesField.isBlank()) throw IOException("Enter page ranges like 1-3, 4-6, 7 — each part becomes its own PDF")
                val parts = pagesField.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.isEmpty()) throw IOException("Enter page ranges like 1-3, 4-6, 7")
                val entries = ArrayList<Pair<String, ByteArray>>()
                for ((i, part) in parts.withIndex()) {
                    progress("Extracting range $part…", 0.1f + 0.7f * i / parts.size)
                    val idx = PdfOps.parsePageList(part, count)
                    val label = part.replace(Regex("[^0-9A-Za-z]+"), "_").trim('_').ifBlank { "part${i + 1}" }
                    var entryName = "${base}_$label.pdf"
                    var n = 2
                    while (entries.any { it.first == entryName }) { entryName = "${base}_${label}_${n++}.pdf" }
                    entries.add(entryName to PdfOps.extractPages(bytes, idx))
                }
                progress("Packing ZIP…", 0.9f)
                val zip = PdfOps.zipFiles(entries)
                ToolResult(
                    "Split / Extract PDF", "${entries.size} PDF(s) packed into a ZIP",
                    details = entries.take(8).map { it.first } + (if (entries.size > 8) listOf("…and ${entries.size - 8} more") else emptyList()),
                    files = listOf(outFile(context, base + "_ranges.zip", zip)),
                )
            }
            else -> {
                val idx = PdfOps.parsePageList(pagesField, count)
                progress("Extracting ${idx.size} page(s)…", 0.3f)
                val out = PdfOps.extractPages(bytes, idx)
                ToolResult(
                    "Split / Extract PDF", "${idx.size} page(s) extracted",
                    details = listOf("Pages: ${idx.take(20).joinToString(", ") { (it + 1).toString() }}${if (idx.size > 20) "…" else ""}", "Source had $count page(s)"),
                    files = listOf(outFile(context, base + "_extracted.pdf", out)),
                )
            }
        }
    }

    /* ============================== custom tool helpers ============================== */

    suspend fun merge(context: Context, files: List<PickedInput>, progress: ProgressFn): ToolResult = withContext(Dispatchers.Default) {
        if (files.size < 2) throw IOException("Choose at least two PDF files to merge")
        val list = ArrayList<ByteArray>()
        for ((i, f) in files.withIndex()) {
            progress("Reading ${f.name} (${i + 1}/${files.size})…", i.toFloat() / files.size * 0.5f)
            list.add(ToolFiles.readUri(context, f.uri))
        }
        progress("Merging ${files.size} PDFs…", 0.6f)
        val merged = PdfOps.merge(list)
        val pages = pageCount(merged)
        val outName = baseNameOf(files[0].name, "merged") + "_merged.pdf"
        ToolResult(
            "Merge PDF", "${files.size} PDFs merged into $pages page(s)",
            details = files.map { it.name }.take(12),
            files = listOf(outFile(context, outName, merged)),
        )
    }

    suspend fun organize(context: Context, picked: PickedInput, placements: List<PagePlacement>, progress: ProgressFn): ToolResult = withContext(Dispatchers.Default) {
        if (placements.isEmpty()) throw IOException("Keep at least one page")
        progress("Reading PDF…", 0.1f)
        val bytes = ToolFiles.readUri(context, picked.uri)
        val original = pageCount(bytes)
        progress("Rebuilding document…", 0.5f)
        val out = PdfOps.organizePages(bytes, placements)
        val removed = original - placements.map { it.sourceIndex }.distinct().size
        val added = placements.size - placements.map { it.sourceIndex }.distinct().size
        val rotated = placements.count { ((it.rotationDelta % 360) + 360) % 360 != 0 }
        val details = ArrayList<String>()
        details.add("$original page(s) in → ${placements.size} page(s) out")
        if (removed > 0) details.add("$removed page(s) removed")
        if (added > 0) details.add("$added page(s) duplicated")
        if (rotated > 0) details.add("$rotated page(s) rotated")
        ToolResult(
            "Organize Pages", "Document rebuilt — ${placements.size} page(s)",
            details = details,
            files = listOf(outFile(context, baseNameOf(picked.name) + "_organized.pdf", out)),
        )
    }

    suspend fun compare(context: Context, a: PickedInput, b: PickedInput, progress: ProgressFn): ToolResult = withContext(Dispatchers.Default) {
        val fonts = FontAssets.load(context)
        progress("Reading document A…", 0.1f)
        val pagesA = ToolFiles.readUri(context, a.uri).let { bytes -> PdfOps.extractPagesText(bytes) }
        progress("Reading document B…", 0.3f)
        val pagesB = ToolFiles.readUri(context, b.uri).let { bytes -> PdfOps.extractPagesText(bytes) }
        if (pagesA.all { it.isBlank() } && pagesB.all { it.isBlank() }) throw IOException("No selectable text found in either PDF. Scanned PDFs need OCR first.")
        progress("Comparing text…", 0.55f)
        val res = CompareEngine.compare(pagesA, pagesB)
        val txt = CompareEngine.toText(res)
        val txtName = "comparison_report.txt"
        progress("Writing report PDF…", 0.75f)
        val pdf = runCatching {
            DocRender.renderDocument(CompareEngine.toBlocks(res, a.name, b.name), fonts, title = "PDF Comparison Report", pageNumbers = true)
        }.getOrNull()
        val txtFile = outFile(context, txtName, txt.toByteArray(Charsets.UTF_8))
        val files = ArrayList<ResultFile>()
        if (pdf != null) files.add(outFile(context, "comparison_report.pdf", pdf))
        files.add(txtFile)
        val details = ArrayList<String>()
        details.add("A: ${a.name} (${pagesA.size} pages) · B: ${b.name} (${pagesB.size} pages)")
        details.add("Similarity: ${"%.1f".format(Locale.US, (1f - res.changeRatio) * 100f)}%")
        ToolResult(
            title = "Compare PDFs",
            summary = res.headline,
            details = details,
            infoLines = listOf("Highlighted changes (first ${res.lines.count { it.kind != CHAURE.FreePdfTool.tools.DiffKind.SAME }} shown):"),
            files = files,
            longText = txt,
            note = "Comparison is text-only (layout, fonts and images are not compared). Scanned pages need OCR first.",
        )
    }

    suspend fun pagesText(context: Context, picked: PickedInput): List<String> = withContext(Dispatchers.IO) {
        val bytes = ToolFiles.readUri(context, picked.uri)
        PdfOps.extractPagesText(bytes)
    }

    suspend fun scanToPdf(context: Context, images: List<ByteArray>, pageSize: String, enhance: Boolean, progress: ProgressFn): ToolResult = withContext(Dispatchers.Default) {
        if (images.isEmpty()) throw IOException("Capture or add at least one photo first")
        progress("Preparing ${images.size} page(s)…", 0.05f)
        val pdf = AndroidPdf.imagesToPdf(context, images, pageSize, if (pageSize == "FIT") 14f else 22f) { d, t ->
            progress("Building PDF — page $d / $t…", 0.2f + 0.75f * d / t.coerceAtLeast(1))
        }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(java.util.Date())
        ToolResult(
            "Scan Photo to PDF", "Scanned PDF created — ${images.size} page(s)",
            details = listOf("Page size: ${if (pageSize == "FIT") "fits each photo" else "A4 portrait"}", "Output: ${formatBytes(pdf.size.toLong())}", "Tip: run OCR Searchable PDF next to make scans text-searchable."),
            files = listOf(outFile(context, "scan_$stamp.pdf", pdf)),
        )
    }
}
