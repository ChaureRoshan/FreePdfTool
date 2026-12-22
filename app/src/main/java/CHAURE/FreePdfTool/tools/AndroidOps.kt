package CHAURE.FreePdfTool.tools

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import CHAURE.FreePdfTool.OcrEngine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/* ============================== assets / files ============================== */

object FontAssets {
    @Volatile private var cached: FontSources? = null

    fun load(context: Context): FontSources {
        cached?.let { return it }
        val app = context.applicationContext
        fun read(name: String): ByteArray? = runCatching { app.assets.open("fonts/$name").use { it.readBytes() } }.getOrNull()
        val s = FontSources(
            regular = read("LiberationSans-Regular.ttf"),
            bold = read("LiberationSans-Bold.ttf"),
            italic = read("LiberationSans-Italic.ttf"),
            boldItalic = read("LiberationSans-BoldItalic.ttf"),
            mono = read("LiberationMono-Regular.ttf"),
            monoBold = read("LiberationMono-Bold.ttf"),
        )
        cached = s
        return s
    }
}

object ToolFiles {
    const val MAX_INPUT_BYTES: Long = 180L * 1024 * 1024

    fun workDir(context: Context): File = File(context.cacheDir, "tools").apply { mkdirs() }

    fun sanitizeName(name: String, fallback: String = "document"): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val clean = base.map { c -> if (c.isLetterOrDigit() || c in "._- ()[]") c else '_' }.joinToString("").trim().trim('.')
        return clean.ifBlank { fallback }
    }

    fun displayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { return sanitizeName(it) }
                }
            }
        }
        return sanitizeName(uri.lastPathSegment ?: "document")
    }

    fun readUri(context: Context, uri: Uri, maxBytes: Long = MAX_INPUT_BYTES): ByteArray {
        // In-document tools hand over the open PDF as a private file:// URI.
        // Read that directly instead of round-tripping through ContentResolver.
        val input = if (uri.scheme == "file") {
            val path = uri.path ?: throw IOException("Could not open the selected file")
            File(path).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }
        input?.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw IOException("File is too large (limit ${maxBytes / (1024 * 1024)} MB)")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
        throw IOException("Could not open the selected file")
    }

    fun readUriLimited(context: Context, uri: Uri, maxBytes: Long = MAX_INPUT_BYTES): ByteArray = readUri(context, uri, maxBytes)

    fun writeToUri(context: Context, uri: Uri, file: File) {
        context.contentResolver.openOutputStream(uri, "w")?.use { out ->
            file.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
        } ?: throw IOException("Could not open the destination for writing")
    }

    fun writeToUri(context: Context, uri: Uri, bytes: ByteArray) {
        context.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
            ?: throw IOException("Could not open the destination for writing")
    }

    fun shareUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)

    fun shareIntent(context: Context, file: File, mime: String, title: String = "Share"): Intent {
        val uri = shareUri(context, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title)
    }

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "txt", "md" -> "text/plain"
        "html", "htm" -> "text/html"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "epub" -> "application/epub+zip"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "wav" -> "audio/wav"
        else -> "application/octet-stream"
    }
}

/* ============================== Android PDF rendering ============================== */

object AndroidPdf {

    // Renders the selected pages (0-based) and hands each bitmap to `onPage`.
    // The bitmap is recycled by the caller or reused after onPage returns.
    suspend fun renderEach(
        context: Context,
        pdf: ByteArray,
        dpi: Int,
        pages: List<Int>? = null,
        maxPixels: Long = 18_000_000L,
        onPage: (index: Int, bitmap: Bitmap, widthPt: Float, heightPt: Float) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "tools/render").apply { mkdirs() }
        val tmp = File.createTempFile("src", ".pdf", dir)
        try {
            tmp.writeBytes(pdf)
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount
                    val targets = pages ?: (0 until count).toList()
                    if (targets.isEmpty()) throw IOException("The PDF has no pages")
                    for (idx in targets) {
                        if (idx !in 0 until count) throw IllegalArgumentException("Page ${idx + 1} does not exist (1–$count)")
                        renderer.openPage(idx).use { page ->
                            val wPt = page.width.toFloat()
                            val hPt = page.height.toFloat()
                            val base = dpi.coerceIn(36, 600) / 72f
                            var w = ceil(wPt * base).toInt().coerceAtLeast(1)
                            var h = ceil(hPt * base).toInt().coerceAtLeast(1)
                            // Safety cap for enormous pages.
                            val px = w.toLong() * h.toLong()
                            if (px > maxPixels) {
                                val f = kotlin.math.sqrt(maxPixels.toDouble() / px)
                                w = (w * f).toInt().coerceAtLeast(1)
                                h = (h * f).toInt().coerceAtLeast(1)
                            }
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            try {
                                onPage(idx, bmp, wPt, hPt)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }
        } finally {
            tmp.delete()
        }
    }

    suspend fun renderSelected(context: Context, pdf: ByteArray, dpi: Int, pages: List<Int>?, maxPages: Int = 80, progress: ((Int, Int) -> Unit)? = null): List<Pair<Int, Bitmap>> = withContext(Dispatchers.Default) {
        val out = ArrayList<Pair<Int, Bitmap>>()
        val total = pages?.size ?: runCatching { PDDocument.load(pdf).use { it.numberOfPages } }.getOrDefault(1)
        if (total > maxPages) throw IOException("Too many pages to preview at once (limit $maxPages). Use a page range.")
        renderEach(context, pdf, dpi, pages) { idx, bmp, _, _ ->
            out.add(idx to bmp.copy(Bitmap.Config.ARGB_8888, false))
            progress?.invoke(out.size, total)
        }
        out
    }

    fun decodeImage(bytes: ByteArray, maxDim: Int = 3200): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        // EXIF orientation
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val rotated = rotateByExif(decoded, orientation)
        return rotated
    }

