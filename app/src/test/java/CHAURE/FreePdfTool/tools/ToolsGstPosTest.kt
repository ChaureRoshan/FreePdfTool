package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

// JVM tests for the Indian GST invoice calculator/renderer, POS billing receipt
// generator and the WAV concatenation used by PDF-to-Audio.
class ToolsGstPosTest {

    private fun spec(
        sellerState: String = "24-Gujarat",
        placeOfSupply: String = "24-Gujarat",
        lines: List<InvoiceLine> = listOf(InvoiceLine("Consulting services", "998313", 2.0, 1000.0, 18.0, 10.0)),
        roundOff: Boolean = true,
        amountPaid: Double = 0.0,
    ) = InvoiceSpec(
        seller = InvoiceParty("Patel & Sons", "Ahmedabad", "24ABCDE1234F1Z5", sellerState),
        buyer = InvoiceParty("Mehta Traders", "Mumbai", "27ABCDE5678G1Z9", "27-Maharashtra"),
        lines = lines,
        invoiceNumber = "INV-77",
        placeOfSupply = placeOfSupply,
        roundOff = roundOff,
        amountPaid = amountPaid,
    )

    @Test
    fun gstStateCodesDecideInterStateVsIntraState() {
        assertEquals("24", GstCalc.normalizeState("24-Gujarat"))
        assertEquals("07", GstCalc.normalizeState("7-Delhi"))
        assertEquals("gujarat", GstCalc.normalizeState("Gujarat"))
        assertEquals("", GstCalc.normalizeState("  "))
        assertTrue(GstCalc.isInterState("24-Gujarat", "27-Maharashtra"))
        assertFalse(GstCalc.isInterState("24-Gujarat", "24-Gujarat"))
        // Names can be compared with names; a name cannot equal a numeric code.
        assertFalse(GstCalc.isInterState("Gujarat", "Gujarat"))
        assertTrue(GstCalc.isInterState("Gujarat", "24-Gujarat"))
        assertFalse(GstCalc.isInterState("", "27-Maharashtra"))

        // Place of supply chooses inter-state even when the buyer's state matches the seller.
        val inter = GstCalc.compute(spec(sellerState = "24-Gujarat", placeOfSupply = "27-Maharashtra"))
        assertTrue(inter.interState)
        // Blank place of supply falls back to buyer state (27-Maharashtra) -> inter-state.
        val fallback = GstCalc.compute(spec(sellerState = "24-Gujarat", placeOfSupply = ""))
        assertTrue(fallback.interState)
    }

    @Test
    fun intraStateInvoiceSplitsCgstAndSgst() {
        val t = GstCalc.compute(spec())
        assertFalse(t.interState)
        assertEquals(2000.0, t.grossTotal, 0.001)
        assertEquals(200.0, t.discountTotal, 0.001)
        assertEquals(1800.0, t.taxableTotal, 0.001)
        assertEquals(324.0, t.taxTotal, 0.001)
        assertEquals(162.0, t.cgstTotal, 0.001)
        assertEquals(162.0, t.sgstTotal, 0.001)
        assertEquals(0.0, t.igstTotal, 0.001)
        assertEquals(0.0, t.roundOff, 0.001)
        assertEquals(2124.0, t.grandTotal, 0.001)
        assertEquals(1, t.computed.size)
        assertEquals(2124.0, t.computed[0].total, 0.001)
        assertEquals("Rupees Two Thousand One Hundred Twenty Four Only", t.amountInWords)
    }

