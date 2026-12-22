package CHAURE.FreePdfTool

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.googlecode.tesseract.android.TessBaseAPI
import CHAURE.FreePdfTool.engine.Bounds
import CHAURE.FreePdfTool.engine.OcrWordBox
import CHAURE.FreePdfTool.ui.PageTransform
import java.io.File
import kotlin.math.max
import kotlin.math.min

// Offline OCR through Tesseract4Android (Apache-2.0, JitPack) using the
// tessdata_fast English model bundled in assets. Everything runs on the
// device; nothing is uploaded. Only English is bundled.
object OcrEngine {

    private const val TAG = "PdfInspectorOcr"
    private const val LANG = "eng"
    private var api: TessBaseAPI? = null
    private var dataPath: String? = null

    class Word(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val confidence: Int,
        val line: Int,
    )

    // Prepares the traineddata file and Tesseract engine. Safe to call from a
    // background thread; recognize() is synchronized because TessBaseAPI keeps
    // native per-instance state.
    private fun ensureInit(context: Context): TessBaseAPI {
        val dir = File(context.filesDir, "ocr")
        val tessdata = File(dir, "tessdata").apply { mkdirs() }
        val model = File(tessdata, "$LANG.traineddata")
        if (!model.exists() || model.length() < 1024L) {
            context.assets.open("tessdata/$LANG.traineddata").use { input ->
                model.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val existing = api
        if (existing != null && dataPath == dir.absolutePath) return existing
        runCatching { existing?.recycle() }
        val created = TessBaseAPI()
        val ok = created.init(dir.absolutePath, LANG, TessBaseAPI.OEM_DEFAULT)
        if (!ok) {
            created.recycle()
            throw IllegalStateException("Could not initialize Tesseract (${model.absolutePath})")
        }
        runCatching { created.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO) }
        api = created
        dataPath = dir.absolutePath
        return created
    }

    @Synchronized
    fun recognize(context: Context, bitmap: Bitmap): List<Word> {
        val tess = ensureInit(context)
        tess.setImage(bitmap)
        val words = ArrayList<Word>()
        val iterator = tess.resultIterator
        if (iterator == null) {
            tess.clear()
            return words
        }
        try {
            iterator.begin()
            var line = -1
            val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
            val lineLevel = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
            var guard = 0
            do {
                val text = iterator.getUTF8Text(level)?.trim().orEmpty()
                val box = iterator.getBoundingBox(level)
                val confidence = iterator.confidence(level)
                if (iterator.isAtBeginningOf(lineLevel)) line++
                if (text.isNotEmpty() && box != null && box.size >= 4 &&
                    box[2] > box[0] && box[3] > box[1]
                ) {
                    words.add(
                        Word(
                            text = text,
                            left = box[0], top = box[1], right = box[2], bottom = box[3],
                            confidence = confidence.toInt().coerceIn(0, 100),
                            line = max(0, line),
                        ),
                    )
                }
                guard++
            } while (guard < 20000 && iterator.next(level))
        } finally {
            runCatching { iterator.delete() }
            runCatching { tess.clear() }
        }
        return words
    }

    // Converts OCR word boxes from bitmap pixels to PDF user space.
    fun toPdfBounds(words: List<Word>, transform: PageTransform): List<OcrWordBox> {
        val out = ArrayList<OcrWordBox>(words.size)
        for (w in words) {
            val a = transform.fromBitmap(w.left.toFloat(), w.top.toFloat())
            val b = transform.fromBitmap(w.right.toFloat(), w.bottom.toFloat())
            val bounds = Bounds(
                min(a.x, b.x), min(a.y, b.y),
                max(a.x, b.x), max(a.y, b.y),
            )
            if (bounds.width <= 0.1f || bounds.height <= 0.1f) continue
            if (bounds.minX.isNaN() || bounds.minY.isNaN() || bounds.maxX.isNaN() || bounds.maxY.isNaN()) continue
            out.add(OcrWordBox(w.text, bounds, w.confidence, w.line))
        }
        return out
    }

    fun run(context: Context, bitmap: Bitmap, transform: PageTransform): List<OcrWordBox> =
        try {
            toPdfBounds(recognize(context.applicationContext, bitmap), transform)
        } catch (t: Throwable) {
            Log.e(TAG, "OCR failed", t)
            throw t
        }
}
