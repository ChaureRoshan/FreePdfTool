package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class ImageInsertTest {

    private fun rgbImage(doc: PDDocument, w: Int = 4, h: Int = 3): PDImageXObject {
        val raw = ByteArray(w * h * 3) { i -> ((i * 37) and 0xFF).toByte() }
        val def = Deflater()
        def.setInput(raw)
        def.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!def.finished()) {
            val n = def.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        def.end()
        return PDImageXObject(
            doc, ByteArrayInputStream(out.toByteArray()), COSName.FLATE_DECODE,
            w, h, 8, PDDeviceRGB.INSTANCE,
        )
    }

    @Test
    fun insertImageAddsXObjectAndVisibleLeafThatSurvivesIncrementalSave() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val image = rgbImage(doc, 6, 4)
        val result = DirectEditEngine.insertImage(doc, page, parsed, image, 100f, 200f, 120f, 80f)
        assertTrue("insert applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val reloaded = PdfTestKit.saveReload(doc, incremental = true)
        val page2 = reloaded.getPage(0)
        val parsed2 = ContentStreamEngine.parse(page2)
        val imgLeaf = parsed2.leaves.firstOrNull { it.kind == NodeKind.IMAGE }
        assertNotNull("image leaf survives incremental save", imgLeaf)
        assertTrue("image at expected bounds: ${imgLeaf?.bounds?.minX},${imgLeaf?.bounds?.minY}", imgLeaf!!.bounds!!.let {
            kotlin.math.abs(it.minX - 100f) < 0.5f && kotlin.math.abs(it.minY - 200f) < 0.5f &&
                kotlin.math.abs(it.maxX - 220f) < 0.5f && kotlin.math.abs(it.maxY - 280f) < 0.5f
        })
        val xobjs = page2.resources.xObjectNames.mapNotNull { n ->
            runCatching { page2.resources.getXObject(n) }.getOrNull()
        }.filterIsInstance<PDImageXObject>()
        assertTrue("embedded image XObject reachable", xobjs.any { it.width == 6 && it.height == 4 })
        val text = PdfTestKit.word(TextStructureAnalyzer.analyze(parsed2), "Hello")
        assertNotNull("original text kept", text)
        reloaded.close()
    }

    @Test
    fun insertImageValidatesSize() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val image = rgbImage(doc)
        assertTrue(DirectEditEngine.insertImage(doc, page, parsed, image, 10f, 10f, 0f, 50f) is DirectResult.Failed)
        assertTrue(DirectEditEngine.insertImage(doc, page, parsed, image, 10f, 10f, 50f, -1f) is DirectResult.Failed)
        doc.close()
    }

    @Test
    fun insertImageCanBeUndoneAndRedoneByRestoringPageSnapshot() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello")))
        val page = doc.getPage(0)
        val before = ElementEditor.snapshot(page)!!
        val parsed = ContentStreamEngine.parse(page)
        val image = rgbImage(doc, 5, 5)
        val result = DirectEditEngine.insertImage(doc, page, parsed, image, 90f, 150f, 60f, 40f)
        assertTrue(result is DirectResult.Applied)
        val after = ElementEditor.snapshot(page)!!
        assertNotNull(ContentStreamEngine.parse(page).leaves.firstOrNull { it.kind == NodeKind.IMAGE })
        // Undo restores the original page stream; the unused XObject may stay
        // in resources, which is harmless.
        ElementEditor.restore(doc, page, before)
        val undone = ContentStreamEngine.parse(page)
        assertNull(undone.leaves.firstOrNull { it.kind == NodeKind.IMAGE })
        assertNotNull(PdfTestKit.word(TextStructureAnalyzer.analyze(undone), "Hello"))
        // Redo restores the post-insert stream, referencing the retained XObject.
        ElementEditor.restore(doc, page, after)
        assertNotNull(ContentStreamEngine.parse(page).leaves.firstOrNull { it.kind == NodeKind.IMAGE })
        val reloaded = PdfTestKit.saveReload(doc, incremental = true)
        assertNotNull(ContentStreamEngine.parse(reloaded.getPage(0)).leaves.firstOrNull { it.kind == NodeKind.IMAGE })
        reloaded.close()
        doc.close()
    }
}