    @Test
    fun interStateInvoiceUsesIgstAndRoundsToNearestRupee() {
        val lines = listOf(
            InvoiceLine("Widget A", "8481", 1.0, 99.50, 18.0),
            InvoiceLine("Widget B", "8481", 2.0, 100.0, 18.0),
        )
        val t = GstCalc.compute(spec(sellerState = "24-Gujarat", placeOfSupply = "27-Maharashtra", lines = lines))
        assertTrue(t.interState)
        assertEquals(0.0, t.cgstTotal, 0.001)
        assertEquals(0.0, t.sgstTotal, 0.001)
        // 99.50 * 18% = 17.91 ; 200 * 18% = 36.00
        assertEquals(53.91, t.igstTotal, 0.001)
        assertEquals(299.50, t.taxableTotal, 0.001)
        // 299.50 + 53.91 = 353.41 -> rounds to 353
        assertEquals(353.41, t.taxableTotal + t.igstTotal, 0.001)
        assertEquals(353.0, t.grandTotal, 0.001)
        assertEquals(-0.41, t.roundOff, 0.001)

        // Without rounding the total stays at paise precision.
        val exact = GstCalc.compute(spec(sellerState = "24-Gujarat", placeOfSupply = "27-Maharashtra", lines = lines, roundOff = false))
        assertEquals(353.41, exact.grandTotal, 0.001)
        assertEquals(0.0, exact.roundOff, 0.001)

        // HSN summary groups by HSN + rate, with both lines at 18% combined.
        assertEquals(1, t.hsnSummary.size)
        val h = t.hsnSummary[0]
        assertEquals("8481", h.hsn)
        assertEquals(299.50, h.taxable, 0.001)
        assertEquals(53.91, h.igst, 0.001)
    }

    @Test
    fun amountPaidBalanceAndHsnGrouping() {
        val lines = listOf(
            InvoiceLine("Pen", "9608", 10.0, 10.0, 18.0),
            InvoiceLine("Pencil", "9609", 5.0, 4.0, 18.0),
            InvoiceLine("Book", "4820", 2.0, 100.0, 12.0),
            InvoiceLine("Loose item", "", 1.0, 100.0, 0.0),
        )
        val t = GstCalc.compute(spec(lines = lines, roundOff = false, amountPaid = 250.0))
        // Taxable: 100 + 20 + 200 + 100 = 420. Tax: 18 + 3.6 + 24 + 0 = 45.6 -> total 465.60
        assertEquals(420.0, t.taxableTotal, 0.001)
        assertEquals(45.60, t.taxTotal, 0.001)
        assertEquals(465.60, t.grandTotal, 0.001)
        assertEquals(465.60 - 250.0, t.balanceDue, 0.001)
        assertEquals(4, t.hsnSummary.size)
        val pen = t.hsnSummary.first { it.hsn == "9608" }
        assertEquals(9.0, pen.cgst, 0.001)
        assertEquals(9.0, pen.sgst, 0.001)
        val emptyHsn = t.hsnSummary.first { it.hsn == "—" }
        assertEquals(0.0, emptyHsn.gstPercent, 0.001)
    }

    @Test
    fun indianGroupingAndNumberWords() {
        assertEquals("1,00,000.00", GstCalc.groupIndian(100000.0))
        assertEquals("12,34,567.89", GstCalc.groupIndian(1234567.89))
        assertEquals("999.05", GstCalc.groupIndian(999.045))
        assertEquals("-1,234.50", GstCalc.groupIndian(-1234.5))
        assertEquals("₹12,34,567.89", GstCalc.money(1234567.89))
        assertEquals("₹0.00", GstCalc.money(0.0))

        assertEquals("Zero", GstCalc.integerToIndianWords(0))
        assertEquals("Twenty One", GstCalc.integerToIndianWords(21))
        assertEquals("One Hundred Five", GstCalc.integerToIndianWords(105))
        assertEquals("One Lakh", GstCalc.integerToIndianWords(100000))
        assertEquals("One Crore Twenty Three Lakh Forty Five Thousand Six Hundred Seventy Eight", GstCalc.integerToIndianWords(12345678))
        assertEquals("Rupees One Thousand Two Hundred Thirty Four and Paise Fifty Six Only", GstCalc.amountInWords(1234.56))
        assertEquals("Rupees Ten Only", GstCalc.amountInWords(10.0))
        assertEquals("Rupees Two and Paise Five Only", GstCalc.amountInWords(2.05))
        assertEquals("Minus Rupees Five Only", GstCalc.amountInWords(-5.0))
    }

