package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectEditEngineTest {

    /* ======================= deleting text ======================= */

    @Test
    fun deleteWholeRunKeepsFollowingTjPosition() {
        // Two Tj operators in one BT/ET: the second continues where the first
        // left the text matrix. Removing the first run must leave the cursor at
        // the end of where it would have been.
        val doc = PdfTestKit.load(listOf("BT /F1 12 Tf 1 0 0 1 72 720 Tm (AAA) Tj (BBB) Tj ET\n"))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val runs = PdfTestKit.runs(parsed)
        assertEquals(2, runs.size)
        val runA = runs[0]
        val before = PdfTestKit.firstGlyphOriginOf(parsed, "BBB")!!
        assertTrue(runA.text == "AAA")

        val result = DirectEditEngine.deleteSlices(
            doc, page, parsed, listOf(TextSlice(runA.id, 0, runA.glyphs.size, "AAA")),
        )
        assertTrue("delete should apply: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val reparsed = ContentStreamEngine.parse(page)
        assertTrue(PdfTestKit.runs(reparsed).none { it.text?.contains("AAA") == true })
        val after = PdfTestKit.firstGlyphOriginOf(reparsed, "BBB")!!
        assertEquals("BBB x stays put", before.first, after.first, 0.05f)
        assertEquals("BBB y stays put", before.second, after.second, 0.05f)
        doc.close()
    }

    @Test
    fun deleteMiddleWordOfTjArrayRelayoutsNeighboursExactly() {
        val doc = PdfTestKit.load(
            listOf("BT /F1 12 Tf 1 0 0 1 72 720 Tm [(Hello) -250 (World) -500 (Tail)] TJ ET\n"),
        )
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val world = PdfTestKit.word(semantic, "World")!!
        val hello = PdfTestKit.word(semantic, "Hello")!!
        val tail = PdfTestKit.word(semantic, "Tail")!!

        val result = DirectEditEngine.deleteSlices(doc, page, parsed, world.slices)
        assertTrue(result is DirectResult.Applied)

        val reparsed = ContentStreamEngine.parse(page)
        val semantic2 = TextStructureAnalyzer.analyze(reparsed)
        assertTrue(PdfTestKit.word(semantic2, "World") == null)
        val hello2 = PdfTestKit.word(semantic2, "Hello")!!
        val tail2 = PdfTestKit.word(semantic2, "Tail")!!
        assertTrue("Hello stays", PdfTestKit.boundsNear(hello.bounds, hello2.bounds))
        assertTrue("Tail stays after removed middle word", PdfTestKit.boundsNear(tail.bounds, tail2.bounds))
        doc.close()
    }

    @Test
    fun deleteLastWordOfTjArrayKeepsTrailingCursorForNextRun() {
        // First run is a TJ with a trailing adjustment; second Tj inherits the
        // text matrix. Removing the first word must not drag the second left.
        val doc = PdfTestKit.load(
            listOf("BT /F1 12 Tf 1 0 0 1 72 720 Tm [(Hello) -500] TJ (Tail) Tj ET\n"),
        )
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val hello = PdfTestKit.word(semantic, "Hello")!!
        val tail = PdfTestKit.word(semantic, "Tail")!!
        assertTrue(tail.bounds.minX > hello.bounds.maxX)

        val result = DirectEditEngine.deleteSlices(doc, page, parsed, hello.slices)
        assertTrue(result is DirectResult.Applied)

        val reparsed = ContentStreamEngine.parse(page)
        val semantic2 = TextStructureAnalyzer.analyze(reparsed)
        assertTrue(PdfTestKit.word(semantic2, "Hello") == null)
        val tail2 = PdfTestKit.word(semantic2, "Tail")!!
        assertTrue("Tail must stay at its original x", PdfTestKit.boundsNear(tail.bounds, tail2.bounds))
        doc.close()
    }

    @Test
    fun apostropheAndQuoteDeletionsPreserveLineAdvances() {
        val content = buildString {
            append("BT /F1 12 Tf 14 TL 1 0 0 1 72 720 Tm (AAA) ' (BBB) ' (CCC) ' ET\n")
            append("BT /F1 12 Tf 14 TL 1 0 0 1 72 600 Tm 0.5 0.3 (DDD) \" 0.5 0.3 (EEE) \" 0.5 0.3 (FFF) \" ET\n")
        }
        val doc = PdfTestKit.load(listOf(content))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val bbb = PdfTestKit.word(semantic, "BBB")!!
        val eee = PdfTestKit.word(semantic, "EEE")!!
        val aaa = PdfTestKit.word(semantic, "AAA")!!
        val ccc = PdfTestKit.word(semantic, "CCC")!!
        val ddd = PdfTestKit.word(semantic, "DDD")!!
        val fff = PdfTestKit.word(semantic, "FFF")!!

        val r1 = DirectEditEngine.deleteSlices(doc, page, parsed, bbb.slices)
        assertTrue("apostrophe delete applies", r1 is DirectResult.Applied)
        val mid = ContentStreamEngine.parse(page)
        val sMid = TextStructureAnalyzer.analyze(mid)
        val bbb2 = PdfTestKit.word(semantic, "BBB")!!
        val eee2 = sMid.words.firstOrNull { it.text == "EEE" } ?: error("EEE lost")
        assertTrue("CCC must stay on its original line", PdfTestKit.boundsNear(ccc.bounds, PdfTestKit.word(sMid, "CCC")!!.bounds))
        assertTrue("AAA must stay", PdfTestKit.boundsNear(aaa.bounds, PdfTestKit.word(sMid, "AAA")!!.bounds))
        assertTrue("EEE must stay", PdfTestKit.boundsNear(eee.bounds, eee2.bounds))
        assertTrue("BBB gone after first delete", sMid.words.none { it.text == "BBB" })

        val r2 = DirectEditEngine.deleteSlices(doc, page, mid, eee2.slices)
        assertTrue("quote delete applies", r2 is DirectResult.Applied)
        val after = ContentStreamEngine.parse(page)
        val sAfter = TextStructureAnalyzer.analyze(after)
        assertTrue("FFF must stay on its original line", PdfTestKit.boundsNear(fff.bounds, PdfTestKit.word(sAfter, "FFF")!!.bounds))
        assertTrue("DDD must stay", PdfTestKit.boundsNear(ddd.bounds, PdfTestKit.word(sAfter, "DDD")!!.bounds))
        assertTrue("EEE gone", sAfter.words.none { it.text == "EEE" })
        doc.close()
    }

    /* ======================= moving / rotating / scaling ======================= */

    @Test
    fun movingOneWordLeavesTheRestOfTheLineUntouched() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val hello = PdfTestKit.word(semantic, "Hello")!!
        val world = PdfTestKit.word(semantic, "World")!!

        val result = DirectEditEngine.transformSlices(
            doc, page, parsed, hello.slices, Affine.translate(30f, 40f),
        )
        assertTrue("transform applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val reparsed = ContentStreamEngine.parse(page)
        val semantic2 = TextStructureAnalyzer.analyze(reparsed)
        val world2 = PdfTestKit.word(semantic2, "World")!!
        assertTrue("World stays exactly in place", PdfTestKit.boundsNear(world.bounds, world2.bounds, 0.2f))
        val moved = semantic2.words.filter { it.text == "Hello" }
        assertEquals("moved Hello present once", 1, moved.size)
        val expected = world.bounds.copy()
        expected.minX = hello.bounds.minX + 30f
        expected.maxX = hello.bounds.maxX + 30f
        expected.minY = hello.bounds.minY + 40f
        expected.maxY = hello.bounds.maxY + 40f
        assertTrue("Hello moved by (30, 40)", PdfTestKit.boundsNear(expected, moved[0].bounds, 0.7f))
        doc.close()
    }

    @Test
    fun movingAndRotatingTextSurvivesSaveAndReload() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val world = PdfTestKit.word(semantic, "World")!!
        val cx = world.bounds.centerX
        val cy = world.bounds.centerY
        val t = Affine.translate(15f, -25f).then(Affine.rotateAbout(75f, cx + 15f, cy - 25f))

        val result = DirectEditEngine.transformSlices(doc, page, parsed, world.slices, t)
        assertTrue(result is DirectResult.Applied)

        val reloaded = PdfTestKit.saveReload(doc, incremental = true)
        val reparsed = ContentStreamEngine.parse(reloaded.getPage(0))
        val semantic2 = TextStructureAnalyzer.analyze(reparsed)
        val moved = semantic2.words.firstOrNull { it.text == "World" }
        assertNotNull("rotated world present after reload", moved)
        // The word is now rotated ~75 degrees; its centre must stay at the mapped centre.
        val mx = t.mapX(world.bounds.centerX, world.bounds.centerY)
        val my = t.mapY(world.bounds.centerX, world.bounds.centerY)
        assertEquals(mx, moved!!.bounds.centerX, 1.0f)
        assertEquals(my, moved.bounds.centerY, 1.0f)
        assertTrue("rotated bbox is taller than wide", moved.bounds.height > moved.bounds.width)
        // Remaining Hello is still on the original line.
        assertNotNull(semantic2.words.firstOrNull { it.text == "Hello" })
        reloaded.close()
    }

    @Test
    fun transformPreservesHorizontalScaleAndSpacing() {
        // Tz 150 and Tc 2 change advances; a copied/transformed slice must render
        // with the same glyph spacing, so the moved copy has the same width.
        val doc = PdfTestKit.load(
            listOf("BT /F1 12 Tf 150 Tz 2 Tc 1 0 0 1 72 720 Tm (Hello World) Tj ET\n"),
        )
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val hello = PdfTestKit.word(semantic, "Hello")!!
        val result = DirectEditEngine.transformSlices(
            doc, page, parsed, hello.slices, Affine.translate(0f, 60f),
        )
        assertTrue(result is DirectResult.Applied)
        val semantic2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val moved = semantic2.words.firstOrNull { it.text == "Hello" }!!
        assertEquals("width retained under Tz/Tc", hello.bounds.width, moved.bounds.width, 0.4f)
        assertEquals(hello.bounds.minX, moved.bounds.minX, 0.4f)
        assertEquals(hello.bounds.minY + 60f, moved.bounds.minY, 0.7f)
        doc.close()
    }

    /* ======================= replacing text ======================= */

    @Test
    fun replaceWordTextKeepsPositionAndNeighbours() {
        val doc = PdfTestKit.load(listOf("0 0 1 rg\n" + PdfTestKit.line(72f, 720f, "Hello World Tail")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val world = PdfTestKit.word(semantic, "World")!!
        val tail = PdfTestKit.word(semantic, "Tail")!!
        val worldFirst = PdfTestKit.firstGlyphOriginOf(parsed, "World")!!

        val result = DirectEditEngine.replaceSliceText(doc, page, parsed, world.slices, "There")
        assertTrue("replace applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val reloaded = PdfTestKit.saveReload(doc, incremental = true)
        val reparsed = ContentStreamEngine.parse(reloaded.getPage(0))
        val semantic2 = TextStructureAnalyzer.analyze(reparsed)
        assertTrue("old word gone", semantic2.words.none { it.text == "World" })
        val there = semantic2.words.firstOrNull { it.text == "There" }
        assertNotNull("new word present", there)
        val thereFirst = PdfTestKit.firstGlyphOriginOf(reparsed, "There")!!
        assertEquals("new text starts at the old word origin", worldFirst.first, thereFirst.first, 0.2f)
        assertEquals(worldFirst.second, thereFirst.second, 0.2f)
        assertTrue("Tail untouched", PdfTestKit.boundsNear(tail.bounds, PdfTestKit.word(semantic2, "Tail")!!.bounds, 0.2f))
        assertEquals("blue colour kept", 0xFF0000FF.toInt(), there!!.colorArgb)
        reloaded.close()
    }

    @Test
    fun replaceWithSubstituteFontRegistersResourceAndScale() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val world = PdfTestKit.word(semantic, "World")!!
        val result = DirectEditEngine.replaceSliceText(
            doc, page, parsed, world.slices, "There 123",
            font = PDType1Font.HELVETICA, fontScale = 1.25f,
        )
        assertTrue("substitute replace applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)
        assertTrue("font resources were added", page.resources.fontNames.count() >= 2)
        val semantic2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val there = semantic2.words.firstOrNull { it.text == "There" }
        assertNotNull(there)
        assertEquals("font size scaled", 15f, there!!.style!!.fontSize, 0.05f)
        assertNotNull(semantic2.words.firstOrNull { it.text == "123" })
        doc.close()
    }

    @Test
    fun replaceUnencodableTextIsRejectedWithHelpfulMessage() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val world = PdfTestKit.word(semantic, "World")!!
        // Arrow and CJK are outside WinAnsi for Helvetica.
        val result = DirectEditEngine.replaceSliceText(doc, page, parsed, world.slices, "x→漢")
        assertTrue("must fail with helpful message", result is DirectResult.Failed)
        val msg = (result as DirectResult.Failed).message
        assertTrue("mentions missing chars: $msg", msg.contains("→") || msg.contains("缺") || msg.contains("lacks") || msg.contains("cannot"))
        doc.close()
    }

    @Test
    fun batchReplaceTextsAppliesAllCellsInOneRewrite() {
        val content = buildString {
            append(PdfTestKit.line(72f, 700f, "Name"))
            append(PdfTestKit.line(220f, 700f, "Qty"))
            append(PdfTestKit.line(72f, 684f, "Apple"))
            append(PdfTestKit.line(220f, 684f, "3"))
        }
        val doc = PdfTestKit.load(listOf(content))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val apple = PdfTestKit.word(semantic, "Apple")!!
        val three = PdfTestKit.word(semantic, "3")!!
        val result = DirectEditEngine.replaceTexts(
            doc, page, parsed,
            listOf(
                TextReplacement(apple.slices, "Banana"),
                TextReplacement(three.slices, "12"),
                TextReplacement(PdfTestKit.word(semantic, "Name")!!.slices, null),
            ),
        )
        assertTrue(result is DirectResult.Applied)
        val semantic2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        assertTrue(semantic2.words.any { it.text == "Banana" })
        assertTrue(semantic2.words.any { it.text == "12" })
        assertTrue(semantic2.words.none { it.text == "Apple" || it.text == "Name" })
        doc.close()
    }

    @Test
    fun recolorWordOnlyLeavesOtherTextColourAlone() {
        val doc = PdfTestKit.load(listOf("0 0 0 rg\n" + PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val semantic = TextStructureAnalyzer.analyze(parsed)
        val hello = PdfTestKit.word(semantic, "Hello")!!
        val world = PdfTestKit.word(semantic, "World")!!
        val red = 0xFFFF0000.toInt()

        val result = DirectEditEngine.recolorSlices(doc, page, parsed, world.slices, red)
        assertTrue(result is DirectResult.Applied)
        val semantic2 = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val world2 = PdfTestKit.word(semantic2, "World")!!
        val hello2 = PdfTestKit.word(semantic2, "Hello")!!
        assertEquals(red, world2.colorArgb)
        assertEquals(0xFF000000.toInt(), hello2.colorArgb)
        assertTrue(PdfTestKit.boundsNear(hello.bounds, hello2.bounds, 0.2f))
        assertTrue(PdfTestKit.boundsNear(world.bounds, world2.bounds, 0.2f))
        doc.close()
    }

    /* ======================= clipboard / cross page ======================= */

    @Test
    fun copyTextAndDrawingPastesOnAnotherPageInSameSpotPlusOffset() {
        val p1 = "1 0 0 rg 40 50 80 30 re f\n" + PdfTestKit.line(72f, 720f, "Hello World")
        val p2 = "0 0 1 rg 200 200 40 40 re f\n"
        val doc = PdfTestKit.load(listOf(p1, p2))
        val page1 = doc.getPage(0)
        val page2 = doc.getPage(1)
        val parsed1 = ContentStreamEngine.parse(page1)
        val parsed2 = ContentStreamEngine.parse(page2)
        val sem1 = TextStructureAnalyzer.analyze(parsed1)
        val hello = PdfTestKit.word(sem1, "Hello")!!
        val path = sem1.leaves.first { it.kind == SemanticKind.PATH }

        val clip = DirectEditEngine.copyToClipboard(parsed1, 0, page1, hello.slices, listOf(path))
        assertNotNull(clip)
        assertFalse(clip!!.isEmpty)
        assertEquals("Hello", clip.text)

        val result = DirectEditEngine.pasteClipboard(doc, page2, parsed2, clip, dx = 10f, dy = -20f)
        assertTrue("paste applies: ${(result as? DirectResult.Failed)?.message}", result is DirectResult.Applied)

        val reloaded = PdfTestKit.saveReload(doc)
        val rpage2 = reloaded.getPage(1)
        val rparsed2 = ContentStreamEngine.parse(rpage2)
        val rsem2 = TextStructureAnalyzer.analyze(rparsed2)

        val hello2 = rsem2.words.firstOrNull { it.text == "Hello" }
        assertNotNull("pasted text present on page 2", hello2)
        val ex = Bounds(hello.bounds.minX + 10f, hello.bounds.minY - 20f, hello.bounds.maxX + 10f, hello.bounds.maxY - 20f)
        assertTrue("pasted text offset by (10,-20)", PdfTestKit.boundsNear(ex, hello2!!.bounds, 0.6f))

        val paths = rsem2.leaves.filter { it.kind == SemanticKind.PATH }
        assertEquals("two paths on page 2", 2, paths.size)
        assertTrue("original blue rect intact", paths.any { PdfTestKit.boundsNear(Bounds(200f, 200f, 240f, 240f), it.bounds) })
        assertTrue("pasted red rect shifted", paths.any { PdfTestKit.boundsNear(Bounds(50f, 30f, 130f, 60f), it.bounds) })
        assertTrue("original page still has its text", TextStructureAnalyzer.analyze(ContentStreamEngine.parse(reloaded.getPage(0))).words.any { it.text == "Hello" })
        reloaded.close()
    }

    @Test
    fun pasteTwiceOnSamePageDuplicatesWithoutLosingFirstCopy() {
        val doc = PdfTestKit.load(listOf(PdfTestKit.line(72f, 720f, "Hello World")))
        val page = doc.getPage(0)
        val p1 = ContentStreamEngine.parse(page)
        val hello = PdfTestKit.word(TextStructureAnalyzer.analyze(p1), "Hello")!!
        val clip = DirectEditEngine.copyToClipboard(p1, 0, page, hello.slices, emptyList())!!
        assertTrue(DirectEditEngine.pasteClipboard(doc, page, p1, clip, 0f, -40f) is DirectResult.Applied)
        val p2 = ContentStreamEngine.parse(page)
        assertTrue(DirectEditEngine.pasteClipboard(doc, page, p2, clip, 120f, -80f) is DirectResult.Applied)
        val sem = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(page))
        val hellos = sem.words.filter { it.text == "Hello" }
        assertEquals("three copies: original + two pastes", 3, hellos.size)
        doc.close()
    }

    /* ======================= z-order ======================= */

    @Test
    fun reorderingTextChangesPaintOrderRelativeToPaths() {
        val content = PdfTestKit.line(72f, 720f, "Hello World") + "1 0 0 rg 60 700 100 40 re f\n"
        val doc = PdfTestKit.load(listOf(content))
        val page = doc.getPage(0)
        var parsed = ContentStreamEngine.parse(page)
        var sem = TextStructureAnalyzer.analyze(parsed)
        val hello = PdfTestKit.word(sem, "Hello")!!
        val world = PdfTestKit.word(sem, "World")!!

        var r = DirectEditEngine.reorderSlices(doc, page, parsed, hello.slices, ZOrder.FRONT)
        assertTrue(r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        var leaves = parsed.leaves
        assertEquals("text brought to front is painted last", NodeKind.TEXT, leaves.last().kind)
        assertTrue(leaves.last().children.any { it.text == "Hello" })
        sem = TextStructureAnalyzer.analyze(parsed)
        assertTrue("Hello stays in place", PdfTestKit.boundsNear(hello.bounds, PdfTestKit.word(sem, "Hello")!!.bounds, 0.2f))
        assertTrue("World stays in place", PdfTestKit.boundsNear(world.bounds, PdfTestKit.word(sem, "World")!!.bounds, 0.2f))

        val hello2 = PdfTestKit.word(sem, "Hello")!!
        r = DirectEditEngine.reorderSlices(doc, page, parsed, hello2.slices, ZOrder.BACK)
        assertTrue(r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        leaves = parsed.leaves
        assertEquals("text sent to back is painted first", NodeKind.TEXT, leaves.first().kind)
        assertTrue(leaves.first().children.any { it.text == "Hello" })
    }

    @Test
    fun reorderingLeavesChangesPaintOrder() {
        val content = "1 0 0 rg 50 50 100 50 re f\n0 1 0 rg 200 100 80 40 re f\n"
        val doc = PdfTestKit.load(listOf(content))
        val page = doc.getPage(0)
        var parsed = ContentStreamEngine.parse(page)
        val red = parsed.leaves.first { it.colorArgb == 0xFFFF0000.toInt() }
        var r = DirectEditEngine.reorderLeaves(doc, page, parsed, listOf(red.id), ZOrder.FRONT)
        assertTrue(r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        assertEquals("red is now painted last", 0xFFFF0000.toInt(), parsed.leaves.last().colorArgb)
        assertTrue(PdfTestKit.boundsNear(Bounds(50f, 50f, 150f, 100f), parsed.leaves.last().bounds!!))

        val green = parsed.leaves.first { it.colorArgb == 0xFF00FF00.toInt() }
        r = DirectEditEngine.reorderLeaves(doc, page, parsed, listOf(green.id), ZOrder.BACK)
        assertTrue(r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        assertEquals("green sent to back", 0xFF00FF00.toInt(), parsed.leaves.first().colorArgb)
    }

    /* ======================= drawing leaves ======================= */

    @Test
    fun drawingLeavesTransformRecolorAndDelete() {
        val content = "1 0 0 rg 50 50 100 50 re f\n0 1 0 rg 200 100 80 40 re f\n"
        val doc = PdfTestKit.load(listOf(content))
        val page = doc.getPage(0)
        var parsed = ContentStreamEngine.parse(page)
        val red = parsed.leaves.first { it.colorArgb == 0xFFFF0000.toInt() }

        var r = DirectEditEngine.transformSelection(
            doc, page, parsed, emptyList(), listOf(red), Affine.translate(20f, 10f),
        )
        assertTrue(r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        assertTrue(parsed.leaves.any { PdfTestKit.boundsNear(Bounds(70f, 60f, 170f, 110f), it.bounds!!) })

        val moved = parsed.leaves.first { PdfTestKit.boundsNear(Bounds(70f, 60f, 170f, 110f), it.bounds!!) }
        val blue = 0xFF0000FF.toInt()
        r = DirectEditEngine.recolorLeaves(doc, page, parsed, listOf(moved.id), blue, null)
        assertTrue(r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        val blueLeaf = parsed.leaves.firstOrNull { it.colorArgb == blue }
        assertNotNull("recoloured leaf present", blueLeaf)

        val count = parsed.leaves.size
        r = DirectEditEngine.deleteLeaves(doc, page, parsed, listOf(blueLeaf!!.id))
        assertTrue(r is DirectResult.Applied)
        parsed = ContentStreamEngine.parse(page)
        assertEquals(count - 1, parsed.leaves.size)
        assertTrue(parsed.leaves.none { it.colorArgb == blue })
        assertTrue(parsed.leaves.any { PdfTestKit.boundsNear(Bounds(200f, 100f, 280f, 140f), it.bounds!!) })
    }

    @Test
    fun insertTextCreatesRealTextAtPoint() {
        val doc = PdfTestKit.load(listOf(""))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val r = DirectEditEngine.insertText(
            doc, page, parsed, "Added Note", PDType1Font.HELVETICA, 14f,
            0xFF112233.toInt(), x = 100f, y = 400f, rotationDeg = 0f,
        )
        assertTrue("insert applies: ${(r as? DirectResult.Failed)?.message}", r is DirectResult.Applied)
        val reloaded = PdfTestKit.saveReload(doc)
        val sem = TextStructureAnalyzer.analyze(ContentStreamEngine.parse(reloaded.getPage(0)))
        val added = sem.words.firstOrNull { it.text == "Added" }
        assertNotNull("inserted word present after reload", added)
        assertEquals(0xFF112233.toInt(), added!!.colorArgb)
        assertEquals(14f, added.style!!.fontSize, 0.05f)
        assertEquals(100f, added.bounds.minX, 0.6f)
        assertTrue("baseline near 400", added.bounds.minY < 400f && added.bounds.maxY > 390f)
        reloaded.close()
    }

    @Test
    fun patchOcrWordPaintsBackgroundAndReplacementText() {
        val doc = PdfTestKit.load(listOf("1 0 0 rg 10 10 20 20 re f\n"))
        val page = doc.getPage(0)
        val parsed = ContentStreamEngine.parse(page)
        val b = Bounds(100f, 300f, 190f, 318f)
        val r = DirectEditEngine.patchOcrWord(
            doc, page, parsed, b, 0xFFFFFFFF.toInt(), "Scanned", PDType1Font.HELVETICA,
            0xFF000000.toInt(),
        )
        assertTrue("patch applies: ${(r as? DirectResult.Failed)?.message}", r is DirectResult.Applied)
        val reparsed = ContentStreamEngine.parse(page)
        val patch = reparsed.leaves.firstOrNull { it.kind == NodeKind.PATH && PdfTestKit.boundsNear(b, it.bounds!!) }
        assertNotNull("white patch rectangle drawn at the word bounds", patch)
        assertEquals(0xFFFFFFFF.toInt(), patch!!.colorArgb)
        val text = reparsed.leaves.firstOrNull { it.kind == NodeKind.TEXT }
        assertNotNull(text)
        assertTrue(text!!.text!!.contains("Scanned"))
        doc.close()
    }
}