class CirclePathTest {
    private fun circle(cx: Float, cy: Float, rx: Float, ry: Float = rx, op: String = "S"): String {
        val k = 0.5522847f
        val kx = rx * k
        val ky = ry * k
        fun n(v: Float) = String.format(java.util.Locale.US, "%.3f", v)
        return buildString {
            append("q 0 0 0 RG 1 w ")
            append("${n(cx + rx)} ${n(cy)} m ")
            append("${n(cx + rx)} ${n(cy + ky)} ${n(cx + kx)} ${n(cy + ry)} ${n(cx)} ${n(cy + ry)} c ")
            append("${n(cx - kx)} ${n(cy + ry)} ${n(cx - rx)} ${n(cy + ky)} ${n(cx - rx)} ${n(cy)} c ")
            append("${n(cx - rx)} ${n(cy - ky)} ${n(cx - kx)} ${n(cy - ry)} ${n(cx)} ${n(cy - ry)} c ")
            append("${n(cx + kx)} ${n(cy - ry)} ${n(cx + rx)} ${n(cy - ky)} ${n(cx + rx)} ${n(cy)} c h $op Q\n")
        }
    }

    @Test
    fun detectsCircleAndEllipseFromFourCubicCurves() {
        val doc = PdfTestKit.load(listOf(circle(100f, 100f, 20f) + circle(200f, 100f, 30f, 12f)))
        val leaves = ContentStreamEngine.parse(doc.getPage(0)).leaves.filter { it.kind == NodeKind.PATH }
        assertEquals(2, leaves.size)
        assertEquals(PathShape.CIRCLE, leaves[0].pathShape)
        assertEquals(PathShape.ELLIPSE, leaves[1].pathShape)
        assertTrue(kotlin.math.abs(leaves[0].bounds!!.width - 40f) < 0.5f)
        doc.close()
    }

    @Test
    fun ignoresRectsOpenLoopsAndNonEllipticCurves() {
        val rect = "50 50 80 40 re S\n"
        val open = "q 0 0 0 RG 1 w 120 100 m " +
            "120 111.0457 111.0457 120 100 120 c " +
            "88.9543 120 80 111.0457 80 100 c " +
            "80 88.9543 88.9543 80 100 80 c S Q\n"
        // A rounded square ("squircle") built from four cubic curves with
        // handles 0.75 of the radius instead of ~0.5523: closed, smooth,
        // 4-curve, but clearly not an ellipse.
        fun n(v: Float) = String.format(java.util.Locale.US, "%.3f", v)
        val squircle = buildString {
            val cx = 300f; val cy = 300f; val r = 40f; val h = 0.75f * r
            append("q 0 0 0 RG 1 w ")
            append("${n(cx + r)} ${n(cy)} m ")
            append("${n(cx + r)} ${n(cy + h)} ${n(cx + h)} ${n(cy + r)} ${n(cx)} ${n(cy + r)} c ")
            append("${n(cx - h)} ${n(cy + r)} ${n(cx - r)} ${n(cy + h)} ${n(cx - r)} ${n(cy)} c ")
            append("${n(cx - r)} ${n(cy - h)} ${n(cx - h)} ${n(cy - r)} ${n(cx)} ${n(cy - r)} c ")
            append("${n(cx + h)} ${n(cy - r)} ${n(cx + r)} ${n(cy - h)} ${n(cx + r)} ${n(cy)} c h S Q\n")
        }
        // Half-ellipse "D" shape: closed smooth loop, but flat on one side.
        val dShape = buildString {
            append("q 0 0 0 RG 1 w 400 100 m 400 180 480 220 520 220 c ")
            append("480 220 400 260 400 340 c 400 220 400 100 400 100 c h S Q\n")
        }
        val doc = PdfTestKit.load(listOf(rect + open + squircle + dShape))
        val leaves = ContentStreamEngine.parse(doc.getPage(0)).leaves.filter { it.kind == NodeKind.PATH }
        assertEquals(4, leaves.size)
        assertTrue("rectangle is not a circle", leaves[0].pathShape == null)
        assertTrue("open 4-curve path is not closed: ${leaves[1].pathShape}", leaves[1].pathShape == null)
        assertTrue("squircle is not an ellipse: ${leaves[2].pathShape}", leaves[2].pathShape == null)
        assertTrue("D shape is not an ellipse: ${leaves[3].pathShape}", leaves[3].pathShape == null)
        doc.close()
    }