    @Test
    fun sampleInvoiceRendersCompleteGstInvoicePdf() {
        val s = InvoiceRenderer.sampleSpec()
        val t = GstCalc.compute(s)
        // Sample: Karnataka seller, Gujarat place of supply -> inter-state IGST.
        assertTrue(t.interState)
        val pdf = InvoiceRenderer.render(s)
        PDDocument.load(pdf).use { doc ->
            assertTrue(doc.numberOfPages >= 1)
            assertEquals(595.28f, doc.getPage(0).mediaBox.width, 1f)
            assertEquals(841.89f, doc.getPage(0).mediaBox.height, 1f)
            assertEquals("TAX INVOICE INV-2026-0142", doc.documentInformation.title)
        }
        val text = PdfOps.extractText(pdf)
        listOf(
            "Shree Traders", "ABC Enterprises", "INV-2026-0142", "TAX INVOICE",
            "29ABCDE1234F1Z5", "24ABCDE5678G1Z9", "Inter-State (IGST)",
            "Stainless Steel Water Bottle 1L", "Cotton Carry Bag", "IGST", "GRAND TOTAL",
            "Amount in words", "Nine Thousand Two Hundred Eighty", "Authorised Signatory", "FreePdfTool",
        ).forEach { assertTrue("invoice PDF text missing '$it'", text.contains(it)) }
        assertFalse("intra-state CGST label must not appear for inter-state", text.contains("SGST / UTGST"))
    }

    @Test
    fun intraStateInvoiceRendersCgstAndSgstColumns() {
        val s = spec(sellerState = "27-Maharashtra", placeOfSupply = "27-Maharashtra", lines = listOf(InvoiceLine("Repair service", "998714", 1.0, 1000.0, 18.0)))
        s.copy(placeOfSupply = "")
        val fixed = s.copy(placeOfSupply = "27-Maharashtra", buyer = s.buyer.copy(state = "27-Maharashtra"))
        val pdf = InvoiceRenderer.render(fixed)
        val text = PdfOps.extractText(pdf)
        assertTrue(text.contains("Intra-State (CGST + SGST)"))
        assertTrue(text.contains("CGST"))
        assertTrue(text.contains("SGST / UTGST"))
        assertTrue(text.contains("1,180"))
        assertFalse(text.contains("Inter-State (IGST)"))
    }

    @Test
    fun posTotalsCalcTaxesRoundOffAndReceiptFooter() {
        val lines = listOf(
            PosCartLine("p7", "Milk 500ml", 28.0, 0.0, 2, "0401", "pouch"),
            PosCartLine("p1", "Basmati Rice 1kg", 145.0, 5.0, 1, "1006", "kg"),
            PosCartLine("p16", "Ball Pen (blue)", 10.0, 18.0, 3, "9608", "pcs"),
        )
        val t = PosEngine.totals(lines, interState = false, roundOff = true)
        assertEquals(56.0 + 145.0 + 30.0, t.taxableTotal, 0.001)
        // Rice 5% = 7.25 -> CGST 3.63 + SGST 3.62 ; Pens 18% = 5.40 -> 2.70 + 2.70
        assertEquals(6.33, t.cgstTotal, 0.001)
        assertEquals(6.32, t.sgstTotal, 0.001)
        assertEquals(12.65, t.taxTotal, 0.001)
        // 231 + 12.65 = 243.65 -> 244
        assertEquals(244.0, t.grandTotal, 0.001)
        assertEquals(0.35, t.roundOff, 0.001)

        val igst = PosEngine.totals(lines, interState = true, roundOff = true)
        assertTrue(igst.interState)
        assertEquals(12.65, igst.igstTotal, 0.001)
        assertEquals(0.0, igst.cgstTotal, 0.001)

        val pdf = PosEngine.receiptPdf(
            storeName = "Sharma General Store",
            storeAddress = "Shop 4, MG Road\nPune 411001",
            gstin = "27ABCDE1234F1Z5",
            invoiceNo = "POS-20261221-0001",
            dateText = "21-Dec-2026 10:30",
            lines = lines,
            interState = false,
            paymentMode = "Cash",
            amountPaid = 250.0,
            cashier = "Ravi",
            customerName = "Anita",
            customerPhone = "9876543210",
        )
        PDDocument.load(pdf).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val box = doc.getPage(0).mediaBox
            assertEquals(80f / 25.4f * 72f, box.width, 0.5f)
            assertTrue("receipt height should be cropped, was ${box.height}", box.height in 300f..900f)
        }
        val text = PdfOps.extractText(pdf)
        listOf(
            "Sharma General Store", "GSTIN: 27ABCDE1234F1Z5", "TAX INVOICE / RECEIPT",
            "POS-20261221-0001", "Cashier: Ravi", "Customer: Anita", "Mobile: 9876543210",
            "Milk 500ml", "Basmati Rice 1kg", "Ball Pen (blue)",
            "Taxable Value: 231.00", "CGST: 6.33", "SGST: 6.32", "Round Off: +0.35",
            "GRAND TOTAL: Rs 244.00", "Payment: Cash | Paid: 250.00 | Change: 6.00",
            "Rupees Two Hundred Forty Four Only", "Thank you! Visit again.",
        ).forEach { assertTrue("receipt PDF missing '$it' in: ${text.take(900)}", text.contains(it)) }
        assertFalse(text.contains("IGST"))