    private fun rotateByExif(src: Bitmap, orientation: Int): Bitmap {
        val m = AndroidMatrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return src
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out != src) src.recycle()
        return out
    }

    fun flattenOnWhite(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(src, 0f, 0f, null)
        return out
    }

    fun bitmapToJpeg(bmp: Bitmap, quality: Int = 88): ByteArray {
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(30, 100), bos)
        return bos.toByteArray()
    }

    fun bitmapToPng(bmp: Bitmap): ByteArray {
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return bos.toByteArray()
    }

    suspend fun pdfToImages(
        context: Context,
        pdf: ByteArray,
        format: String,
        dpi: Int,
        pages: List<Int>?,
        progress: (Int, Int) -> Unit,
    ): List<Pair<String, ByteArray>> = withContext(Dispatchers.Default) {
        val out = ArrayList<Pair<String, ByteArray>>()
        val ext = if (format.lowercase() == "png") "png" else "jpg"
        val total = pages?.size ?: runCatching { PDDocument.load(pdf).use { it.numberOfPages } }.getOrDefault(1)
        renderEach(context, pdf, dpi, pages) { idx, bmp, _, _ ->
            val bytes = if (ext == "png") bitmapToPng(bmp) else bitmapToJpeg(bmp, 90)
            out.add("page_${(idx + 1).toString().padStart(3, '0')}.$ext" to bytes)
            progress(out.size, total)
        }
        out
    }

    suspend fun imagesToPdf(
        context: Context,
        images: List<ByteArray>,
        pageSize: String,
        marginPt: Float,
        progress: ((Int, Int) -> Unit)? = null,
    ): ByteArray = withContext(Dispatchers.Default) {
        if (images.isEmpty()) throw IOException("Choose at least one image")
        PDDocument().use { doc ->
            for ((i, bytes) in images.withIndex()) {
                var bmp = decodeImage(bytes, 3400) ?: throw IOException("Unsupported or corrupt image #${i + 1} (use JPG/PNG/WebP)")
                val opaque = flattenOnWhite(bmp)
                if (opaque !== bmp) bmp.recycle()
                bmp = opaque
                try {
                    if (pageSize == "FIT") {
                        val k = 0.5f // ~144 dpi logical size mapped to points, capped
                        var wPt = bmp.width * k
                        var hPt = bmp.height * k
                        val maxDim = 1600f
                        if (max(wPt, hPt) > maxDim) {
                            val f = maxDim / max(wPt, hPt)
                            wPt *= f; hPt *= f
                        }
                        val m = marginPt.coerceIn(0f, 100f)
                        val pw = max(72f, wPt + 2 * m)
                        val ph = max(72f, hPt + 2 * m)
                        val page = PDPage(PDRectangle(0f, 0f, pw, ph))
                        doc.addPage(page)
                        val img = if (bmp.width * bmp.height > 1_800_000) JPEGFactory.createFromImage(doc, bmp, 0.86f) else LosslessFactory.createFromImage(doc, bmp)
                        PDPageContentStream(doc, page).use { cs -> cs.drawImage(img, m, m, wPt, hPt) }
                    } else {
                        val page = PDPage(PDRectangle.A4)
                        doc.addPage(page)
                        val m = (if (marginPt <= 0f) 20f else marginPt).coerceIn(0f, 120f)
                        val availW = PDRectangle.A4.width - 2 * m
                        val availH = PDRectangle.A4.height - 2 * m
                        val scale = min(availW / bmp.width, availH / bmp.height)
                        val dw = bmp.width * scale
                        val dh = bmp.height * scale
                        val x = (PDRectangle.A4.width - dw) / 2f
                        val y = (PDRectangle.A4.height - dh) / 2f
                        val img = if (bmp.width * bmp.height > 1_800_000) JPEGFactory.createFromImage(doc, bmp, 0.86f) else LosslessFactory.createFromImage(doc, bmp)
                        PDPageContentStream(doc, page).use { cs ->
                            cs.drawImage(img, x, y, dw, dh)
                            if (marginPt > 0f) {
                                cs.setNonStrokingColor(0.88f, 0.89f, 0.91f)
                                cs.addRect(x, y, dw, dh)
                                cs.setLineWidth(0.6f)
                                cs.setStrokingColor(0.8f, 0.82f, 0.86f)
                                cs.stroke()
                            }
                        }
                    }
                    progress?.invoke(i + 1, images.size)
                } finally {
                    bmp.recycle()
                }
            }
            if (doc.numberOfPages == 0) throw IOException("No images could be added")
            runCatching { doc.documentInformation.creator = "FreePdfTool" }
            PdfOps.save(doc)
        }
    }

    // OCR the rendered pages and add an invisible text layer over the original
    // page content. The exported PDF keeps the original page + selectable text.
    suspend fun ocrSearchable(
        context: Context,
        pdf: ByteArray,
        dpi: Int,
        pages: List<Int>?,
        progress: (Int, Int) -> Unit,
    ): ByteArray = withContext(Dispatchers.Default) {
        val doc = PDDocument.load(pdf)
        try {
            val pageCount = doc.numberOfPages
            val targets = pages ?: (0 until pageCount).toList()
            val fonts = DocFonts(doc, FontAssets.load(context))
            val font = fonts.regular
            val perPageWords = HashMap<Int, List<OcrEngine.Word>>()
            renderEach(context, pdf, dpi, targets) { idx, bmp, _, _ ->
                perPageWords[idx] = OcrEngine.recognize(context, bmp)
                progress(perPageWords.size, targets.size)
            }
            var totalWords = 0
            for (idx in targets) {
                val words = perPageWords[idx] ?: continue
                if (words.isEmpty()) continue
                val page = doc.getPage(idx)
                val box = page.mediaBox
                val bmpW: Float
                val bmpH: Float
                // Reconstruct the rendered pixel size from the page aspect and the
                // coordinate mapping used by OcrEngine (pixels of the rendered bitmap).
                // renderEach capped max pixels to 18M; mirror that cap here.
                val base = dpi.coerceIn(36, 600) / 72f
                var w = ceil(box.width * base).toInt().coerceAtLeast(1)
                var h = ceil(box.height * base).toInt().coerceAtLeast(1)
                val px = w.toLong() * h.toLong()
                if (px > 18_000_000L) {
                    val f = kotlin.math.sqrt(18_000_000.0 / px)
                    w = (w * f).toInt().coerceAtLeast(1)
                    h = (h * f).toInt().coerceAtLeast(1)
                }
                bmpW = w.toFloat(); bmpH = h.toFloat()
                val sx = box.width / bmpW
                val sy = box.height / bmpH
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    for (word in words) {
                        val text = word.text.trim()
                        if (text.isEmpty()) continue
                        val safe = PdfTextUtil.safe(font, text)
                        if (safe.isBlank()) continue
                        val hPt = (word.bottom - word.top) * sy
                        if (hPt < 2f) continue
                        val size = (hPt * 0.86f).coerceIn(3f, 400f)
                        val natural = PdfTextUtil.width(font, size, safe)
                        val targetW = (word.right - word.left) * sx
                        val hScale = if (natural > 0.01f && targetW > 0f) (targetW / natural).coerceIn(0.2f, 5f) else 1f
                        val x = box.lowerLeftX + word.left * sx
                        val baseline = box.lowerLeftY + (bmpH - word.bottom) * sy + hPt * 0.18f
                        cs.beginText()
                        cs.setFont(font, size)
                        cs.setRenderingMode(RenderingMode.NEITHER)
                        cs.setTextMatrix(Matrix(hScale, 0f, 0f, 1f, x, baseline))
                        cs.showText(safe)
                        cs.endText()
                        totalWords++
                    }
                }
            }
            if (totalWords == 0) throw IOException("No text was recognized. Make sure the scan is clear and upright, and try a higher DPI / Enhanced scan.")
            runCatching { doc.documentInformation.creator = "FreePdfTool OCR Searchable PDF" }
            PdfOps.save(doc)
        } finally {
            runCatching { doc.close() }
        }
    }

    suspend fun pdfToSlideImages(context: Context, pdf: ByteArray, dpi: Int, progress: (Int, Int) -> Unit): List<SlideImage> = withContext(Dispatchers.Default) {
        val out = ArrayList<SlideImage>()
        val total = runCatching { PDDocument.load(pdf).use { it.numberOfPages } }.getOrDefault(1)
        renderEach(context, pdf, dpi) { _, bmp, _, _ ->
            // Slides are full-colour JPEGs; reuse the actual (possibly capped) bitmap dimensions for aspect ratio.
            out.add(SlideImage(bitmapToJpeg(bmp, 86), bmp.width, bmp.height))
            progress(out.size, total)
        }
        out
    }

    fun qrBitmap(text: String, sizePx: Int = 640): Bitmap? = runCatching {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"))
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) pixels[off + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
        }
        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }.getOrNull()
}

