package CHAURE.FreePdfTool.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Plain-JVM checks for the in-document Tools Studio routing logic: which tools
// automatically consume the currently open PDF, and which ones create a new
// PDF without touching it. Rendering and touch behaviour is verified by the
// Android build (no emulator/adb available in this environment).
class InPdfStudioLogicTest {

    @Test
    fun everyToolDecidesWhetherItUsesTheOpenPdf() {
        val usesOpenPdf = ToolsCatalog.all.filter { toolUsesOpenPdf(it) }.map { it.id }.toSet()
        val expectedUses = setOf(
            // Convert from PDF — consume the open PDF
            "pdf-word", "pdf-excel", "pdf-ppt", "pdf-jpg", "pdf-png", "pdf-txt",
            "pdf-html", "pdf-epub", "pdf-audio",
            // Organize / Optimize / Secure transforms on the open PDF
            "split-pdf", "organize-pdf", "rotate-pdf", "crop-pdf", "page-numbers",
            "watermark", "header-footer", "edit-text",
            "compress-pdf", "flatten-pdf", "repair-pdf", "invert-pdf", "grayscale-pdf", "sepia-pdf",
            "protect-pdf", "unlock-pdf", "clear-metadata", "privacy-scan",
            "fingerprint-add", "fingerprint-detect",
            // AI + tools that take the open PDF as first input
            "summarize", "chat-pdf", "compare-pdf", "merge-pdf", "ocr-pdf", "p2p-share",
        )
        assertEquals(expectedUses, usesOpenPdf)
        assertEquals(ToolsCatalog.count(), usesOpenPdf.size + ToolsCatalog.all.filterNot { toolUsesOpenPdf(it) }.size)
    }

    @Test
    fun newFileToolsDoNotClaimTheOpenPdfAsInput() {
        val standalone = listOf(
            "word-pdf", "excel-pdf", "ppt-pdf", "epub-pdf", "html-pdf", "text-pdf",
            "img-pdf", "scan-pdf", "audio-pdf", "gst-invoice", "pos-billing", "whiteboard",
        )
        for (id in standalone) {
            val spec = ToolsCatalog.find(id) ?: error("missing tool $id")
            assertFalse("$id must not auto-attach the open PDF", toolUsesOpenPdf(spec))
        }
        // Every tool in the catalog is classified as either in-PDF or standalone.
        val classified = ToolsCatalog.all.count { toolUsesOpenPdf(it) } + standalone.size
        assertEquals(ToolsCatalog.count(), classified)
    }

    @Test
    fun unavailableToolNeverPretendsToWorkOnTheOpenPdf() {
        val unavailable = ToolsCatalog.all.filter { it.unavailable }
        assertEquals(listOf("audio-pdf"), unavailable.map { it.id })
        for (spec in unavailable) assertFalse(toolUsesOpenPdf(spec))
    }

    @Test
    fun inPdfToolsCoverAllGroupsExceptBusinessAndStandaloneShare() {
        val groupsWithInPdfTools = ToolsCatalog.all.filter { toolUsesOpenPdf(it) }.map { it.group }.toSet()
        assertTrue(ToolsCatalog.G_FROM_PDF in groupsWithInPdfTools)
        assertTrue(ToolsCatalog.G_ORGANIZE in groupsWithInPdfTools)
        assertTrue(ToolsCatalog.G_OPTIMIZE in groupsWithInPdfTools)
        assertTrue(ToolsCatalog.G_SECURE in groupsWithInPdfTools)
        assertTrue(ToolsCatalog.G_AI in groupsWithInPdfTools)
        assertTrue(ToolsCatalog.G_TO_PDF in groupsWithInPdfTools) // OCR + merge/compare inputs
        assertTrue(ToolsCatalog.G_SHARE in groupsWithInPdfTools) // P2P share auto-attaches
        assertFalse("Business tools generate new PDFs", ToolsCatalog.G_BUSINESS in groupsWithInPdfTools)
    }
}