    @Test
    fun detectsTwoCubicEllipseAndTiltedQuarterArcs() {
        // Full ellipse drawn with two cubic half-arcs (handle = 4/3 radius).
        fun n(v: Float) = String.format(java.util.Locale.US, "%.3f", v)
        val cx = 150f; val cy = 200f; val rx = 50f; val ry = 30f
        val a = 4f / 3f * ry
        val two = buildString {
            append("q 0 0 0 RG 1 w ")
            append("${n(cx + rx)} ${n(cy)} m ")
            append("${n(cx + rx)} ${n(cy + a)} ${n(cx - rx)} ${n(cy + a)} ${n(cx - rx)} ${n(cy)} c ")
            append("${n(cx - rx)} ${n(cy - a)} ${n(cx + rx)} ${n(cy - a)} ${n(cx + rx)} ${n(cy)} c h S Q\n")
        }
        // Standard circle whose four arcs start at the top/bottom/left/right
        // extremes instead of the right extreme.
        val k = 0.5522847f
        val r = 25f
        val kk = k * r
        val top = buildString {
            val c0 = 300f
            append("q 0 0 0 RG 1 w ")
            append("${n(c0)} ${n(c0 + r)} m ")
            append("${n(c0 - kk)} ${n(c0 + r)} ${n(c0 - r)} ${n(c0 + kk)} ${n(c0 - r)} ${n(c0)} c ")
            append("${n(c0 - r)} ${n(c0 - kk)} ${n(c0 - kk)} ${n(c0 - r)} ${n(c0)} ${n(c0 - r)} c ")
            append("${n(c0 + kk)} ${n(c0 - r)} ${n(c0 + r)} ${n(c0 - kk)} ${n(c0 + r)} ${n(c0)} c ")
            append("${n(c0 + r)} ${n(c0 + kk)} ${n(c0 + kk)} ${n(c0 + r)} ${n(c0)} ${n(c0 + r)} c h S Q\n")
        }
        val doc = PdfTestKit.load(listOf(two + top))
        val leaves = ContentStreamEngine.parse(doc.getPage(0)).leaves.filter { it.kind == NodeKind.PATH }
        assertEquals(2, leaves.size)
        assertEquals(PathShape.ELLIPSE, leaves[0].pathShape)
        assertEquals(PathShape.CIRCLE, leaves[1].pathShape)
        doc.close()
    }

    @Test
    fun circleUnderCtmIsClassifiedInPathSpace() {
        // Unit circle shifted/scaled by cm.
        val content = buildString {
            append("q 2 0 0 2 300 400 cm 0 0 0 RG 1 w ")
            append("20 0 m 20 11.0457 11.0457 20 0 20 c ")
            append("-11.0457 20 -20 11.0457 -20 0 c ")
            append("-20 -11.0457 -11.0457 -20 0 -20 c ")
            append("11.0457 -20 20 -11.0457 20 0 c h S Q\n")
        }
        val doc = PdfTestKit.load(listOf(content))
        val leaf = ContentStreamEngine.parse(doc.getPage(0)).leaves.single { it.kind == NodeKind.PATH }
        assertEquals(PathShape.CIRCLE, leaf.pathShape)
        assertTrue("page bounds scaled by CTM", kotlin.math.abs(leaf.bounds!!.centerX - 300f) < 1f)
        val sem = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(doc.getPage(0)))
        val obj = sem.leaves.single { it.kind == SemanticKind.PATH }
        assertEquals(PathShape.CIRCLE, obj.shape)
        doc.close()
    }

    companion object {
        fun circlePath(cx: Float, cy: Float, r: Float): String {
            val k = 0.5522847f * r
            fun n(v: Float) = String.format(java.util.Locale.US, "%.3f", v)
            return buildString {
                append("q 0 0 0 RG 1 w ")
                append("${n(cx + r)} ${n(cy)} m ")
                append("${n(cx + r)} ${n(cy + k)} ${n(cx + k)} ${n(cy + r)} ${n(cx)} ${n(cy + r)} c ")
                append("${n(cx - k)} ${n(cy + r)} ${n(cx - r)} ${n(cy + k)} ${n(cx - r)} ${n(cy)} c ")
                append("${n(cx - r)} ${n(cy - k)} ${n(cx - k)} ${n(cy - r)} ${n(cx)} ${n(cy - r)} c ")
                append("${n(cx + k)} ${n(cy - r)} ${n(cx + r)} ${n(cy - k)} ${n(cx + r)} ${n(cy)} c h S Q\n")
            }
        }
    }
}