/* ============================== TTS: PDF -> WAV ============================== */

data class AudioResult(val bytes: ByteArray, val spokenPages: Int, val totalPages: Int, val characters: Int, val truncated: Boolean, val durationMs: Long)

object TtsAudio {

    private fun chunkText(text: String, maxLen: Int): List<String> {
        val clean = text.replace("\r\n", "\n").replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
            .replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{2,}"), "\n").trim()
        if (clean.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val sentences = TextAnalysis.sentences(clean, 400).ifEmpty { listOf(clean) }
        val cur = StringBuilder()
        for (s in sentences) {
            var sentence = s
            while (sentence.length > maxLen) {
                if (cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) }
                var cut = sentence.lastIndexOf(' ', maxLen)
                if (cut < maxLen / 2) cut = maxLen
                out.add(sentence.substring(0, cut).trim())
                sentence = sentence.substring(cut).trim()
            }
            if (sentence.isEmpty()) continue
            if (cur.isNotEmpty() && cur.length + 1 + sentence.length > maxLen) {
                out.add(cur.toString()); cur.setLength(0)
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(sentence)
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    // Splits pages into TTS chunks (bounded length), records which pages were included.
    fun plan(pages: List<String>, maxChars: Int = 45000): Triple<List<String>, Int, Boolean> {
        val chunks = ArrayList<String>()
        var used = 0
        var spokenPages = 0
        var truncated = false
        for ((idx, page) in pages.withIndex()) {
            val text = page.trim()
            if (text.isEmpty()) continue
            val pageChunks = chunkText(text, 2800)
            val chars = pageChunks.sumOf { it.length }
            if (used + chars > maxChars) {
                truncated = idx < pages.size - 1 || used + chars > maxChars
                // Include as much of this page as fits.
                var remaining = maxChars - used
                for (c in pageChunks) {
                    if (remaining <= 0) break
                    val part = if (c.length <= remaining) c else c.substring(0, c.lastIndexOf(' ', remaining).coerceAtLeast(0)).trim()
                    if (part.isNotEmpty()) { chunks.add(part); used += part.length }
                    remaining -= c.length
                }
                if (used > 0) spokenPages++
                break
            }
            chunks.addAll(pageChunks)
            used += chars
            spokenPages++
        }
        return Triple(chunks, spokenPages, truncated)
    }

    suspend fun synthesize(context: Context, chunks: List<String>): List<ByteArray> = withContext(Dispatchers.Main) {
        if (chunks.isEmpty()) throw IOException("No readable text found to speak")
        suspendCancellableCoroutine { cont ->
            val app = context.applicationContext
            val dir = File(app.cacheDir, "tools/tts").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val handler = Handler(Looper.getMainLooper())
            var tts: TextToSpeech? = null
            var index = 0
            var finished = false
            var timedOut: Runnable? = null

            fun finishError(message: String) {
                if (finished) return
                finished = true
                timedOut?.let { handler.removeCallbacks(it) }
                runCatching { tts?.stop(); tts?.shutdown() }
                if (cont.isActive) cont.resumeWithException(IOException(message))
            }

            fun finishSuccess() {
                if (finished) return
                finished = true
                timedOut?.let { handler.removeCallbacks(it) }
                runCatching { tts?.stop(); tts?.shutdown() }
                val files = (0 until index).map { File(dir, "part_${it.toString().padStart(4, '0')}.wav") }
                // Read files off the main thread.
                Thread {
                    try {
                        val parts = files.map { f ->
                            if (!f.exists() || f.length() < 44) throw IOException("Text-to-speech produced no audio")
                            f.readBytes()
                        }
                        if (cont.isActive) cont.resume(parts)
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    } finally {
                        files.forEach { it.delete() }
                    }
                }.start()
            }

            fun nextChunk() {
                if (finished) return
                if (index >= chunks.size) { finishSuccess(); return }
                val i = index
                val file = File(dir, "part_${i.toString().padStart(4, '0')}.wav")
                val params = Bundle()
                val res = try {
                    tts?.synthesizeToFile(chunks[i], params, file, "fpt_$i")
                } catch (t: Throwable) {
                    finishError("Text-to-speech failed: ${t.message}")
                    return
                }
                if (res != TextToSpeech.SUCCESS) finishError("Text-to-speech could not synthesize audio (speech engine unavailable or storage full)")
            }

            val listener = object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    handler.post {
                        if (finished) return@post
                        index++
                        nextChunk()
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handler.post { finishError("Text-to-speech engine reported an error") }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    handler.post { finishError("Text-to-speech engine error (code $errorCode)") }
                }
            }

            try {
                tts = TextToSpeech(app) { status ->
                    handler.post {
                        if (finished) return@post
                        if (status != TextToSpeech.SUCCESS) {
                            finishError("Text-to-speech is not available on this device (install/enable a TTS engine in system settings)")
                            return@post
                        }
                        val engine = tts ?: return@post
                        engine.setOnUtteranceProgressListener(listener)
                        var lang = engine.setLanguage(Locale.US)
                        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                            lang = engine.setLanguage(Locale.ENGLISH)
                        }
                        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                            val def = engine.setLanguage(Locale.getDefault())
                            if (def == TextToSpeech.LANG_MISSING_DATA || def == TextToSpeech.LANG_NOT_SUPPORTED) {
                                finishError("No speech voice is installed for English. Install a Text-to-speech voice in Android settings → Accessibility → Text-to-speech output.")
                                return@post
                            }
                        }
                        engine.setSpeechRate(1.0f)
                        val t = timedOut
                        if (t != null) handler.postDelayed(t, 45000L + chunks.sumOf { it.length } * 110L)
                        nextChunk()
                    }
                }
                timedOut = Runnable { finishError("Text-to-speech timed out. The speech engine may be busy or missing a voice.") }
            } catch (t: Throwable) {
                finishError("Could not start text-to-speech: ${t.message}")
            }

            cont.invokeOnCancellation {
                handler.post {
                    finished = true
                    timedOut?.let { handler.removeCallbacks(it) }
                    runCatching { tts?.stop(); tts?.shutdown() }
                }
            }
        }
    }

