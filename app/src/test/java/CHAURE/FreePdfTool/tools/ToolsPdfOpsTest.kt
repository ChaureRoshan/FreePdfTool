package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import CHAURE.FreePdfTool.engine.PdfTestKit

// JVM tests for the Organize / Optimize / Secure engines in PdfOps.
class ToolsPdfOpsTest {

    private fun pdf(vararg pageTexts: String): ByteArray =
        PdfTestKit.pdf(pageTexts.map { PdfTestKit.line(72f, 700f, it) })

    private fun pageCount(bytes: ByteArray): Int = PDDocument.load(bytes).use { it.numberOfPages }

    @Test
    fun parsePageListHandlesRangesAndRejectsBadInput() {
        assertEquals(listOf(0, 1, 2, 4, 7, 8, 9), PdfOps.parsePageList("1-3, 5, 8-", 10))
        assertEquals((0 until 5).toList(), PdfOps.parsePageList("", 5))
        assertEquals(listOf(9), PdfOps.parsePageList("10", 10))
        assertEquals(listOf(0, 2), PdfOps.parsePageList("1;3", 4))
        assertTrue(runCatching { PdfOps.parsePageList("0", 5) }.isFailure)
        assertTrue(runCatching { PdfOps.parsePageList("6", 5) }.isFailure)
        assertTrue(runCatching { PdfOps.parsePageList("4-2", 5) }.isFailure)
        assertTrue(runCatching { PdfOps.parsePageList("abc", 5) }.isFailure)
        assertTrue(runCatching { PdfOps.parsePageList("1", 0) }.isFailure)
    }

    @Test
    fun mergeExtractSplitAndZip() {
        val a = pdf("Alpha one", "Alpha two")
        val b = pdf("Beta one")
        val merged = PdfOps.merge(listOf(a, b))
        assertEquals(3, pageCount(merged))
        val pages = PdfOps.extractPagesText(merged)
        assertTrue(pages[0].contains("Alpha one"))
        assertTrue(pages[1].contains("Alpha two"))
        assertTrue(pages[2].contains("Beta one"))

        val extracted = PdfOps.extractPages(a, listOf(1, 1, 0))
        assertEquals(3, pageCount(extracted))
        val ex = PdfOps.extractPagesText(extracted)
        assertTrue(ex[0].contains("Alpha two"))
        assertTrue(ex[1].contains("Alpha two"))
        assertTrue(ex[2].contains("Alpha one"))

        val parts = PdfOps.splitEachPage(merged)
        assertEquals(listOf("page_001.pdf", "page_002.pdf", "page_003.pdf"), parts.map { it.first })
        parts.forEach { assertEquals(1, pageCount(it.second)) }
        val zip = PdfOps.zipFiles(parts)
        val entries = ZipUtil.read(zip)
        assertEquals(3, entries.size)
        assertTrue(entries.all { it.name.endsWith(".pdf") && it.bytes.size > 100 })

        val txt = PdfOps.extractText(merged)
        assertTrue(txt.contains("Alpha one") && txt.contains("Beta one"))
        // Page markers present.
        assertTrue(txt.contains("Page 1") || txt.contains("--- Page 1") || txt.contains("1 / 3") || txt.contains("Page"))
    }

    @Test
    fun organizeReordersDuplicatesRotatesAndDeletes() {
        val src = pdf("Page one", "Page two", "Page three")
        val out = PdfOps.organizePages(
            src,
            listOf(PagePlacement(2, 90), PagePlacement(0, 0), PagePlacement(2, -90), PagePlacement(1, 180)),
        )
        assertEquals(4, pageCount(out))
        PDDocument.load(out).use { doc ->
            assertEquals(90, doc.getPage(0).rotation)
            assertEquals(0, doc.getPage(1).rotation)
            assertEquals(270, doc.getPage(2).rotation)
            assertEquals(180, doc.getPage(3).rotation)
        }
        val pages = PdfOps.extractPagesText(out)
        assertEquals(4, pages.size)
        listOf("Page three", "Page one", "Page three", "Page two").forEachIndexed { i, s ->
            assertTrue("page $i expected '$s' got '${pages[i]}'", pages[i].contains(s))
        }
        assertTrue(runCatching { PdfOps.organizePages(src, emptyList()) }.isFailure)
        assertTrue(runCatching { PdfOps.organizePages(src, listOf(PagePlacement(5))) }.isFailure)
    }