class ShapeRowEditorTest {

    private fun twoPerRow(ys: List<Float>, xs: List<Float> = listOf(100f, 160f)): String =
        ys.joinToString("") { y ->
            xs.joinToString("") { x -> CirclePathTest.circlePath(x, y, 10f) }
        }

    @Test
    fun detectsRowsAndGapsTopDown() {
        val doc = PdfTestKit.load(listOf(twoPerRow(listOf(600f, 560f, 520f))))
        val parsed = ContentStreamEngine.parse(doc.getPage(0))
        val rows = ShapeRowEditor.detectRows(parsed)
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.leaves.size == 2 })
        assertEquals(600f, rows[0].centerY, 0.6f)
        assertEquals(560f, rows[1].centerY, 0.6f)
        assertEquals(520f, rows[2].centerY, 0.6f)
        val midLeaf = rows[1].leaves.first()
        val lay = ShapeRowEditor.layout(parsed, midLeaf.id)!!
        assertEquals(1, lay.rowIndex)
        assertEquals(40f, lay.gapAbove, 0.6f)
        assertEquals(40f, lay.gapBelow, 0.6f)
        assertTrue(lay.hasAbove && lay.hasBelow)
        doc.close()
    }

    @Test
    fun duplicateBelowAddsRowAndPushesLowerRowsDown() {
        val doc = PdfTestKit.load(listOf(twoPerRow(listOf(600f, 560f, 520f))))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val rows = ShapeRowEditor.detectRows(parsed)
        val midLeaf = rows[1].leaves.first()
        val result = ShapeRowEditor.duplicateRow(doc, page, 0, parsed, sem, midLeaf.id, above = false)
        assertTrue("duplicate applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val reloaded = PdfTestKit.saveReload(doc, incremental = true)
        val rows2 = ShapeRowEditor.detectRows(ContentStreamEngine.parse(reloaded.getPage(0)))
        assertEquals(4, rows2.size)
        assertTrue(rows2.all { it.leaves.size == 2 })
        val ys = rows2.map { Math.round(it.centerY).toInt() }
        assertEquals(listOf(600, 560, 520, 480), ys)
        val xRows = rows2.map { r -> r.leaves.map { Math.round(it.bounds!!.centerX).toInt() } }
        assertTrue(xRows.all { it == listOf(100, 160) })
        reloaded.close()
    }

    @Test
    fun duplicateAboveInsertsCopyAboveSelectedRow() {
        val doc = PdfTestKit.load(listOf(twoPerRow(listOf(600f, 560f, 520f))))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val rows = ShapeRowEditor.detectRows(parsed)
        val midLeaf = rows[1].leaves.first()
        val result = ShapeRowEditor.duplicateRow(doc, page, 0, parsed, sem, midLeaf.id, above = true)
        assertTrue("duplicate above applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val rows2 = ShapeRowEditor.detectRows(ContentStreamEngine.parse(page))
        assertEquals(4, rows2.size)
        val ys = rows2.map { Math.round(it.centerY).toInt() }
        assertEquals(listOf(600, 560, 520, 480), ys)
        assertTrue(rows2.all { it.leaves.size == 2 })
        doc.close()
    }

    @Test
    fun deleteRowRemovesItsCirclesAndPullsLowerRowsUp() {
        val doc = PdfTestKit.load(listOf(twoPerRow(listOf(600f, 560f, 520f))))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val rows = ShapeRowEditor.detectRows(parsed)
        val midLeaf = rows[1].leaves.first()
        val result = ShapeRowEditor.deleteRow(doc, page, parsed, midLeaf.id)
        assertTrue("delete applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)
        val parsed2 = ContentStreamEngine.parse(page)
        val rows2 = ShapeRowEditor.detectRows(parsed2)
        assertEquals(2, rows2.size)
        assertTrue(rows2.all { it.leaves.size == 2 })
        val ys = rows2.map { Math.round(it.centerY).toInt() }
        assertEquals(listOf(600, 560), ys)
        assertEquals(4, parsed2.leaves.count { it.kind == NodeKind.PATH })
        doc.close()
    }

    @Test
    fun duplicateAndDeleteDoNotShiftTextLabels() {
        val content = PdfTestKit.line(80f, 520f, "Label") + twoPerRow(listOf(600f, 560f, 520f))
        val doc = PdfTestKit.load(listOf(content))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val sem = TextStructureAnalyzer.analyze(parsed)
        val labelBefore = PdfTestKit.word(sem, "Label")!!.bounds.copy()
        val rows = ShapeRowEditor.detectRows(parsed)
        val midLeaf = rows[1].leaves.first()

        val dup = ShapeRowEditor.duplicateRow(doc, page, 0, parsed, sem, midLeaf.id, above = false)
        assertTrue("duplicate: ${(dup as? DirectResult.Failed)?.message}", dup is DirectResult.Applied)
        val sem2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val label2 = PdfTestKit.word(sem2, "Label")!!.bounds
        assertEquals(labelBefore.minX, label2.minX, 0.5f)
        assertEquals(labelBefore.minY, label2.minY, 0.5f)
        val rows2 = ShapeRowEditor.detectRows(ContentStreamEngine.parse(page))
        assertEquals(4, rows2.size)
        assertEquals(listOf(600, 560, 520, 480), rows2.map { Math.round(it.centerY).toInt() })

        val del = ShapeRowEditor.deleteRow(doc, page, ContentStreamEngine.parse(page), rows2[2].leaves.first().id)
        assertTrue("delete: ${(del as? DirectResult.Failed)?.message}", del is DirectResult.Applied)
        val parsed3 = ContentStreamEngine.parse(page)
        val rows3 = ShapeRowEditor.detectRows(parsed3)
        assertEquals(3, rows3.size)
        assertEquals(listOf(600, 560, 520), rows3.map { Math.round(it.centerY).toInt() })
        val label3 = PdfTestKit.word(TextStructureAnalyzer.analyze(parsed3), "Label")!!.bounds
        assertEquals(labelBefore.minX, label3.minX, 0.5f)
        assertEquals(labelBefore.minY, label3.minY, 0.5f)
        doc.close()
    }

    @Test
    fun singleRowDeleteLeavesNothingAndLayoutStillWorks() {
        val doc = PdfTestKit.load(listOf(twoPerRow(listOf(500f))))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val lay = ShapeRowEditor.layout(parsed, ShapeRowEditor.detectRows(parsed).single().leaves.first().id)!!
        assertEquals(1, lay.rows.size)
        assertEquals(2, lay.row.leaves.size)
        assertTrue(!lay.hasAbove && !lay.hasBelow)
        val result = ShapeRowEditor.deleteRow(doc, page, parsed, lay.row.leaves.first().id)
        assertTrue(result is DirectResult.Applied)
        assertTrue(ShapeRowEditor.detectRows(ContentStreamEngine.parse(page)).isEmpty())
        doc.close()
    }
}

class ImagePlacementTest {
    @Test
    fun defaultBoundsPreserveAspectAndClampInsidePage() {
        val page = Bounds(0f, 0f, 612f, 792f)
        val b = ImagePlacement.defaultBounds(5f, 790f, page, 1600, 800)
        assertEquals(2f, b.width / b.height, 0.01f)
        assertTrue(b.minX >= 8f - 0.01f && b.minY >= 8f - 0.01f)
        assertTrue(b.maxX <= 604f + 0.01f && b.maxY <= 784f + 0.01f)
        assertTrue(b.width <= 240.01f)
    }

    @Test
    fun portraitAndSmallPagesStayInside() {
        val page = Bounds(0f, 0f, 100f, 100f)
        val b = ImagePlacement.defaultBounds(50f, 50f, page, 100, 500)
        assertEquals(0.2f, b.width / b.height, 0.01f)
        assertTrue(b.minX >= 0f && b.maxX <= 100f && b.minY >= 0f && b.maxY <= 100f)
        assertEquals(b.centerX, 50f, 0.01f)
        assertEquals(b.centerY, 50f, 0.01f)
    }

    @Test
    fun aspectLockAndValidation() {
        val aspect = 1600f / 800f
        assertEquals(50f, ImagePlacement.lockedHeight(100f, aspect), 0.001f)
        assertEquals(200f, ImagePlacement.lockedWidth(100f, aspect), 0.001f)
        assertTrue(ImagePlacement.validBounds(0f, 0f, 1f, 1f))
        assertTrue(!ImagePlacement.validBounds(0f, 0f, 0.5f, 10f))
        assertTrue(!ImagePlacement.validBounds(Float.NaN, 0f, 10f, 10f))
    }
}