    suspend fun pdfToAudio(
        context: Context,
        pagesText: List<String>,
        progress: (String, Float?) -> Unit,
    ): AudioResult = withContext(Dispatchers.Default) {
        progress("Preparing text…", 0.02f)
        val (chunks, spokenPages, truncated) = plan(pagesText)
        if (chunks.isEmpty()) throw IOException("No readable text found. Scanned PDFs need OCR first.")
        val chars = chunks.sumOf { it.length }
        progress("Speaking $chars characters with the device TTS engine…", 0.1f)
        val parts = synthesize(context, chunks)
        progress("Joining audio…", 0.9f)
        val wav = WavUtil.concat(parts)
        AudioResult(wav, spokenPages, pagesText.size, chars, truncated, WavUtil.durationMs(wav))
    }
}

/* ============================== HTML -> PDF ============================== */

// Renders HTML (pasted, fetched from a URL or an .html/.htm attachment) to a
// paginated PDF with the built-in layout engine. Supports headings, paragraphs,
// lists, tables, quotes, code blocks, rules and images (data: URIs, http(s)
// URLs relative to the page). CSS layout / JavaScript are intentionally not
// executed — the output is a clean reflowed reading copy, not a pixel clone.
object HtmlToPdf {

    private fun fetchBytes(url: java.net.URL, maxBytes: Int = 6 * 1024 * 1024, timeoutMs: Int = 12000): ByteArray? = runCatching {
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) FreePdfTool")
        conn.setRequestProperty("Accept", "*/*")
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val len = conn.contentLengthLong
            if (len > maxBytes) return@runCatching null
            conn.inputStream.use { input ->
                val bos = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return@runCatching null
                    bos.write(buf, 0, n)
                }
                bos.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun convert(
        html: String,
        fonts: FontSources = FontSources.STANDARD,
        title: String = "",
        resolveImage: ((String) -> ByteArray?)? = null,
    ): ByteArray {
        if (html.isBlank()) throw IOException("There is no HTML to convert")
        val blocks = HtmlBlocks.parse(html, resolveImage)
        if (blocks.isEmpty()) throw IOException("No readable text was found in this HTML")
        return DocRender.renderDocument(blocks, fonts, title = title, pageNumbers = true)
    }

