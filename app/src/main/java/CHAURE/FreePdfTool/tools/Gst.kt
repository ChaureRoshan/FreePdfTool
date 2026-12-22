package CHAURE.FreePdfTool.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class InvoiceParty(
    val name: String,
    val address: String = "",
    val gstin: String = "",
    val state: String = "",
    val phone: String = "",
    val email: String = "",
)

data class InvoiceLine(
    val description: String,
    val hsn: String = "",
    val qty: Double,
    val rate: Double,
    val gstPercent: Double = 18.0,
    val discountPercent: Double = 0.0,
    val unit: String = "pcs",
)

data class InvoiceSpec(
    val seller: InvoiceParty,
    val buyer: InvoiceParty,
    val lines: List<InvoiceLine>,
    val invoiceNumber: String = "INV-001",
    val invoiceDate: String = "",
    val dueDate: String = "",
    val placeOfSupply: String = "",
    val reverseCharge: Boolean = false,
    val notes: String = "",
    val terms: String = "",
    val amountPaid: Double = 0.0,
    val roundOff: Boolean = true,
    val title: String = "TAX INVOICE",
    val currency: String = "INR",
)

data class InvoiceLineComputed(
    val line: InvoiceLine,
    val gross: Double,
    val discount: Double,
    val taxable: Double,
    val gstAmount: Double,
    val cgst: Double,
    val sgst: Double,
    val igst: Double,
    val total: Double,
)

data class HsnSummary(val hsn: String, val gstPercent: Double, val taxable: Double, val cgst: Double, val sgst: Double, val igst: Double)

data class InvoiceTotals(
    val interState: Boolean,
    val computed: List<InvoiceLineComputed>,
    val grossTotal: Double,
    val discountTotal: Double,
    val taxableTotal: Double,
    val cgstTotal: Double,
    val sgstTotal: Double,
    val igstTotal: Double,
    val taxTotal: Double,
    val roundOff: Double,
    val grandTotal: Double,
    val amountPaid: Double,
    val balanceDue: Double,
    val hsnSummary: List<HsnSummary>,
) {
    val amountInWords: String get() = GstCalc.amountInWords(grandTotal)
}

object GstCalc {

    fun normalizeState(s: String?): String {
        val t = s?.trim().orEmpty()
        if (t.isEmpty()) return ""
        val code = Regex("^(\\d{1,2})(\\D|$)").find(t)?.groupValues?.get(1)
        if (code != null) return code.padStart(2, '0')
        return t.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
    }

    fun isInterState(sellerState: String?, placeOfSupply: String?): Boolean {
        val a = normalizeState(sellerState)
        val b = normalizeState(placeOfSupply)
        if (a.isEmpty() || b.isEmpty()) return false
        return a != b
    }

    private fun r2(v: Double): Double = Math.round(v * 100.0) / 100.0

    fun compute(spec: InvoiceSpec, interState: Boolean? = null): InvoiceTotals {
        val pos = spec.placeOfSupply.ifBlank { spec.buyer.state.ifBlank { spec.seller.state } }
        val inter = interState ?: isInterState(spec.seller.state, pos)
        val computed = ArrayList<InvoiceLineComputed>()
        var grossT = 0.0; var discT = 0.0; var taxT = 0.0; var cgstT = 0.0; var sgstT = 0.0; var igstT = 0.0
        val hsnMap = LinkedHashMap<String, HsnSummary>()
        for (line in spec.lines) {
            val qty = line.qty.coerceAtLeast(0.0)
            val rate = line.rate.coerceAtLeast(0.0)
            val gstPct = line.gstPercent.coerceIn(0.0, 100.0)
            val discPct = line.discountPercent.coerceIn(0.0, 100.0)
            val gross = qty * rate
            val discount = gross * discPct / 100.0
            val taxable = r2(gross - discount)
            val tax = r2(taxable * gstPct / 100.0)
            val cgst = if (inter) 0.0 else r2(tax / 2.0)
            val sgst = if (inter) 0.0 else r2(tax - cgst)
            val igst = if (inter) tax else 0.0
            computed.add(InvoiceLineComputed(line, gross, discount, taxable, tax, cgst, sgst, igst, r2(taxable + tax)))
            grossT += gross; discT += discount; taxT += tax; cgstT += cgst; sgstT += sgst; igstT += igst
            val key = line.hsn.trim() + "|" + gstPct
            val prev = hsnMap[key]
            hsnMap[key] = HsnSummary(
                hsn = line.hsn.trim().ifEmpty { "—" }, gstPercent = gstPct,
                taxable = r2((prev?.taxable ?: 0.0) + taxable),
                cgst = r2((prev?.cgst ?: 0.0) + cgst),
                sgst = r2((prev?.sgst ?: 0.0) + sgst),
                igst = r2((prev?.igst ?: 0.0) + igst),
            )
        }
        val taxableT = r2(computed.sumOf { it.taxable })
        val beforeRound = taxableT + r2(cgstT) + r2(sgstT) + r2(igstT)
        val grand = if (spec.roundOff) Math.round(beforeRound).toDouble() else r2(beforeRound)
        val round = r2(grand - beforeRound)
        val paid = spec.amountPaid.coerceAtLeast(0.0)
        val balance = r2(grand - paid)
        return InvoiceTotals(
            interState = inter,
            computed = computed,
            grossTotal = r2(grossT),
            discountTotal = r2(discT),
            taxableTotal = taxableT,
            cgstTotal = r2(cgstT),
            sgstTotal = r2(sgstT),
            igstTotal = r2(igstT),
            taxTotal = r2(cgstT + sgstT + igstT),
            roundOff = round,
            grandTotal = grand,
            amountPaid = paid,
            balanceDue = balance,
            hsnSummary = hsnMap.values.toList(),
        )
    }