        // Inter-state with partial payment keeps due amount in footer.
        val due = PosEngine.receiptPdf(
            storeName = "Store", storeAddress = "", gstin = "", invoiceNo = "POS-2", dateText = "21-Dec-2026",
            lines = lines, interState = true, paymentMode = "UPI", amountPaid = 200.0,
        )
        val dueText = PdfOps.extractText(due)
        assertTrue(dueText.contains("IGST: 12.65"))
        assertTrue(dueText.contains("Due: 44.00"))
        assertFalse(dueText.contains("CGST"))
        assertTrue(runCatching { PosEngine.receiptPdf("S", "", "", "N", "D", emptyList()) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun wavConcatProducesPlayableCombinedWav() {
        fun wav(pcm: ByteArray, sampleRate: Int = 8000, channels: Int = 1, bits: Int = 16): ByteArray {
            val bos = ByteArrayOutputStream()
            fun le32(v: Int) { bos.write(v and 0xFF); bos.write((v ushr 8) and 0xFF); bos.write((v ushr 16) and 0xFF); bos.write((v ushr 24) and 0xFF) }
            fun le16(v: Int) { bos.write(v and 0xFF); bos.write((v ushr 8) and 0xFF) }
            val blockAlign = channels * bits / 8
            bos.write("RIFF".toByteArray(Charsets.ISO_8859_1)); le32(36 + pcm.size); bos.write("WAVE".toByteArray(Charsets.ISO_8859_1))
            bos.write("fmt ".toByteArray(Charsets.ISO_8859_1)); le32(16); le16(1); le16(channels); le32(sampleRate); le32(sampleRate * blockAlign); le16(blockAlign); le16(bits)
            bos.write("data".toByteArray(Charsets.ISO_8859_1)); le32(pcm.size); bos.write(pcm)
            return bos.toByteArray()
        }
        // 1 second of 8kHz 16-bit mono = 16000 bytes.
        val a = wav(ByteArray(16000) { 1 })
        val b = wav(ByteArray(8000) { 2 })
        assertEquals(1000L, WavUtil.durationMs(a))
        assertEquals(500L, WavUtil.durationMs(b))
        val merged = WavUtil.concat(listOf(a, b))
        assertEquals("RIFF", String(merged, 0, 4, Charsets.ISO_8859_1))
        assertEquals("WAVE", String(merged, 8, 4, Charsets.ISO_8859_1))
        assertEquals(1500L, WavUtil.durationMs(merged))
        val dataStart = 44
        assertEquals(1, merged[dataStart].toInt())
        assertEquals(2, merged[dataStart + 16000].toInt())
        assertEquals(merged.size, merged.size)

        // Empty / invalid input and incompatible formats are rejected cleanly.
        assertTrue(runCatching { WavUtil.concat(emptyList()) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { WavUtil.concat(listOf(a, wav(ByteArray(1600), sampleRate = 16000, channels = 1, bits = 16))) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { WavUtil.durationMs("not a wav".toByteArray()) }.exceptionOrNull() is IOException)
        val silence = wav(ByteArray(3200))
        assertEquals(200L, WavUtil.durationMs(WavUtil.concat(listOf(silence))))
    }
}