    fun resolveImageBytes(src: String, baseUrl: java.net.URL? = null): ByteArray? {
        val s = src.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("data:", ignoreCase = true)) return runCatching { EpubParser.decodeDataUri(s) }.getOrNull()
        val target = runCatching {
            when {
                s.startsWith("http://", true) || s.startsWith("https://", true) -> java.net.URL(s)
                baseUrl != null -> java.net.URL(baseUrl, s)
                else -> null
            }
        }.getOrNull() ?: return null
        val bytes = fetchBytes(target) ?: return null
        // Must look like an image (JPEG/PNG/GIF/WebP/BMP) — keeps HTML -> PDF from embedding scripts/pages.
        return if (looksLikeImage(bytes)) bytes else null
    }

    private fun looksLikeImage(b: ByteArray): Boolean {
        if (b.size < 16) return false
        fun at(i: Int): Int = b[i].toInt() and 0xFF
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return true
        if (at(0) == 0xFF && at(1) == 0xD8) return true
        if (at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46) return true
        if (at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 && at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50) return true
        if (at(0) == 0x42 && at(1) == 0x4D) return true
        return false
    }

    suspend fun convertHtml(
        context: Context,
        html: String,
        title: String = "",
        baseUrl: java.net.URL? = null,
    ): ByteArray = withContext(Dispatchers.Default) {
        val fonts = FontAssets.load(context)
        val resolved = object : LinkedHashMap<String, ByteArray?>() {
            override fun get(key: String): ByteArray? {
                if (containsKey(key)) return super.get(key)
                val v = resolveImageBytes(key, baseUrl)
                put(key, v)
                return v
            }
        }
        convert(html, fonts, title) { src -> resolved[src] }
    }

    // Fetches an http(s) page and returns the decoded HTML plus its final URL.
    suspend fun fetchPage(url: String): Pair<String, java.net.URL> = withContext(Dispatchers.IO) {
        var current = url.trim()
        if (!current.startsWith("http://", true) && !current.startsWith("https://", true)) {
            current = "https://$current"
        }
        var lastError: Throwable? = null
        for (attempt in 0 until 3) {
            try {
                val u = java.net.URL(current)
                val conn = u.openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 FreePdfTool")
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IOException("Website returned HTTP $code")
                    val len = conn.contentLengthLong
                    if (len > 12L * 1024 * 1024) throw IOException("Page is too large to convert")
                    val raw = conn.inputStream.use { input ->
                        val bos = ByteArrayOutputStream()
                        val buf = ByteArray(32 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > 12 * 1024 * 1024) throw IOException("Page is too large to convert")
                            bos.write(buf, 0, n)
                        }
                        bos.toByteArray()
                    }
                    val charset = runCatching { conn.contentType?.let { ct -> Regex("charset=([\\w\\-]+)", RegexOption.IGNORE_CASE).find(ct)?.groupValues?.get(1) } }.getOrNull() ?: "UTF-8"
                    val text = runCatching { String(raw, java.nio.charset.Charset.forName(charset)) }.getOrDefault(String(raw, Charsets.UTF_8))
                    return@withContext text to u
                } finally {
                    conn.disconnect()
                }
            } catch (t: Throwable) {
                lastError = t
                if (attempt < 2) kotlinx.coroutines.delay(500L * (attempt + 1))
            }
        }
        throw IOException("Could not fetch the website: ${lastError?.message ?: "network error"}")
    }
}