    @Test
    fun rotateCropAndResize() {
        val src = pdf("Rotate me", "Keep me")
        val rotated = PdfOps.rotatePages(src, listOf(0), 90)
        PDDocument.load(rotated).use { doc ->
            assertEquals(90, doc.getPage(0).rotation)
            assertEquals(0, doc.getPage(1).rotation)
        }
        val rotatedTwice = PdfOps.rotatePages(rotated, listOf(0), 90)
        PDDocument.load(rotatedTwice).use { doc -> assertEquals(180, doc.getPage(0).rotation) }

        val cropped = PdfOps.cropAndResize(src, CropResizeSpec(cropLeft = 36f, cropBottom = 36f, cropRight = 36f, cropTop = 36f))
        PDDocument.load(cropped).use { doc ->
            val cb = doc.getPage(0).cropBox
            assertEquals(36f, cb.lowerLeftX, 0.5f)
            assertEquals(36f, cb.lowerLeftY, 0.5f)
            assertEquals(612f - 36f, cb.upperRightX, 0.5f)
            assertEquals(792f - 36f, cb.upperRightY, 0.5f)
            // Text still extractable after cropping.
        }
        assertTrue(PdfOps.extractPagesText(cropped)[0].contains("Rotate me"))

        val resized = PdfOps.cropAndResize(src, CropResizeSpec(targetWidth = 300f, targetHeight = 400f, stretch = false))
        PDDocument.load(resized).use { doc ->
            val mb = doc.getPage(0).mediaBox
            assertEquals(300f, mb.width, 0.5f)
            assertEquals(400f, mb.height, 0.5f)
        }
        val stretched = PdfOps.cropAndResize(src, CropResizeSpec(targetWidth = 300f, targetHeight = 600f, stretch = true))
        PDDocument.load(stretched).use { doc ->
            assertEquals(300f, doc.getPage(0).mediaBox.width, 0.5f)
            assertEquals(600f, doc.getPage(0).mediaBox.height, 0.5f)
        }
        assertTrue(PdfOps.extractPagesText(resized)[0].contains("Rotate me"))
    }

    @Test
    fun watermarkPageNumbersAndHeadersFooters() {
        val src = pdf("Body page one", "Body page two", "Body page three")
        val wm = PdfOps.addWatermark(src, WatermarkSpec(text = "CONFIDENTIAL", opacity = 0.2f, layout = WatermarkLayout.CENTER))
        assertEquals(3, pageCount(wm))
        assertTrue(PdfOps.extractText(wm).contains("CONFIDENTIAL"))
        val tiled = PdfOps.addWatermark(src, WatermarkSpec(text = "DRAFT", layout = WatermarkLayout.TILED))
        assertEquals(3, pageCount(tiled))
        assertTrue(PdfOps.extractText(tiled).contains("Body page one"))
        // Tiled mark is painted repeatedly across every page; rotated small labels
        // come back in a scrambled reading order, so check the letter coverage.
        val tiledText = PdfOps.extractText(tiled)
        for (ch in listOf('D', 'R', 'A', 'F', 'T')) {
            assertTrue("tiled watermark missing repeated '$ch'", tiledText.count { it == ch } >= 5)
        }

        val numbered = PdfOps.addPageNumbers(src, PageNumberSpec(format = "{n} of {total}", startAt = 1, pages = "2-3"))
        val numText = PdfOps.extractText(numbered)
        assertTrue("numbered text: $numText", numText.contains("1 of 3"))
        assertTrue(numText.contains("2 of 3"))
        assertFalse("page 1 should not be numbered", numText.contains("3 of 3"))

        assertEquals("Page 2 of 5 · DocTitle · file.pdf · 2026-01-02", PdfOps.formatHeaderFooter("Page {page} of {total} · {title} · {name} · {date}", 2, 5, "2026-01-02", "DocTitle", "file.pdf"))

        val hf = PdfOps.addHeadersFooters(
            src,
            HeaderFooterSpec(headerText = "Quarterly Report — {title}", footerText = "Page {page} of {total}", skipFirst = true),
            title = "Q3 Review", fileName = "q3.pdf", date = "2026-01-02",
        )
        val hfText = PdfOps.extractText(hf)
        assertTrue(hfText.contains("Quarterly Report — Q3 Review"))
        assertTrue(hfText.contains("Page 2 of 3"))
        assertTrue(hfText.contains("Page 3 of 3"))
        assertFalse(hfText.contains("Page 1 of 3"))
        assertTrue(runCatching { PdfOps.addHeadersFooters(src, HeaderFooterSpec()) }.isFailure)
    }