    // Indian digit grouping: 12,34,567.89
    fun groupIndian(value: Double): String {
        val neg = value < 0
        val cents = Math.round(abs(value) * 100.0).toLong()
        val whole = cents / 100
        val frac = cents % 100
        val s = whole.toString()
        val grouped = if (s.length <= 3) s else {
            val last3 = s.substring(s.length - 3)
            var rest = s.substring(0, s.length - 3)
            val parts = ArrayList<String>()
            while (rest.length > 2) {
                parts.add(0, rest.substring(rest.length - 2))
                rest = rest.substring(0, rest.length - 2)
            }
            if (rest.isNotEmpty()) parts.add(0, rest)
            parts.joinToString(",") + "," + last3
        }
        return (if (neg) "-" else "") + grouped + "." + frac.toString().padStart(2, '0')
    }

    fun money(value: Double, symbol: String = "₹"): String = (if (value < 0) "-" else "") + symbol + groupIndian(abs(value))

    private val ones = arrayOf("", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen")
    private val tens = arrayOf("", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety")

    private fun twoDigits(n: Int): String = when {
        n <= 0 -> ""
        n < 20 -> ones[n]
        else -> tens[n / 10] + (if (n % 10 != 0) " " + ones[n % 10] else "")
    }

    private fun threeDigits(n: Int): String {
        val h = n / 100
        val rest = n % 100
        return listOf(
            if (h > 0) ones[h] + " Hundred" else "",
            twoDigits(rest),
        ).filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun integerToIndianWords(n: Long): String {
        if (n == 0L) return "Zero"
        var rest = n
        val crore = rest / 10_000_000L; rest %= 10_000_000L
        val lakh = rest / 100_000L; rest %= 100_000L
        val thousand = rest / 1000L; rest %= 1000L
        val hundred = rest.toInt()
        val parts = ArrayList<String>()
        if (crore > 0) parts.add(integerToIndianWords(crore) + " Crore")
        if (lakh > 0) parts.add(twoDigits(lakh.toInt()) + " Lakh")
        if (thousand > 0) parts.add(twoDigits(thousand.toInt()) + " Thousand")
        if (hundred > 0) parts.add(threeDigits(hundred))
        return parts.joinToString(" ")
    }

    fun amountInWords(amount: Double, major: String = "Rupees", minor: String = "Paise", useIndian: Boolean = true): String {
        val neg = amount < 0
        val cents = Math.round(abs(amount) * 100.0).toLong()
        val whole = cents / 100
        val frac = (cents % 100).toInt()
        val wholeWords = if (useIndian) integerToIndianWords(whole) else whole.toString()
        val sb = StringBuilder()
        if (neg) sb.append("Minus ")
        sb.append(major).append(' ').append(wholeWords)
        if (frac > 0) sb.append(" and ").append(minor).append(' ').append(twoDigits(frac))
        sb.append(" Only")
        return sb.toString()
    }
}

object InvoiceRenderer {

    // Builds a complete, printable GST tax invoice PDF (A4 portrait).
    fun render(spec: InvoiceSpec, fonts: FontSources = FontSources.STANDARD, currencySymbol: String = "₹"): ByteArray {
        val totals = GstCalc.compute(spec)
        PDDocument().use { doc ->
            val docFonts = DocFonts(doc, fonts)
            val w = 595.28f
            val h = 841.89f
            val writer = RichDocWriter(doc, docFonts, pageWidth = w, pageHeight = h, marginLeft = 34f, marginRight = 34f, marginTop = 34f, marginBottom = 42f, showPageNumbers = false)
            val dark = 0xFF111827.toInt()
            val muted = 0xFF4B5563.toInt()
            val brand = 0xFF312E81.toInt()
            val line = 0xFFD1D5DB.toInt()

            // Header band
            writer.addSpans(
                listOf(Span(spec.seller.name.ifBlank { "Seller" }, bold = true, colorArgb = brand, sizeScale = 1.55f)),
                ParaStyle(size = 12f, bold = true, spaceAfter = 1f),
            )
            val sellerLine = listOfNotNull(
                spec.seller.address.takeIf { it.isNotBlank() },
                spec.seller.phone.takeIf { it.isNotBlank() }?.let { "Ph: $it" },
                spec.seller.email.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (sellerLine.isNotBlank()) writer.addParagraph(sellerLine, ParaStyle(size = 8.6f, colorArgb = muted, spaceAfter = 1f))
            val sellerIds = listOfNotNull(
                spec.seller.gstin.takeIf { it.isNotBlank() }?.let { "GSTIN: $it" },
                spec.seller.state.takeIf { it.isNotBlank() }?.let { "State: $it" },
            ).joinToString("  ·  ")
            if (sellerIds.isNotBlank()) writer.addSpans(listOf(Span(sellerIds, bold = true, colorArgb = 0xFF1F2937.toInt())), ParaStyle(size = 8.6f, spaceAfter = 6f))
            writer.addHorizontalRule(colorArgb = brand, spaceBefore = 2f, spaceAfter = 8f)

            writer.addSpans(listOf(Span(spec.title.uppercase(Locale.ROOT), bold = true, colorArgb = dark)), ParaStyle(size = 14f, bold = true, align = FlowAlign.CENTER, spaceAfter = 8f))

            // Bill-to / invoice meta
            val buyerText = buildString {
                append(spec.buyer.name.ifBlank { "Customer" })
                if (spec.buyer.address.isNotBlank()) append("\n").append(spec.buyer.address)
                val ids = listOfNotNull(
                    spec.buyer.gstin.takeIf { it.isNotBlank() }?.let { "GSTIN: $it" },
                    spec.buyer.state.takeIf { it.isNotBlank() }?.let { "State: $it" },
                    spec.buyer.phone.takeIf { it.isNotBlank() }?.let { "Ph: $it" },
                )
                if (ids.isNotEmpty()) append("\n").append(ids.joinToString(" · "))
            }
            val pos = spec.placeOfSupply.ifBlank { spec.buyer.state.ifBlank { spec.seller.state } }
            val metaRows = ArrayList<List<FlowCell>>()
            metaRows.add(listOf(FlowCell("Invoice No.", bold = true, fillArgb = 0xFFF3F4F6.toInt()), FlowCell(spec.invoiceNumber)))
            metaRows.add(listOf(FlowCell("Invoice Date", bold = true, fillArgb = 0xFFF3F4F6.toInt()), FlowCell(spec.invoiceDate)))
            if (spec.dueDate.isNotBlank()) metaRows.add(listOf(FlowCell("Due Date", bold = true, fillArgb = 0xFFF3F4F6.toInt()), FlowCell(spec.dueDate)))
            metaRows.add(listOf(FlowCell("Place of Supply", bold = true, fillArgb = 0xFFF3F4F6.toInt()), FlowCell(pos)))
            metaRows.add(listOf(FlowCell("Supply Type", bold = true, fillArgb = 0xFFF3F4F6.toInt()), FlowCell(if (totals.interState) "Inter-State (IGST)" else "Intra-State (CGST + SGST)")))
            metaRows.add(listOf(FlowCell("Reverse Charge", bold = true, fillArgb = 0xFFF3F4F6.toInt()), FlowCell(if (spec.reverseCharge) "Yes" else "No")))
            writer.addTable(
                listOf(
                    listOf(FlowCell("BILL TO", bold = true, fillArgb = 0xFFEEF2FF.toInt(), colorArgb = brand), FlowCell("INVOICE DETAILS", bold = true, fillArgb = 0xFFEEF2FF.toInt(), colorArgb = brand)),
                    listOf(FlowCell(buyerText), FlowCell(metaRows.joinToString("\n") { "${it[0].text}: ${it[1].text}" })),
                ),
                colFractions = listOf(0.52f, 0.48f), fontSize = 8.8f, headerRow = true, cellPadding = 5f,
            )
            writer.addSpacer(6f)

            // Items table
            val inter = totals.interState
            val headers = if (inter) listOf("#", "Description", "HSN/SAC", "Qty", "Rate", "Disc%", "Taxable", "IGST %", "IGST Amt", "Total")
            else listOf("#", "Description", "HSN/SAC", "Qty", "Rate", "Disc%", "Taxable", "GST %", "CGST", "SGST", "Total")
            val rows = ArrayList<List<FlowCell>>()
            rows.add(headers.map { FlowCell(it, bold = true, align = if (it == "#" || it == "Description" || it == "HSN/SAC") FlowAlign.LEFT else FlowAlign.RIGHT) })
            for ((i, c) in totals.computed.withIndex()) {
                val l = c.line
                val base = mutableListOf(
                    FlowCell((i + 1).toString(), align = FlowAlign.RIGHT),
                    FlowCell(l.description),
                    FlowCell(l.hsn.ifBlank { "—" }),
                    FlowCell(fmtQty(l.qty) + (if (l.unit.isNotBlank()) " ${l.unit}" else ""), align = FlowAlign.RIGHT),
                    FlowCell(GstCalc.groupIndian(l.rate).removeSuffix(".00"), align = FlowAlign.RIGHT),
                    FlowCell(fmtPct(l.discountPercent), align = FlowAlign.RIGHT),
                    FlowCell(GstCalc.groupIndian(c.taxable), align = FlowAlign.RIGHT),
                    FlowCell(fmtPct(l.gstPercent), align = FlowAlign.RIGHT),
                )
                if (inter) {
                    base.add(FlowCell(GstCalc.groupIndian(c.igst), align = FlowAlign.RIGHT))
                } else {
                    base.add(FlowCell(GstCalc.groupIndian(c.cgst), align = FlowAlign.RIGHT))
                    base.add(FlowCell(GstCalc.groupIndian(c.sgst), align = FlowAlign.RIGHT))
                }
                base.add(FlowCell(GstCalc.groupIndian(c.total), align = FlowAlign.RIGHT))
                rows.add(base)
            }
            val fractions = if (inter) listOf(0.035f, 0.255f, 0.085f, 0.085f, 0.09f, 0.065f, 0.105f, 0.075f, 0.095f, 0.11f)
            else listOf(0.032f, 0.235f, 0.08f, 0.08f, 0.085f, 0.062f, 0.098f, 0.068f, 0.085f, 0.085f, 0.09f)
            writer.addTable(rows, colFractions = fractions, fontSize = 8.0f, headerRow = true, cellPadding = 3.6f)

            // Totals block (right aligned table)
            val sym = currencySymbol
            val totalRows = ArrayList<List<FlowCell>>()
            if (totals.discountTotal > 0.005) totalRows.add(listOf(FlowCell("Gross Value", align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.grossTotal, sym), align = FlowAlign.RIGHT)))
            if (totals.discountTotal > 0.005) totalRows.add(listOf(FlowCell("Discount", align = FlowAlign.RIGHT), FlowCell("-" + GstCalc.money(totals.discountTotal, sym), align = FlowAlign.RIGHT)))
            totalRows.add(listOf(FlowCell("Taxable Value", align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.taxableTotal, sym), align = FlowAlign.RIGHT)))
            if (totals.interState) {
                totalRows.add(listOf(FlowCell("IGST", align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.igstTotal, sym), align = FlowAlign.RIGHT)))
            } else {
                totalRows.add(listOf(FlowCell("CGST", align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.cgstTotal, sym), align = FlowAlign.RIGHT)))
                totalRows.add(listOf(FlowCell("SGST / UTGST", align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.sgstTotal, sym), align = FlowAlign.RIGHT)))
            }
            if (abs(totals.roundOff) > 0.004) totalRows.add(listOf(FlowCell("Round Off", align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.roundOff, sym), align = FlowAlign.RIGHT)))
            totalRows.add(listOf(FlowCell("GRAND TOTAL", bold = true, fillArgb = 0xFFEEF2FF.toInt(), colorArgb = brand, align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.grandTotal, sym), bold = true, fillArgb = 0xFFEEF2FF.toInt(), colorArgb = brand, align = FlowAlign.RIGHT)))
            if (totals.amountPaid > 0.004) {
                totalRows.add(listOf(FlowCell("Amount Paid", align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.amountPaid, sym), align = FlowAlign.RIGHT)))
                totalRows.add(listOf(FlowCell("Balance Due", bold = true, align = FlowAlign.RIGHT), FlowCell(GstCalc.money(totals.balanceDue, sym), bold = true, align = FlowAlign.RIGHT)))
            }
            // Use a 2-col table spanning only the right half by adding an empty spacer column.
            val summaryRows = totalRows.map { listOf(FlowCell(""), it[0], it[1]) }.toMutableList()
            summaryRows.add(0, listOf(FlowCell("", bold = true), FlowCell("Summary", bold = true, fillArgb = 0xFFF9FAFB.toInt()), FlowCell("", fillArgb = 0xFFF9FAFB.toInt())))
            writer.addTable(summaryRows, colFractions = listOf(0.46f, 0.30f, 0.24f), fontSize = 8.6f, headerRow = true, cellPadding = 4.2f, gridColorArgb = line)

            writer.addSpans(listOf(Span("Amount in words: ", bold = true, colorArgb = muted), Span(totals.amountInWords, italic = true, colorArgb = dark)), ParaStyle(size = 8.8f, spaceBefore = 4f, spaceAfter = 8f))

            // HSN summary
            if (totals.hsnSummary.isNotEmpty()) {
                writer.addSpans(listOf(Span("HSN / SAC Summary", bold = true, colorArgb = brand)), ParaStyle(size = 9.5f, bold = true, spaceBefore = 2f, spaceAfter = 3f))
                val hsnRows = ArrayList<List<FlowCell>>()
                hsnRows.add(listOf(FlowCell("HSN/SAC", bold = true), FlowCell("GST %", bold = true, align = FlowAlign.RIGHT), FlowCell("Taxable Value", bold = true, align = FlowAlign.RIGHT), FlowCell("CGST", bold = true, align = FlowAlign.RIGHT), FlowCell("SGST", bold = true, align = FlowAlign.RIGHT), FlowCell("IGST", bold = true, align = FlowAlign.RIGHT)))
                for (hs in totals.hsnSummary) {
                    hsnRows.add(listOf(
                        FlowCell(hs.hsn), FlowCell(fmtPct(hs.gstPercent), align = FlowAlign.RIGHT),
                        FlowCell(GstCalc.groupIndian(hs.taxable), align = FlowAlign.RIGHT),
                        FlowCell(GstCalc.groupIndian(hs.cgst), align = FlowAlign.RIGHT),
                        FlowCell(GstCalc.groupIndian(hs.sgst), align = FlowAlign.RIGHT),
                        FlowCell(GstCalc.groupIndian(hs.igst), align = FlowAlign.RIGHT),
                    ))
                }
                writer.addTable(hsnRows, fontSize = 8.0f, headerRow = true, cellPadding = 3.4f)
            }

            // Notes, terms, signature
            if (spec.notes.isNotBlank() || spec.terms.isNotBlank() || spec.buyer.name.isNotBlank() || spec.seller.name.isNotBlank()) {
                val termsText = buildString {
                    if (spec.terms.isNotBlank()) append("Terms & Conditions:\n").append(spec.terms.trim()).append('\n')
                    if (spec.notes.isNotBlank()) append("\nNotes: ").append(spec.notes.trim())
                }.trim()
                val signature = buildString {
                    append("For ").append(spec.seller.name.ifBlank { "Seller" }).append("\n\n\n\n")
                    append("Authorised Signatory")
                }
                if (termsText.isNotBlank()) {
                    writer.addTable(
                        listOf(
                            listOf(FlowCell("Terms & Notes", bold = true, fillArgb = 0xFFF9FAFB.toInt()), FlowCell("Signature", bold = true, fillArgb = 0xFFF9FAFB.toInt())),
                            listOf(FlowCell(termsText), FlowCell(signature, align = FlowAlign.RIGHT)),
                        ),
                        colFractions = listOf(0.62f, 0.38f), fontSize = 8.2f, headerRow = true, cellPadding = 5f,
                    )
                } else {
                    writer.addSpacer(28f)
                    writer.addSpans(listOf(Span(signature)), ParaStyle(size = 9f, align = FlowAlign.RIGHT, spaceAfter = 2f))
                }
            }
            writer.addSpacer(4f)
            writer.addSpans(
                listOf(Span("Declaration: We declare that this invoice shows the actual price of the goods/services described and that all particulars are true and correct. Generated offline with FreePdfTool.", italic = true, colorArgb = 0xFF6B7280.toInt())),
                ParaStyle(size = 7.4f, spaceAfter = 0f),
            )
            writer.finish()
            val di = doc.documentInformation
            runCatching { di.title = "${spec.title} ${spec.invoiceNumber}" }
            runCatching { di.author = spec.seller.name }
            runCatching { di.creator = "FreePdfTool GST Invoice" }
            return PdfOps.save(doc)
        }
    }

    fun fmtQty(v: Double): String = if (abs(v - Math.rint(v)) < 0.00001) v.toLong().toString() else String.format(Locale.US, "%.2f", v)
    fun fmtPct(v: Double): String = if (abs(v - Math.rint(v)) < 0.00001) v.toLong().toString() + "%" else String.format(Locale.US, "%.2f%%", v)

    fun sampleSpec(): InvoiceSpec = InvoiceSpec(
        seller = InvoiceParty("Shree Traders", "12, MG Road, Bengaluru, Karnataka 560001", "29ABCDE1234F1Z5", "29-Karnataka", "+91 98765 43210", "billing@shreetraders.example"),
        buyer = InvoiceParty("ABC Enterprises", "45, Ring Road, Surat, Gujarat 395002", "24ABCDE5678G1Z9", "24-Gujarat", "+91 91234 56789"),
        lines = listOf(
            InvoiceLine("Stainless Steel Water Bottle 1L", "7323", 12.0, 450.0, 18.0, 0.0, "pcs"),
            InvoiceLine("Insulated Travel Mug 350ml", "7323", 6.0, 320.0, 18.0, 5.0, "pcs"),
            InvoiceLine("Cotton Carry Bag (pack of 10)", "4202", 4.0, 180.0, 5.0, 0.0, "pack"),
        ),
        invoiceNumber = "INV-2026-0142",
        invoiceDate = "21-Dec-2026",
        dueDate = "05-Jan-2027",
        placeOfSupply = "24-Gujarat",
        terms = "1. Payment due within 15 days of invoice date.\n2. Interest @ 18% p.a. applies on delayed payments.\n3. Goods once sold will not be taken back.",
    )
}