/* ============================== Scan processing (pure Android Bitmap heuristics) ============================== */

object ScanProcessor {

    enum class Mode(val title: String) { ORIGINAL("Original"), ENHANCE("Enhance"), GRAYSCALE("Grayscale"), BLACK_WHITE("B&W text") }

    // Returns a new bitmap (the input is not recycled). Applies auto-crop to the
    // page silhouette (when found), skew correction and the chosen enhancement.
    fun process(src: Bitmap, autoCrop: Boolean, deskew: Boolean, mode: Mode): Bitmap {
        var bmp = src.copy(Bitmap.Config.ARGB_8888, false)
        if (autoCrop) {
            val cropped = autoCropBitmap(bmp)
            if (cropped !== bmp) {
                val same = cropped.width == bmp.width && cropped.height == bmp.height
                if (!same) { bmp.recycle(); bmp = cropped } else cropped.recycle()
            }
        }
        if (deskew) {
            val angle = estimateSkew(bmp)
            if (abs(angle) >= 0.8f) {
                val rotated = rotateBitmap(bmp, angle)
                if (rotated !== bmp) { bmp.recycle(); bmp = rotated }
            }
        }
        if (mode != Mode.ORIGINAL) {
            val adjusted = applyMode(bmp, mode)
            if (adjusted !== bmp) { bmp.recycle(); bmp = adjusted }
        }
        return bmp
    }

    private fun abs(v: Float): Float = kotlin.math.abs(v)