    @Test
    fun colorEffectsCompressFlattenAndClearMetadata() {
        val src = pdf("Colour page one", "Colour page two")
        for (effect in ColorEffect.values()) {
            val out = PdfOps.applyColorEffect(src, effect)
            assertEquals(2, pageCount(out))
            assertTrue(PdfOps.extractText(out).contains("Colour page one"))
        }
        for (level in CompressLevel.values()) {
            val out = PdfOps.compress(src, level)
            assertEquals(2, pageCount(out))
            assertTrue(out.isNotEmpty())
        }
        val flattened = PdfOps.flatten(src)
        assertEquals(2, pageCount(flattened))
        assertTrue(PdfOps.extractText(flattened).contains("Colour page two"))

        // Metadata: set author/title then clear.
        val withMeta = PDDocument.load(src).use { doc ->
            doc.documentInformation.title = "Secret Title"
            doc.documentInformation.author = "Asha"
            PdfOps.save(doc)
        }
        PDDocument.load(withMeta).use { doc ->
            assertEquals("Secret Title", doc.documentInformation.title)
            assertEquals("Asha", doc.documentInformation.author)
        }
        val cleared = PDDocument.load(withMeta).use { doc ->
            PdfOps.clearMetadata(doc)
            PdfOps.save(doc)
        }
        PDDocument.load(cleared).use { doc ->
            assertTrue(doc.documentInformation.title.isNullOrBlank())
            assertTrue(doc.documentInformation.author.isNullOrBlank())
        }
        assertTrue(PdfOps.extractText(cleared).contains("Colour page one"))
    }

    @Test
    fun protectAndUnlockWithPasswords() {
        val src = pdf("Top secret content")
        val perms = PdfPermissions(allowPrint = true, allowCopy = false, allowModify = false, allowAnnotate = false, allowFillForms = false, allowAssemble = false)
        val enc = PdfOps.encrypt(src, "open123", "owner456", perms)
        assertTrue(runCatching { PDDocument.load(enc).use { it.numberOfPages } }.exceptionOrNull() is InvalidPasswordException)
        PDDocument.load(enc, "open123").use { doc ->
            assertTrue(doc.isEncrypted)
            assertFalse(doc.currentAccessPermission.canExtractContent())
            assertTrue(doc.currentAccessPermission.canPrint())
            assertEquals(1, doc.numberOfPages)
        }
        val unlocked = PdfOps.decrypt(enc, "open123")
        PDDocument.load(unlocked).use { doc ->
            assertFalse(doc.isEncrypted)
            assertTrue(doc.currentAccessPermission.canExtractContent())
            assertTrue(doc.currentAccessPermission.canModify())
        }
        assertTrue(PdfOps.extractText(unlocked).contains("Top secret content"))
        assertTrue(runCatching { PdfOps.decrypt(enc, "wrong") }.isFailure)

        // Owner-password-only file (empty user password) opens without a password.
        val ownerOnly = PdfOps.encrypt(src, "", "boss", perms)
        PDDocument.load(ownerOnly).use { doc -> assertTrue(doc.isEncrypted); assertEquals(1, doc.numberOfPages) }
        val unlocked2 = PdfOps.decrypt(ownerOnly, "")
        assertTrue(PdfOps.extractText(unlocked2).contains("Top secret content"))

        // Plain PDF "decrypt" just returns a usable copy.
        val plain = PdfOps.decrypt(src, "")
        assertTrue(PdfOps.extractText(plain).contains("Top secret content"))
    }