/* ============================== POS Billing ============================== */

data class PosProduct(
    val id: String,
    val name: String,
    val price: Double,
    val gstPercent: Double = 5.0,
    val hsn: String = "",
    val unit: String = "pcs",
    val stock: Int? = null,
    val barcode: String = "",
)

data class PosCartLine(
    val productId: String,
    val name: String,
    val price: Double,
    val gstPercent: Double,
    val qty: Int,
    val hsn: String = "",
    val unit: String = "pcs",
    val discountPercent: Double = 0.0,
)

data class PosSale(
    val invoiceNo: String,
    val dateMillis: Long,
    val lines: List<PosCartLine>,
    val grandTotal: Double,
    val paymentMode: String,
    val customerName: String = "",
    val customerPhone: String = "",
)

object PosEngine {

    val DEFAULT_CATALOG: List<PosProduct> = listOf(
        PosProduct("p1", "Basmati Rice 1kg", 145.0, 5.0, "1006", "kg", 40, "8901001000011"),
        PosProduct("p2", "Wheat Atta 5kg", 240.0, 5.0, "1101", "bag", 25, "8901001000028"),
        PosProduct("p3", "Toor Dal 1kg", 175.0, 5.0, "0713", "kg", 30, "8901001000035"),
        PosProduct("p4", "Sunflower Oil 1L", 155.0, 5.0, "1512", "bottle", 24, "8901001000042"),
        PosProduct("p5", "Sugar 1kg", 48.0, 5.0, "1701", "kg", 50, "8901001000059"),
        PosProduct("p6", "Tea Powder 500g", 265.0, 5.0, "0902", "pack", 18, "8901001000066"),
        PosProduct("p7", "Milk 500ml", 28.0, 0.0, "0401", "pouch", 60, "8901001000073"),
        PosProduct("p8", "Detergent Powder 1kg", 130.0, 18.0, "3402", "pack", 20, "8901001000080"),
        PosProduct("p9", "Dishwash Liquid 750ml", 189.0, 18.0, "3402", "bottle", 15, "8901001000097"),
        PosProduct("p10", "Toothpaste 150g", 115.0, 18.0, "3306", "tube", 28, "8901001000103"),
        PosProduct("p11", "Bath Soap 100g x 3", 165.0, 18.0, "3401", "pack", 22, "8901001000110"),
        PosProduct("p12", "Shampoo 180ml", 215.0, 18.0, "3305", "bottle", 16, "8901001000127"),
        PosProduct("p13", "Biscuits 250g", 45.0, 18.0, "1905", "pack", 45, "8901001000134"),
        PosProduct("p14", "Cold Drink 600ml", 40.0, 28.0, "2202", "bottle", 36, "8901001000141"),
        PosProduct("p15", "Notebook 200 pages", 60.0, 12.0, "4820", "pcs", 32, "8901001000158"),
        PosProduct("p16", "Ball Pen (blue)", 10.0, 18.0, "9608", "pcs", 100, "8901001000165"),
        PosProduct("p17", "LED Bulb 9W", 120.0, 12.0, "8539", "pcs", 18, "8901001000172"),
        PosProduct("p18", "Chocolate Bar 50g", 35.0, 18.0, "1806", "pcs", 55, "8901001000189"),
    )