    private fun toGrayScaled(src: Bitmap, targetW: Int): Triple<IntArray, Int, Int> {
        val targetH = (src.height.toFloat() * targetW / src.width).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(src, targetW, targetH, true)
        val w = small.width; val h = small.height
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== src) small.recycle()
        // No luminance array needed by callers; return raw ARGB pixels at low res.
        return Triple(px, w, h)
    }

    private fun lum(argb: Int): Int = ((argb shr 16 and 0xFF) * 299 + (argb shr 8 and 0xFF) * 587 + (argb and 0xFF) * 114) / 1000

    private fun autoCropBitmap(src: Bitmap): Bitmap {
        val (px, w, h) = toGrayScaled(src, 180)
        if (w < 24 || h < 24) return src
        // Background = median luminance of the 2-pixel border.
        val border = ArrayList<Int>()
        for (x in 0 until w) {
            for (d in 0..1) { border.add(lum(px[x + d * w])); border.add(lum(px[x + (h - 1 - d) * w])) }
        }
        for (y in 0 until h) {
            for (d in 0..1) { border.add(lum(px[d + y * w])); border.add(lum(px[(w - 1 - d) + y * w])) }
        }
        border.sort()
        val bg = border[border.size / 2]
        // Contrast = median abs diff of border (noise estimate).
        var noise = 0
        for (b in border) noise += kotlin.math.abs(b - bg)
        val noiseAvg = noise / border.size.coerceAtLeast(1)
        val thresh = max(34, 24 + noiseAvg * 2)

        // Row & column projections of foreground pixels (differs from background).
        val rowCount = IntArray(h)
        val colCount = IntArray(w)
        var fg = 0
        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                if (kotlin.math.abs(lum(px[off + x]) - bg) > thresh) {
                    rowCount[y]++; colCount[x]++; fg++
                }
            }
        }
        val total = w * h
        if (fg < total * 0.06 || fg > total * 0.985) return src
        val rowThresh = max(1, (w * 0.06f).toInt())
        val colThresh = max(1, (h * 0.06f).toInt())
        var top = 0
        while (top < h && rowCount[top] < rowThresh) top++
        var bottom = h - 1
        while (bottom > top && rowCount[bottom] < rowThresh) bottom--
        var left = 0
        while (left < w && colCount[left] < colThresh) left++
        var right = w - 1
        while (right > left && colCount[right] < colThresh) right--
        if (bottom <= top || right <= left) return src
        val bw = right - left + 1
        val bh = bottom - top + 1
        // Ignore tiny crops (noise) or crops that barely trim anything.
        if (bw < w * 0.45f || bh < h * 0.45f) return src
        if (bw > w * 0.985f && bh > h * 0.985f) return src
        // Map back with a small safety margin.
        val sx = src.width.toFloat() / w
        val sy = src.height.toFloat() / h
        val pad = 0.5f
        val x0 = ((left - pad) * sx).toInt().coerceIn(0, src.width - 1)
        val y0 = ((top - pad) * sy).toInt().coerceIn(0, src.height - 1)
        val x1 = ((right + 1 + pad) * sx).toInt().coerceIn(x0 + 1, src.width)
        val y1 = ((bottom + 1 + pad) * sy).toInt().coerceIn(y0 + 1, src.height)
        // Reject crops that only trim a tiny sliver (< 1.5% any edge) — likely noise.
        if (x0 < src.width * 0.015f && y0 < src.height * 0.015f && (src.width - x1) < src.width * 0.015f && (src.height - y1) < src.height * 0.015f) return src
        return Bitmap.createBitmap(src, x0, y0, x1 - x0, y1 - y0)
    }

    // Projection-profile skew estimation: find the angle with the sharpest
    // horizontal text-line profile. Positive result = content is rotated CCW.
    private fun estimateSkew(src: Bitmap): Float {
        val (px, w, h) = toGrayScaled(src, 220)
        if (w < 30 || h < 30) return 0f
        // Otsu threshold for ink.
        val hist = IntArray(256)
        for (p in px) hist[lum(p)]++
        var sum = 0L
        for (i in 0..255) sum += i.toLong() * hist[i]
        var sumB = 0L; var wB = 0; var maxVar = -1.0; var threshold = 128
        val total = px.size
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t.toLong() * hist[t]
            val mB = sumB.toDouble() / wB
            val mF = (sum - sumB).toDouble() / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > maxVar) { maxVar = between; threshold = t }
        }
        // Ink bitmap (dark pixels); if mostly dark (dark mode scan) invert logic.
        val darkCount = px.count { lum(it) <= threshold }
        val inkIsDark = darkCount <= total * 0.55
        fun isInk(x: Int, y: Int): Boolean {
            val l = lum(px[y * w + x])
            return if (inkIsDark) l <= threshold else l > threshold
        }
        // Bilinear-ish nearest sampling by angle.
        fun score(deg: Float): Double {
            val rad = Math.toRadians(deg.toDouble())
            val cs = kotlin.math.cos(rad).toFloat(); val sn = kotlin.math.sin(rad).toFloat()
            val cx = w / 2f; val cy = h / 2f
            val rows = DoubleArray(h)
            val samplesX = 100
            val step = w / samplesX
            for (y in 0 until h) {
                var c = 0
                // sample every 2nd pixel for speed
                var xi = 0
                while (xi < samplesX) {
                    val x = (xi * step).toInt()
                    val dx = x - cx; val dy = y - cy
                    val rx = (dx * cs - dy * sn + cx).toInt()
                    val ry = (dx * sn + dy * cs + cy).toInt()
                    if (rx in 0 until w && ry in 0 until h && isInk(rx, ry)) c++
                    xi++
                }
                rows[y] = c.toDouble()
            }
            // Sharpness: sum of squared differences between adjacent rows.
            var s = 0.0
            for (y in 1 until h) { val d = rows[y] - rows[y - 1]; s += d * d }
            return s
        }
        var bestAngle = 0f
        var bestScore = -1.0
        var a = -7f
        while (a <= 7.001f) {
            val s = score(a)
            if (s > bestScore) { bestScore = s; bestAngle = a }
            a += 0.5f
        }
        // Confirm against 0: only deskew when noticeably better.
        val zero = score(0f)
        if (bestScore < zero * 1.03) return 0f
        return bestAngle
    }

    private fun rotateBitmap(src: Bitmap, degrees: Float): Bitmap {
        // degrees > 0 means content appears rotated counter-clockwise in image space, so rotate clockwise to fix.
        val m = AndroidMatrix()
        m.postRotate(-degrees)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        // Scale slightly to hide white corner wedges from rotation.
        val k = 1f + (kotlin.math.abs(degrees) / 90f) + 0.01f
        val m2 = AndroidMatrix()
        m2.postRotate(-degrees, src.width / 2f, src.height / 2f)
        m2.postScale(k, k, src.width / 2f, src.height / 2f)
        c.drawBitmap(src, m2, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun applyMode(src: Bitmap, mode: Mode): Bitmap {
        val w = src.width; val h = src.height
        if (w.toLong() * h > 16_000_000L) {
            // Avoid OOM on very large scans: process a scaled copy.
            val f = kotlin.math.sqrt(16_000_000.0 / (w.toLong() * h))
            val small = Bitmap.createScaledBitmap(src, (w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1), true)
            val out = applyMode(small, mode)
            if (small !== src) small.recycle()
            return out
        }
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val hist = IntArray(256)
        for (p in px) hist[lum(p)]++
        // Percentile stretch (1% .. 99%): robust auto-levels.
        val lowCount = (px.size * 0.01).toInt(); val highCount = (px.size * 0.99).toInt()
        var acc = 0; var lo = 0; var hi = 255
        for (i in 0..255) { acc += hist[i]; if (acc >= lowCount) { lo = i; break } }
        acc = 0
        for (i in 0..255) { acc += hist[i]; if (acc >= highCount) { hi = i; break } }
        if (hi - lo < 24) { lo = 0; hi = 255 }
        val scale = 255f / (hi - lo)
        if (mode == Mode.BLACK_WHITE) {
            // Adaptive-ish threshold halfway between stretched percentiles.
            val th = (lo + hi) / 2
            for (i in px.indices) {
                val p = px[i]
                val l = ((lum(p) - lo) * scale).coerceIn(0f, 255f).toInt()
                val v = if (l > th) 255 else 0
                px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        } else if (mode == Mode.GRAYSCALE) {
            for (i in px.indices) {
                val l = ((lum(px[i]) - lo) * scale).coerceIn(0f, 255f).toInt()
                px[i] = (0xFF shl 24) or (l shl 16) or (l shl 8) or l
            }
        } else {
            for (i in px.indices) {
                val p = px[i]
                val r = (((p shr 16) and 0xFF) - lo) * scale
                val g = (((p shr 8) and 0xFF) - lo) * scale
                val b = ((p and 0xFF) - lo) * scale
                // Mild warm paper / white balance correction + saturation boost.
                val lr = r.coerceIn(0f, 255f).toInt()
                val lg = (g * 1.0f).coerceIn(0f, 255f).toInt()
                val lb = (b * 0.98f).coerceIn(0f, 255f).toInt()
                px[i] = (0xFF shl 24) or (lr shl 16) or (lg shl 8) or lb
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }
}