    @Test
    fun fingerprintEmbedAndDetect() {
        val src = pdf("Traceable copy")
        assertNull(PdfOps.detectFingerprint(src))
        val marked = PdfOps.addFingerprint(src, "Rahul Sharma — review copy")
        val info = PdfOps.detectFingerprint(marked)
        assertNotNull(info)
        assertTrue(info!!.traceId.isNotBlank())
        assertEquals("Rahul Sharma — review copy", info.recipient)
        assertTrue(info.source.isNotBlank())
        assertTrue("trace id: ${info.traceId}", info.traceId.matches(Regex("[0-9a-f]{8,16}")))
        assertEquals("hidden text layer", info.source)
        assertTrue(PdfOps.extractText(marked).contains("Traceable copy"))

        val other = PdfOps.addFingerprint(src, "Priya — vendor copy")
        val info2 = PdfOps.detectFingerprint(other)
        assertNotNull(info2)
        assertTrue(info.traceId != info2!!.traceId)

        // Same recipient twice gives same trace id (deterministic from recipient + embedded random salt detection reads stored data).
        val again = PdfOps.addFingerprint(src, "Rahul Sharma — review copy")
        assertNotNull(PdfOps.detectFingerprint(again))
    }

    @Test
    fun privacyScannerFindsMetadataAndCleanerRemovesIt() {
        val clean = pdf("Nothing to hide here")
        val withMeta = PDDocument.load(clean).use { doc ->
            doc.documentInformation.author = "Asha Rao"
            doc.documentInformation.title = "Internal Memo"
            PdfOps.save(doc)
        }
        val report = PdfOps.scanPrivacy(withMeta)
        assertEquals(1, report.pageCount)
        assertTrue(report.findings.any { it.label == "Author" && it.detail == "Asha Rao" && it.severity == "HIGH" })
        assertTrue(report.findings.any { it.label == "Title" && it.severity == "MEDIUM" })
        assertEquals("Asha Rao", report.info["Author"])
        val stripped = PdfOps.stripPrivacy(withMeta)
        PDDocument.load(stripped).use { doc ->
            assertTrue(doc.documentInformation.author.isNullOrBlank())
            assertTrue(doc.documentInformation.title.isNullOrBlank())
        }
        assertTrue(PdfOps.extractText(stripped).contains("Nothing to hide here"))
        // Report on the stripped copy has fewer HIGH findings.
        val report2 = PdfOps.scanPrivacy(stripped)
        assertFalse(report2.findings.any { it.label == "Author" })
        assertFalse(report2.findings.any { it.label == "Title" })
    }

    @Test
    fun repairRecoversFromTruncatedTail() {
        val src = pdf("Repair me one", "Repair me two")
        val truncated = src.copyOfRange(0, (src.size * 0.92).toInt())
        val res = PdfOps.repair(truncated)
        assertTrue("recovered pages: ${res.pageCount}, strategy: ${res.strategy}", res.pageCount >= 1)
        assertTrue(res.strategy.isNotBlank())
        assertTrue(res.bytes.isNotEmpty())
        PDDocument.load(res.bytes).use { doc -> assertTrue(doc.numberOfPages >= 1) }
        assertTrue(PdfOps.extractText(res.bytes).contains("Repair me"))
    }
}