    fun totals(lines: List<PosCartLine>, interState: Boolean = false, roundOff: Boolean = true): InvoiceTotals {
        val spec = InvoiceSpec(
            seller = InvoiceParty("Store"),
            buyer = InvoiceParty("Customer"),
            lines = lines.map { l ->
                InvoiceLine(
                    description = l.name, hsn = l.hsn, qty = l.qty.toDouble(), rate = l.price,
                    gstPercent = l.gstPercent, discountPercent = l.discountPercent, unit = l.unit,
                )
            },
            roundOff = roundOff,
        )
        return GstCalc.compute(spec, interState)
    }

    // Classic narrow receipt (80mm paper roll) for thermal / Bluetooth POS printers and normal printers.
    fun receiptPdf(
        storeName: String,
        storeAddress: String,
        gstin: String,
        invoiceNo: String,
        dateText: String,
        lines: List<PosCartLine>,
        interState: Boolean = false,
        paymentMode: String = "Cash",
        amountPaid: Double? = null,
        cashier: String = "",
        customerName: String = "",
        customerPhone: String = "",
        fonts: FontSources = FontSources.STANDARD,
        widthMm: Float = 80f,
    ): ByteArray {
        require(lines.isNotEmpty()) { "Cart is empty" }
        val totals = totals(lines, interState, roundOff = true)
        val pageW = widthMm / 25.4f * 72f
        val margin = 12f
        PDDocument().use { doc ->
            val docFonts = DocFonts(doc, fonts)
            val writer = RichDocWriter(
                doc, docFonts,
                pageWidth = pageW, pageHeight = 1200f,
                marginLeft = margin, marginRight = margin, marginTop = 16f, marginBottom = 16f,
                showPageNumbers = false,
            )
            val dark = 0xFF000000.toInt()
            writer.addSpans(listOf(Span(storeName.ifBlank { "MY STORE" }, bold = true, colorArgb = dark)), ParaStyle(size = 12f, bold = true, align = FlowAlign.CENTER, spaceAfter = 2f))
            for (l in storeAddress.split('\n').filter { it.isNotBlank() }) {
                writer.addParagraph(l.trim(), ParaStyle(size = 7.4f, colorArgb = dark, align = FlowAlign.CENTER, spaceAfter = 1f))
            }
            if (gstin.isNotBlank()) writer.addParagraph("GSTIN: $gstin", ParaStyle(size = 7.6f, colorArgb = dark, align = FlowAlign.CENTER, spaceAfter = 2f))
            writer.addParagraph("TAX INVOICE / RECEIPT", ParaStyle(size = 8.2f, bold = true, colorArgb = dark, align = FlowAlign.CENTER, spaceAfter = 4f))
            writer.addParagraph("--------------------------------", ParaStyle(size = 8f, align = FlowAlign.CENTER, spaceAfter = 3f))
            writer.addParagraph("Bill No: $invoiceNo", ParaStyle(size = 7.8f, colorArgb = dark, spaceAfter = 1f))
            writer.addParagraph("Date: $dateText", ParaStyle(size = 7.8f, colorArgb = dark, spaceAfter = 1f))
            if (cashier.isNotBlank()) writer.addParagraph("Cashier: $cashier", ParaStyle(size = 7.8f, colorArgb = dark, spaceAfter = 1f))
            if (customerName.isNotBlank()) writer.addParagraph("Customer: $customerName", ParaStyle(size = 7.8f, colorArgb = dark, spaceAfter = 1f))
            if (customerPhone.isNotBlank()) writer.addParagraph("Mobile: $customerPhone", ParaStyle(size = 7.8f, colorArgb = dark, spaceAfter = 1f))
            writer.addParagraph("--------------------------------", ParaStyle(size = 8f, align = FlowAlign.CENTER, spaceAfter = 3f))

            // Item lines: name, qty x rate + GST, amount (readable on 58/80mm rolls).
            for (c in totals.computed) {
                val l = c.line
                writer.addParagraph(l.description, ParaStyle(size = 7.8f, colorArgb = dark, spaceAfter = 0f, lineHeightFactor = 1.25f))
                val qty = InvoiceRenderer.fmtQty(l.qty)
                val rate = fmt2(l.rate)
                val amt = fmt2(c.total)
                val taxNote = if (l.gstPercent > 0) "  GST ${InvoiceRenderer.fmtPct(l.gstPercent)}" else ""
                writer.addParagraph("  $qty x $rate$taxNote", ParaStyle(size = 6.9f, colorArgb = 0xFF374151.toInt(), spaceAfter = 0f))
                writer.addParagraph("  Amount: $amt", ParaStyle(size = 7.6f, bold = true, colorArgb = dark, align = FlowAlign.RIGHT, spaceAfter = 2f))
            }
            writer.addParagraph("--------------------------------", ParaStyle(size = 8f, align = FlowAlign.CENTER, spaceAfter = 3f))
            val muted = 0xFF374151.toInt()
            if (totals.discountTotal > 0) {
                writer.addParagraph("Gross: ${fmt2(totals.grossTotal)}   Discount: -${fmt2(totals.discountTotal)}", ParaStyle(size = 7.4f, colorArgb = muted, spaceAfter = 1f))
            }
            writer.addParagraph("Taxable Value: ${fmt2(totals.taxableTotal)}", ParaStyle(size = 7.6f, colorArgb = dark, spaceAfter = 1f))
            if (totals.interState) {
                if (totals.igstTotal > 0) writer.addParagraph("IGST: ${fmt2(totals.igstTotal)}", ParaStyle(size = 7.6f, colorArgb = dark, spaceAfter = 1f))
            } else if (totals.cgstTotal > 0 || totals.sgstTotal > 0) {
                writer.addParagraph("CGST: ${fmt2(totals.cgstTotal)}   SGST: ${fmt2(totals.sgstTotal)}", ParaStyle(size = 7.6f, colorArgb = dark, spaceAfter = 1f))
            }
            if (totals.roundOff != 0.0) {
                writer.addParagraph("Round Off: ${if (totals.roundOff < 0) "-" else "+"}${fmt2(abs(totals.roundOff))}", ParaStyle(size = 7.2f, colorArgb = muted, spaceAfter = 1f))
            }
            writer.addParagraph("GRAND TOTAL: Rs ${fmt2(totals.grandTotal)}", ParaStyle(size = 10f, bold = true, colorArgb = dark, align = FlowAlign.RIGHT, spaceAfter = 2f))
            val payLine = buildString {
                append("Payment: ").append(paymentMode)
                if (amountPaid != null) {
                    append(" | Paid: ").append(fmt2(amountPaid))
                    val change = amountPaid - totals.grandTotal
                    if (change >= 0.005) append(" | Change: ").append(fmt2(change))
                    else if (change < -0.005) append(" | Due: ").append(fmt2(-change))
                }
            }
            writer.addParagraph(payLine, ParaStyle(size = 7.6f, colorArgb = dark, spaceAfter = 1f))
            writer.addParagraph(totals.amountInWords, ParaStyle(size = 6.8f, colorArgb = muted, spaceAfter = 2f))
            writer.addParagraph("Thank you! Visit again.", ParaStyle(size = 7.8f, bold = true, colorArgb = dark, align = FlowAlign.CENTER, spaceAfter = 0f))
            writer.finish()
            // Crop page height to content: use the y of the last page's content union via a simple estimate.
            return cropReceiptHeight(doc, pageW, totals, lines.size)
        }
    }

    // Shrinks the 1200pt roll pages to fit the printed content so the receipt
    // has no long blank tail. Content is drawn from the top, so we wrap it in a
    // translation that moves it to the top of the shorter MediaBox.
    private fun cropReceiptHeight(doc: PDDocument, pageW: Float, totals: InvoiceTotals, lineCount: Int): ByteArray {
        val oldHeight = 1200f
        val newHeight = (150f + lineCount * 42f + 130f + 70f).coerceIn(300f, oldHeight)
        val box = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(0f, 0f, pageW, newHeight)
        val dy = newHeight - oldHeight
        val prefix = String.format(Locale.US, "q 1 1 1 rg 0 0 %.2f %.2f re f Q\nq 1 0 0 1 0 %.3f cm\n", pageW, newHeight, dy).toByteArray(Charsets.ISO_8859_1)
        val suffix = "\nQ\n".toByteArray(Charsets.ISO_8859_1)
        for (page in doc.pages) {
            val oldTop = page.mediaBox.upperRightY
            // Only crop single-page receipts; multi-page receipts keep their original height minus nothing.
            if (oldTop <= newHeight + 1f) continue
            val old = page.contents?.use { it.readBytes() } ?: ByteArray(0)
            val joined = ByteArray(prefix.size + old.size + suffix.size)
            System.arraycopy(prefix, 0, joined, 0, prefix.size)
            System.arraycopy(old, 0, joined, prefix.size, old.size)
            System.arraycopy(suffix, 0, joined, prefix.size + old.size, suffix.size)
            page.setContents(com.tom_roush.pdfbox.pdmodel.common.PDStream(doc, java.io.ByteArrayInputStream(joined), com.tom_roush.pdfbox.cos.COSName.FLATE_DECODE))
            page.mediaBox = box
            page.cropBox = box
        }
        return PdfOps.save(doc)
    }

    private fun fmt2(v: Double): String = GstCalc.groupIndian(v)
}
