package CHAURE.FreePdfTool.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Camera
import compose.icons.tablericons.Check
import compose.icons.tablericons.Copy
import compose.icons.tablericons.CurrencyRupee
import compose.icons.tablericons.Eraser
import compose.icons.tablericons.Folder
import compose.icons.tablericons.InfoCircle
import compose.icons.tablericons.Minus
import compose.icons.tablericons.Messages
import compose.icons.tablericons.Plus
import compose.icons.tablericons.Qrcode
import compose.icons.tablericons.Receipt
import compose.icons.tablericons.Send
import compose.icons.tablericons.Settings
import compose.icons.tablericons.Share
import compose.icons.tablericons.ShoppingCart
import compose.icons.tablericons.Trash
import compose.icons.tablericons.Wifi
import compose.icons.tablericons.WifiOff
import compose.icons.tablericons.X
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import CHAURE.FreePdfTool.tools.AndroidPdf
import CHAURE.FreePdfTool.tools.ChatAnswer
import CHAURE.FreePdfTool.tools.ChatIndex
import CHAURE.FreePdfTool.tools.FontAssets
import CHAURE.FreePdfTool.tools.GstCalc
import CHAURE.FreePdfTool.tools.HsnSummary
import CHAURE.FreePdfTool.tools.InvoiceLine
import CHAURE.FreePdfTool.tools.InvoiceParty
import CHAURE.FreePdfTool.tools.InvoiceRenderer
import CHAURE.FreePdfTool.tools.InvoiceSpec
import CHAURE.FreePdfTool.tools.P2pShareServer
import CHAURE.FreePdfTool.tools.PickedInput
import CHAURE.FreePdfTool.tools.PosCartLine
import CHAURE.FreePdfTool.tools.PosEngine
import CHAURE.FreePdfTool.tools.PosProduct
import CHAURE.FreePdfTool.tools.ResultFile
import CHAURE.FreePdfTool.tools.SharedFile
import CHAURE.FreePdfTool.tools.ToolExec
import CHAURE.FreePdfTool.tools.ToolFiles
import CHAURE.FreePdfTool.tools.ToolResult
import CHAURE.FreePdfTool.tools.WbStroke
import CHAURE.FreePdfTool.tools.WhiteboardClient
import CHAURE.FreePdfTool.tools.WhiteboardServer
import CHAURE.FreePdfTool.tools.formatBytes
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/* ============================== Chat with PDF (extractive, offline) ============================== */

private data class ChatTurn(
    val question: String,
    val answer: ChatAnswer? = null,
    val pending: Boolean = false,
)

@Composable
internal fun ChatPanel(spec: ToolSpec, initialPicked: PickedInput? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<PickedInput?>(null) }
    var index by remember { mutableStateOf<ChatIndex?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var question by remember { mutableStateOf("") }
    val turns = remember { mutableStateListOf<ChatTurn>() }
    val suggestionState = remember { mutableStateListOf<String>() }

    fun load(p: PickedInput) {
        picked = p
        loading = true
        loadError = null
        index = null
        turns.clear()
        scope.launch {
            try {
                val pages = ToolExec.pagesText(context, p)
                val idx = withContext(Dispatchers.Default) { ChatIndex(pages) }
                index = idx
                if (idx.sentenceCount == 0) {
                    loadError = "No selectable text was found in this PDF. It is probably a scan — run OCR Searchable PDF first, then come back to chat with it."
                }
            } catch (t: Throwable) {
                loadError = ToolExec.friendlyError(t)
            } finally {
                loading = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load(PickedInput(uri, ToolFiles.displayName(context, uri)))
    }
    LaunchedEffect(initialPicked) {
        if (initialPicked != null && picked == null) load(initialPicked)
    }

    fun send(raw: String) {
        val q = raw.trim()
        val idx = index ?: return
        if (q.isEmpty() || turns.any { it.pending }) return
        val at = turns.size
        turns.add(ChatTurn(q, pending = true))
        question = ""
        scope.launch {
            val ans = withContext(Dispatchers.Default) { idx.ask(q) }
            if (at <= turns.lastIndex) turns[at] = ChatTurn(q, ans, pending = false)
        }
    }

    LaunchedEffect(index) {
        suggestionState.clear()
        if (index != null) {
            suggestionState.addAll(listOf("Summarize this PDF", "What is this document about?", "What are the key numbers or dates?", "Who is mentioned?"))
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        runCatching { picker.launch(arrayOf("application/pdf")) }
                            .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
                    },
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(TablerIcons.Folder, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (picked == null) "Choose PDF" else "Change PDF")
                }
                Text(
                    picked?.name ?: "No PDF chosen yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                Text("Reading PDF and indexing sentences…", style = MaterialTheme.typography.bodySmall)
            }
        }
        loadError?.let { msg ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { ErrorCard(msg) }
        }

        val idx = index
        if (idx == null) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BadgeChip("Extractive · offline")
                            Text("Chat with PDF", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            "Ask questions in plain words and get answers that are quoted directly from your PDF, with the page number and the exact sentence as a citation.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 21.sp,
                        )
                    }
                }
                NoteCard(
                    "How it works: the PDF is split into sentences and indexed on-device with BM25 keyword ranking (the same idea as a search engine). " +
                        "Your question is matched against that index and the best-matching sentences are quoted back. It does not write new prose or call any AI server — if the answer is not in the PDF, it will say so.",
                )
                NoteCard(spec.note ?: "")
                if (picked == null) {
                    NoteCard("Choose a PDF above to start. Scanned documents need OCR first (PDF Tools → OCR — Searchable PDF).")
                }
            }
        } else {
            Text(
                "${picked?.name.orEmpty()} · ${idx.sentenceCount} indexed sentence(s) · ${idx.pageCount} page(s)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (turns.isEmpty()) {
                    item(key = "suggest") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Try asking", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                            for (s in suggestionState) {
                                Surface(
                                    onClick = { send(s) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(s, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            NoteCard("Answers are quoted sentences from the PDF — this is retrieval, not a generative chatbot. It cannot summarise beyond what is written, reason about the topic, or answer from general knowledge.")
                        }
                    }
                }
                itemsIndexed(turns) { _, turn ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(
                                shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.widthIn(max = 300.dp),
                            ) {
                                Text(turn.question, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (turn.pending) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                                        Text("Searching the PDF…", style = MaterialTheme.typography.bodySmall)
                                    }
                                } else {
                                    val ans = turn.answer
                                    if (ans != null) {
                                        Text(ans.text, style = MaterialTheme.typography.bodyMedium, lineHeight = 21.sp)
                                        if (ans.citations.isNotEmpty()) {
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                for (c in ans.citations.take(4)) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                                                        BadgeChip("p. ${c.page}")
                                                        Text("“${c.excerpt.take(220)}${if (c.excerpt.length > 220) "…" else ""}”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                        if (!ans.matched) {
                                            Text(
                                                "No sentence in the PDF strongly matches this question. Try using words that appear in the document, or ask “Summarize this PDF”.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                        ans.suggestion?.takeIf { it.isNotBlank() }?.let { sug ->
                                            TextButton(onClick = { send(sug) }, contentPadding = PaddingValues(0.dp)) {
                                                Icon(TablerIcons.Send, null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(sug, style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it },
                        placeholder = { Text("Ask something about this PDF…", style = MaterialTheme.typography.bodySmall) },
                        modifier = Modifier.weight(1f),
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                    IconButton(onClick = { send(question) }, enabled = question.isNotBlank() && !turns.any { it.pending }) {
                        Icon(
                            TablerIcons.Send, "Ask question",
                            tint = if (question.isNotBlank() && !turns.any { it.pending }) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

/* ============================== GST Invoice Generator ============================== */

private data class GstLineForm(
    val key: Long,
    val description: String = "",
    val hsn: String = "",
    val qty: String = "1",
    val rate: String = "0",
    val gstPercent: String = "18",
    val discountPercent: String = "0",
    val unit: String = "pcs",
)

@Composable
private fun GField(
    value: String,
    label: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    number: Boolean = false,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        singleLine = singleLine,
        modifier = modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text),
    )
}

@Composable
internal fun GstInvoicePanel(spec: ToolSpec, session: ToolSession, scope: CoroutineScope) {
    val context = LocalContext.current
    val sample = remember { InvoiceRenderer.sampleSpec() }
    // Seller
    var sellerName by remember { mutableStateOf(sample.seller.name) }
    var sellerAddress by remember { mutableStateOf(sample.seller.address) }
    var sellerGstin by remember { mutableStateOf(sample.seller.gstin) }
    var sellerState by remember { mutableStateOf(sample.seller.state) }
    var sellerPhone by remember { mutableStateOf(sample.seller.phone) }
    var sellerEmail by remember { mutableStateOf(sample.seller.email) }
    // Buyer
    var buyerName by remember { mutableStateOf(sample.buyer.name) }
    var buyerAddress by remember { mutableStateOf(sample.buyer.address) }
    var buyerGstin by remember { mutableStateOf(sample.buyer.gstin) }
    var buyerState by remember { mutableStateOf(sample.buyer.state) }
    var buyerPhone by remember { mutableStateOf(sample.buyer.phone) }
    var buyerEmail by remember { mutableStateOf(sample.buyer.email) }
    // Invoice details
    var invoiceNumber by remember { mutableStateOf(sample.invoiceNumber) }
    var invoiceDate by remember { mutableStateOf(sample.invoiceDate) }
    var dueDate by remember { mutableStateOf(sample.dueDate) }
    var placeOfSupply by remember { mutableStateOf(sample.placeOfSupply) }
    var title by remember { mutableStateOf(sample.title) }
    var reverseCharge by remember { mutableStateOf(sample.reverseCharge) }
    var amountPaid by remember { mutableStateOf("0") }
    var roundOff by remember { mutableStateOf(true) }
    var notes by remember { mutableStateOf(sample.notes) }
    var terms by remember { mutableStateOf(sample.terms) }

    val lines = remember {
        mutableStateListOf<GstLineForm>().apply {
            sample.lines.forEachIndexed { i, l ->
                add(GstLineForm(i.toLong(), l.description, l.hsn, InvoiceRenderer.fmtQty(l.qty), l.rate.toString(), InvoiceRenderer.fmtPct(l.gstPercent).removeSuffix("%"), l.discountPercent.toString(), l.unit))
            }
        }
    }
    var nextLineKey by remember { mutableStateOf(sample.lines.size.toLong()) }

    fun buildSpec(): Pair<InvoiceSpec?, String?> {
        if (sellerName.isBlank()) return null to "Enter the seller's name"
        if (buyerName.isBlank()) return null to "Enter the buyer's name"
        if (invoiceNumber.isBlank()) return null to "Enter an invoice number"
        if (lines.isEmpty()) return null to "Add at least one item line"
        val parsed = ArrayList<InvoiceLine>()
        for ((i, l) in lines.withIndex()) {
            if (l.description.isBlank()) return null to "Item ${i + 1}: enter a description"
            val qty = l.qty.trim().toDoubleOrNull() ?: return null to "Item ${i + 1}: quantity must be a number"
            if (qty <= 0.0) return null to "Item ${i + 1}: quantity must be greater than 0"
            val rate = l.rate.trim().toDoubleOrNull() ?: return null to "Item ${i + 1}: rate must be a number"
            if (rate < 0.0) return null to "Item ${i + 1}: rate cannot be negative"
            val gst = l.gstPercent.trim().ifBlank { "0" }.toDoubleOrNull() ?: return null to "Item ${i + 1}: GST % must be a number"
            if (gst !in 0.0..100.0) return null to "Item ${i + 1}: GST % must be between 0 and 100"
            val disc = l.discountPercent.trim().ifBlank { "0" }.toDoubleOrNull() ?: return null to "Item ${i + 1}: discount % must be a number"
            if (disc !in 0.0..100.0) return null to "Item ${i + 1}: discount % must be between 0 and 100"
            parsed.add(InvoiceLine(l.description.trim(), l.hsn.trim(), qty, rate, gst, disc, l.unit.trim().ifBlank { "pcs" }))
        }
        val paid = amountPaid.trim().ifBlank { "0" }.toDoubleOrNull() ?: return null to "Amount paid must be a number"
        val spec2 = InvoiceSpec(
            seller = InvoiceParty(sellerName.trim(), sellerAddress.trim(), sellerGstin.trim().uppercase(Locale.ROOT), sellerState.trim(), sellerPhone.trim(), sellerEmail.trim()),
            buyer = InvoiceParty(buyerName.trim(), buyerAddress.trim(), buyerGstin.trim().uppercase(Locale.ROOT), buyerState.trim(), buyerPhone.trim(), buyerEmail.trim()),
            lines = parsed,
            invoiceNumber = invoiceNumber.trim(),
            invoiceDate = invoiceDate.trim(),
            dueDate = dueDate.trim(),
            placeOfSupply = placeOfSupply.trim(),
            reverseCharge = reverseCharge,
            notes = notes.trim(),
            terms = terms.trim(),
            amountPaid = paid.coerceAtLeast(0.0),
            roundOff = roundOff,
            title = title.trim().ifBlank { "TAX INVOICE" },
        )
        return spec2 to null
    }

    val built = buildSpec()
    val previewTotals = built.first?.let { GstCalc.compute(it) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NoteCard("Fill in the seller, buyer and item details. CGST + SGST or IGST is chosen automatically by comparing the seller's state with the place of supply (or the buyer's state if left blank). Every calculation follows Indian GST invoice rules and the PDF is generated entirely on-device.")

        // ---------- Seller ----------
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Seller (your business)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                GField(sellerName, "Business name *", { sellerName = it; session.clearError() })
                GField(sellerAddress, "Address", { sellerAddress = it }, singleLine = false)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GField(sellerGstin, "GSTIN", { sellerGstin = it }, Modifier.weight(1f))
                    GField(sellerState, "State (e.g. 24-Gujarat)", { sellerState = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GField(sellerPhone, "Phone", { sellerPhone = it }, Modifier.weight(1f), number = true)
                    GField(sellerEmail, "Email", { sellerEmail = it }, Modifier.weight(1f))
                }
            }
        }

        // ---------- Buyer ----------
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Buyer (bill to)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                GField(buyerName, "Buyer name *", { buyerName = it; session.clearError() })
                GField(buyerAddress, "Address", { buyerAddress = it }, singleLine = false)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GField(buyerGstin, "GSTIN", { buyerGstin = it }, Modifier.weight(1f))
                    GField(buyerState, "State (e.g. 27-Maharashtra)", { buyerState = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GField(buyerPhone, "Phone", { buyerPhone = it }, Modifier.weight(1f), number = true)
                    GField(buyerEmail, "Email", { buyerEmail = it }, Modifier.weight(1f))
                }
            }
        }

        // ---------- Invoice details ----------
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Invoice details", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GField(invoiceNumber, "Invoice number *", { invoiceNumber = it }, Modifier.weight(1f))
                    GField(title, "Document title", { title = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GField(invoiceDate, "Invoice date", { invoiceDate = it }, Modifier.weight(1f))
                    GField(dueDate, "Due date", { dueDate = it }, Modifier.weight(1f))
                }
                GField(placeOfSupply, "Place of supply (e.g. 27-Maharashtra)", { placeOfSupply = it })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Reverse charge", style = MaterialTheme.typography.bodyMedium)
                        Text("Tick only if tax is payable under reverse charge", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = reverseCharge, onCheckedChange = { reverseCharge = it })
                }
            }
        }

        // ---------- Items ----------
        Text("Items / services", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        for ((i, line) in lines.withIndex()) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Item ${i + 1}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { if (lines.size > 1) { lines.removeAt(i); session.clearError() } }, enabled = lines.size > 1) {
                            Icon(TablerIcons.Trash, "Remove item ${i + 1}", modifier = Modifier.size(18.dp), tint = if (lines.size > 1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    GField(line.description, "Description of goods / services *", { lines[i] = line.copy(description = it); session.clearError() })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GField(line.hsn, "HSN / SAC", { lines[i] = line.copy(hsn = it) }, Modifier.weight(1f))
                        GField(line.unit, "Unit", { lines[i] = line.copy(unit = it) }, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GField(line.qty, "Qty", { lines[i] = line.copy(qty = it); session.clearError() }, Modifier.weight(1f), number = true)
                        GField(line.rate, "Rate (₹)", { lines[i] = line.copy(rate = it); session.clearError() }, Modifier.weight(1f), number = true)
                        GField(line.discountPercent, "Disc %", { lines[i] = line.copy(discountPercent = it); session.clearError() }, Modifier.weight(1f), number = true)
                    }
                    Text("GST rate", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (g in listOf("0", "5", "12", "18", "28")) {
                            FilterChip(
                                selected = line.gstPercent.trim() == g,
                                onClick = { lines[i] = line.copy(gstPercent = g); session.clearError() },
                                label = { Text("$g%") },
                            )
                        }
                    }
                }
            }
        }
        OutlinedButton(
            onClick = {
                val key = nextLineKey++
                lines.add(GstLineForm(key, "", "", "1", "0", "18", "0", "pcs"))
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(TablerIcons.Plus, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add another item")
        }

        // ---------- Payment / notes ----------
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Payment & notes", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GField(amountPaid, "Amount paid / advance (₹)", { amountPaid = it; session.clearError() }, Modifier.weight(1f), number = true)
                    Column {
                        Text("Round off total", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = roundOff, onCheckedChange = { roundOff = it })
                    }
                }
                GField(notes, "Notes on invoice", { notes = it }, singleLine = false)
                GField(terms, "Terms & conditions (one per line)", { terms = it }, singleLine = false)
            }
        }

        // ---------- Live totals preview ----------
        if (previewTotals != null) {
            val t = previewTotals
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Invoice preview", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (t.interState) "Inter-state supply → IGST" else "Intra-state supply → CGST + SGST",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Spacer(Modifier.height(2.dp))
                    GstPreviewRow("Taxable value", GstCalc.money(t.taxableTotal))
                    if (t.discountTotal > 0) GstPreviewRow("Discount", "-" + GstCalc.money(t.discountTotal))
                    if (t.interState) GstPreviewRow("IGST", GstCalc.money(t.igstTotal))
                    else {
                        GstPreviewRow("CGST", GstCalc.money(t.cgstTotal))
                        GstPreviewRow("SGST", GstCalc.money(t.sgstTotal))
                    }
                    if (t.roundOff != 0.0) GstPreviewRow("Round off", (if (t.roundOff < 0) "-" else "+") + GstCalc.money(abs(t.roundOff)))
                    GstPreviewRow("Grand total", GstCalc.money(t.grandTotal), bold = true)
                    if (t.amountPaid > 0) {
                        GstPreviewRow("Amount paid", GstCalc.money(t.amountPaid))
                        GstPreviewRow(if (t.balanceDue >= 0) "Balance due" else "Change / refund", GstCalc.money(abs(t.balanceDue)), bold = true)
                    }
                    Text(t.amountInWords, style = MaterialTheme.typography.labelSmall, lineHeight = 15.sp)
                    if (t.hsnSummary.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text("HSN summary (${t.hsnSummary.size})", style = MaterialTheme.typography.labelMedium)
                        for (h in t.hsnSummary) {
                            GstPreviewRow("HSN ${h.hsn} @ ${InvoiceRenderer.fmtPct(h.gstPercent)}", "Taxable ${GstCalc.money(h.taxable)}")
                        }
                    }
                }
            }
        } else {
            ErrorCard("Fix the highlighted issue to preview totals: ${built.second ?: "Check the form"}")
        }

        RunBlock(
            session = session,
            scope = scope,
            label = "Generate GST Invoice PDF",
            enabled = true,
            note = spec.note,
        ) { progress ->
            val (invoiceSpec, err) = buildSpec()
            if (invoiceSpec == null) throw IOException(err ?: "Check the invoice details")
            val t = GstCalc.compute(invoiceSpec)
            progress("Laying out tax invoice…", 0.3f)
            val fonts = FontAssets.load(context)
            val pdf = withContext(Dispatchers.Default) { InvoiceRenderer.render(invoiceSpec, fonts) }
            val info = ArrayList<String>()
            info.add("Tax type: ${if (t.interState) "Inter-state (IGST)" else "Intra-state (CGST + SGST)"}")
            info.add("Taxable value: ${GstCalc.money(t.taxableTotal)}")
            if (t.discountTotal > 0) info.add("Discount: ${GstCalc.money(t.discountTotal)}")
            if (t.interState) info.add("IGST: ${GstCalc.money(t.igstTotal)}")
            else info.add("CGST: ${GstCalc.money(t.cgstTotal)} · SGST: ${GstCalc.money(t.sgstTotal)}")
            if (t.roundOff != 0.0) info.add("Round off: ${if (t.roundOff < 0) "-" else "+"}${GstCalc.money(abs(t.roundOff))}")
            info.add("Grand total: ${GstCalc.money(t.grandTotal)}")
            if (t.amountPaid > 0) info.add("Paid: ${GstCalc.money(t.amountPaid)} · Balance: ${GstCalc.money(t.balanceDue)}")
            info.add("Amount in words: ${t.amountInWords}")
            if (t.hsnSummary.isNotEmpty()) {
                info.add("HSN summary:")
                for (h in t.hsnSummary) {
                    info.add("  HSN ${h.hsn} @ ${InvoiceRenderer.fmtPct(h.gstPercent)} · taxable ${GstCalc.money(h.taxable)}" + if (t.interState) " · IGST ${GstCalc.money(h.igst)}" else " · CGST ${GstCalc.money(h.cgst)} + SGST ${GstCalc.money(h.sgst)}")
                }
            }
            val safeNo = ToolFiles.sanitizeName(invoiceSpec.invoiceNumber, "INV")
            ToolResult(
                title = "GST Invoice Generator",
                summary = "Tax invoice ready · ${GstCalc.money(t.grandTotal)}",
                details = listOf(
                    "Invoice ${invoiceSpec.invoiceNumber} · ${invoiceSpec.lines.size} line(s)",
                    "Seller: ${invoiceSpec.seller.name}" + if (invoiceSpec.seller.gstin.isNotBlank()) " · GSTIN ${invoiceSpec.seller.gstin}" else "",
                    "Buyer: ${invoiceSpec.buyer.name}" + if (invoiceSpec.buyer.gstin.isNotBlank()) " · GSTIN ${invoiceSpec.buyer.gstin}" else "",
                ),
                infoLines = info,
                files = listOf(ToolExec.saveOut(context, "GST_Invoice_$safeNo.pdf", pdf)),
                note = spec.note,
            )
        }
    }
}

@Composable
private fun GstPreviewRow(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        Text(value, style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

/* ============================== POS Billing ============================== */

private data class CartItem(val product: PosProduct, val qty: Int)

@Composable
internal fun PosBillingPanel(spec: ToolSpec, session: ToolSession, scope: CoroutineScope) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("pos_store", Context.MODE_PRIVATE) }
    var storeName by remember { mutableStateOf(prefs.getString("name", "My Store") ?: "My Store") }
    var storeAddress by remember { mutableStateOf(prefs.getString("address", "") ?: "") }
    var gstin by remember { mutableStateOf(prefs.getString("gstin", "") ?: "") }
    var cashier by remember { mutableStateOf(prefs.getString("cashier", "Counter 1") ?: "Counter 1") }
    fun persist() {
        prefs.edit().putString("name", storeName).putString("address", storeAddress).putString("gstin", gstin).putString("cashier", cashier).apply()
    }

    var tab by remember { mutableStateOf(0) }
    var search by remember { mutableStateOf("") }
    val cart = remember { mutableStateListOf<CartItem>() }
    var customerName by remember { mutableStateOf("") }
    var customerPhone by remember { mutableStateOf("") }
    var payment by remember { mutableStateOf("Cash") }
    var interState by remember { mutableStateOf(false) }
    var amountPaidText by remember { mutableStateOf("") }

    val catalog = PosEngine.DEFAULT_CATALOG
    val query = search.trim()
    val filtered = remember(query) {
        if (query.isEmpty()) catalog
        else catalog.filter { it.name.contains(query, ignoreCase = true) || it.barcode.contains(query) || it.hsn.contains(query) }
    }
    fun addProduct(p: PosProduct) {
        val i = cart.indexOfFirst { it.product.id == p.id }
        if (i >= 0) cart[i] = cart[i].copy(qty = cart[i].qty + 1) else cart.add(CartItem(p, 1))
        session.clearError()
    }
    fun changeQty(id: String, delta: Int) {
        val i = cart.indexOfFirst { it.product.id == id }
        if (i < 0) return
        val q = cart[i].qty + delta
        if (q <= 0) cart.removeAt(i) else cart[i] = cart[i].copy(qty = q)
        session.clearError()
    }
    val cartLines = cart.map { PosCartLine(it.product.id, it.product.name, it.product.price, it.product.gstPercent, it.qty, it.product.hsn, it.product.unit) }
    val totals = if (cartLines.isEmpty()) null else PosEngine.totals(cartLines, interState, true)
    val totalQty = cart.sumOf { it.qty }

    LaunchedEffect(session.result) {
        if (session.result != null) tab = 2
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("1 · Items" + if (totalQty > 0) " ($totalQty)" else "") })
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("2 · Customer & pay") })
            FilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("3 · Receipt") })
        }

        when (tab) {
            /* ---------------- Tab 0: catalog ---------------- */
            0 -> {
                Column(Modifier.fillMaxSize()) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search items by name, HSN or barcode…", style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                    if (filtered.isEmpty()) {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("No item matches “$query”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(148.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        gridItems(filtered, key = { it.id }) { p ->
                            val inCart = cart.firstOrNull { it.product.id == p.id }?.qty ?: 0
                            Surface(
                                onClick = { addProduct(p) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (inCart > 0) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().height(88.dp),
                            ) {
                                Column(Modifier.padding(10.dp).fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                    Text(p.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Text(GstCalc.money(p.price), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                        if (inCart > 0) BadgeChip("$inCart")
                                        else Text("GST ${InvoiceRenderer.fmtPct(p.gstPercent)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("$totalQty item(s) in cart", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(if (totals != null) GstCalc.money(totals.grandTotal) + " incl. GST" else "₹0.00", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            }
                            Button(onClick = { tab = 1 }, enabled = cart.isNotEmpty(), shape = RoundedCornerShape(13.dp)) {
                                Text("Next: Customer")
                            }
                        }
                    }
                }
            }

            /* ---------------- Tab 1: cart + customer + pay ---------------- */
            1 -> {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (cart.isEmpty()) {
                        NoteCard("Your cart is empty. Go back to “Items” and tap products to add them.")
                        OutlinedButton(onClick = { tab = 0 }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) { Text("Back to items") }
                    } else {
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(vertical = 4.dp)) {
                                for (c in cart.toList()) {
                                    val lineTotal = c.product.price * c.qty * (1.0 + c.product.gstPercent / 100.0)
                                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(c.product.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${GstCalc.money(c.product.price)} · GST ${InvoiceRenderer.fmtPct(c.product.gstPercent)} · ${GstCalc.money(lineTotal)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(onClick = { changeQty(c.product.id, -1) }, modifier = Modifier.size(34.dp)) {
                                            Icon(TablerIcons.Minus, "Decrease ${c.product.name}", modifier = Modifier.size(16.dp))
                                        }
                                        Text("${c.qty}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 22.dp), textAlign = TextAlign.Center)
                                        IconButton(onClick = { changeQty(c.product.id, 1) }, modifier = Modifier.size(34.dp)) {
                                            Icon(TablerIcons.Plus, "Increase ${c.product.name}", modifier = Modifier.size(16.dp))
                                        }
                                        IconButton(onClick = { changeQty(c.product.id, -c.qty) }, modifier = Modifier.size(34.dp)) {
                                            Icon(TablerIcons.Trash, "Remove ${c.product.name}", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                        if (totals != null) {
                            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    GstPreviewRow("Taxable value", GstCalc.money(totals.taxableTotal))
                                    if (totals.interState) GstPreviewRow("IGST", GstCalc.money(totals.igstTotal))
                                    else {
                                        GstPreviewRow("CGST", GstCalc.money(totals.cgstTotal))
                                        GstPreviewRow("SGST", GstCalc.money(totals.sgstTotal))
                                    }
                                    if (totals.roundOff != 0.0) GstPreviewRow("Round off", (if (totals.roundOff < 0) "-" else "+") + GstCalc.money(abs(totals.roundOff)))
                                    GstPreviewRow("Grand total", GstCalc.money(totals.grandTotal), bold = true)
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(Modifier.weight(1f)) {
                                            Text("Inter-state sale (IGST)", style = MaterialTheme.typography.bodySmall)
                                            Text("Off = CGST + SGST", style = MaterialTheme.typography.labelSmall)
                                        }
                                        Switch(checked = interState, onCheckedChange = { interState = it })
                                    }
                                }
                            }
                        }
                    }

                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Customer & payment", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GField(customerName, "Customer name (optional)", { customerName = it }, Modifier.weight(1f))
                                GField(customerPhone, "Mobile (optional)", { customerPhone = it }, Modifier.weight(1f), number = true)
                            }
                            Text("Payment mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (m in listOf("Cash", "UPI", "Card")) {
                                    FilterChip(selected = payment == m, onClick = { payment = m }, label = { Text(m) })
                                }
                            }
                            GField(amountPaidText, "Cash received (optional — shows change)", { amountPaidText = it; session.clearError() }, number = true)
                            GField(cashier, "Cashier name", { cashier = it; persist() })
                        }
                    }

                    RunBlock(
                        session = session,
                        scope = scope,
                        label = if (totals != null) "Generate receipt · ${GstCalc.money(totals.grandTotal)}" else "Generate receipt",
                        enabled = cartLines.isNotEmpty(),
                        note = spec.note,
                    ) { progress ->
                        val lines = cartLines.toList()
                        if (lines.isEmpty()) throw IOException("Add at least one item to the cart")
                        val paid = amountPaidText.trim().takeIf { it.isNotEmpty() }?.let {
                            it.toDoubleOrNull() ?: throw IOException("Cash received must be a number")
                        }
                        val now = Date()
                        val inv = "POS-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
                        val dateText = SimpleDateFormat("dd-MMM-yyyy HH:mm", Locale.US).format(now)
                        val t = PosEngine.totals(lines, interState, true)
                        val fonts = FontAssets.load(context)
                        persist()
                        progress("Building receipt…", 0.4f)
                        val pdf = withContext(Dispatchers.Default) {
                            PosEngine.receiptPdf(
                                storeName = storeName.trim().ifBlank { "My Store" },
                                storeAddress = storeAddress.trim(),
                                gstin = gstin.trim().uppercase(Locale.ROOT),
                                invoiceNo = inv,
                                dateText = dateText,
                                lines = lines,
                                interState = interState,
                                paymentMode = payment,
                                amountPaid = paid?.takeIf { it > 0 },
                                cashier = cashier.trim(),
                                customerName = customerName.trim(),
                                customerPhone = customerPhone.trim(),
                                fonts = fonts,
                                widthMm = 80f,
                            )
                        }
                        val info = ArrayList<String>()
                        info.add("Taxable: ${GstCalc.money(t.taxableTotal)}")
                        if (t.interState) info.add("IGST: ${GstCalc.money(t.igstTotal)}")
                        else info.add("CGST: ${GstCalc.money(t.cgstTotal)} · SGST: ${GstCalc.money(t.sgstTotal)}")
                        info.add("Grand total: ${GstCalc.money(t.grandTotal)} · ${payment}${paid?.let { " · Received ${GstCalc.money(it)}" } ?: ""}")
                        if (paid != null) {
                            val change = paid - t.grandTotal
                            info.add(if (change >= 0.005) "Change to return: ${GstCalc.money(change)}" else if (change < -0.005) "Still due: ${GstCalc.money(-change)}" else "Exact payment")
                        }
                        info.add(t.amountInWords)
                        ToolResult(
                            title = "POS Billing",
                            summary = "Receipt $inv · ${GstCalc.money(t.grandTotal)}",
                            details = listOf(
                                "${lines.sumOf { it.qty }} item(s), ${lines.size} product line(s)",
                                "80 mm thermal-style receipt PDF (${payment})",
                                if (interState) "Inter-state: IGST" else "Intra-state: CGST + SGST",
                            ),
                            infoLines = info,
                            files = listOf(ToolExec.saveOut(context, "receipt_$inv.pdf", pdf)),
                            note = spec.note,
                        )
                    }
                    session.error?.let { ErrorCard(it) }
                }
            }

            /* ---------------- Tab 2: receipt ---------------- */
            else -> {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ProgressCard(session)
                    val res = session.result
                    if (res != null) {
                        ResultCard(res) { f -> shareResultFile(context, f) }
                        Button(
                            onClick = {
                                cart.clear()
                                customerName = ""
                                customerPhone = ""
                                amountPaidText = ""
                                payment = "Cash"
                                session.reset()
                                tab = 0
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) { Text("Start new sale") }
                    } else {
                        session.error?.let { ErrorCard(it) }
                        NoteCard("No receipt yet. Add items and tap “Generate receipt” on the previous step.")
                        OutlinedButton(onClick = { tab = if (cart.isEmpty()) 0 else 1 }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(if (cart.isEmpty()) "Go to items" else "Back to cart")
                        }
                    }
                }
            }
        }
    }
}

/* ============================== Share over Wi-Fi (P2P) ============================== */

@Composable
internal fun P2pSharePanel(spec: ToolSpec, initialPicked: PickedInput? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shared = remember { mutableStateListOf<ResultFile>() }
    var server by remember { mutableStateOf<P2pShareServer?>(null) }
    var starting by remember { mutableStateOf(false) }
    var busyAdding by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { server?.close() }
    }

    fun addFiles(picks: List<PickedInput>) {
        if (picks.isEmpty() || busyAdding) return
        busyAdding = true
        error = null
        scope.launch {
            try {
                for (p in picks) {
                    val original = p.name
                    val bytes = withContext(Dispatchers.IO) { ToolFiles.readUri(context, p.uri) }
                    var name = original
                    var n = 2
                    while (shared.any { it.name == name }) {
                        val dot = original.lastIndexOf('.')
                        name = if (dot > 0) original.substring(0, dot) + "_$n" + original.substring(dot) else original + "_$n"
                        n++
                    }
                    shared.add(withContext(Dispatchers.IO) { ToolExec.saveShared(context, name, bytes) })
                }
            } catch (t: Throwable) {
                error = ToolExec.friendlyError(t)
            } finally {
                busyAdding = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        addFiles(uris.map { PickedInput(it, ToolFiles.displayName(context, it)) })
    }
    LaunchedEffect(initialPicked) {
        if (initialPicked != null && shared.isEmpty()) addFiles(listOf(initialPicked))
    }

    fun startSharing() {
        if (shared.isEmpty() || starting || server != null) return
        starting = true
        error = null
        val list = shared.map { SharedFile(it.name, it.file) }
        scope.launch {
            try {
                server = withContext(Dispatchers.IO) { P2pShareServer(list).start() }
            } catch (t: Throwable) {
                error = "Could not start sharing: ${ToolExec.friendlyError(t)}"
            } finally {
                starting = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val srv = server
        if (srv == null) {
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(TablerIcons.Wifi, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text("Share files without mobile data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "Pick any files (PDFs, images, documents…). FreePdfTool starts a tiny web server on this phone and shows a link + QR code. Any phone, tablet or computer on the same Wi-Fi/hotspot can open the link and download the files directly — nothing goes through the internet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 21.sp,
                    )
                }
            }
            if (shared.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        for ((i, f) in shared.withIndex()) {
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(24.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(formatBytes(f.file.length()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { shared.removeAt(i); error = null }, enabled = !starting) {
                                    Icon(TablerIcons.X, "Remove ${f.name}", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            FilledTonalButton(
                onClick = {
                    runCatching { picker.launch(arrayOf("*/*")) }
                        .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
                },
                enabled = !busyAdding && !starting,
                shape = RoundedCornerShape(13.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                if (busyAdding) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Copying files into share cache…")
                } else {
                    Icon(TablerIcons.Folder, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (shared.isEmpty()) "Choose files to share" else "Add more files")
                }
            }
            Button(
                onClick = { startSharing() },
                enabled = shared.isNotEmpty() && !starting && !busyAdding,
                shape = RoundedCornerShape(13.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                if (starting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Starting server…")
                } else {
                    Icon(TablerIcons.Share, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Start sharing ${shared.size} file(s)")
                }
            }
            error?.let { ErrorCard(it) }
            NoteCard("Tips: connect both devices to the same Wi-Fi network or one phone's hotspot. Close this panel (or tap Stop sharing) when you are done — the server stops immediately. Some guest / office Wi-Fi networks block device-to-device traffic.")
            if (!spec.note.isNullOrBlank()) NoteCard(spec.note!!)
        } else {
            val url = srv.shareUrl
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Scan to download", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val qr = remember(url) { AndroidPdf.qrBitmap(url, 720) }
                    if (qr != null) {
                        Image(bitmap = qr.asImageBitmap(), contentDescription = "QR code for the share link", contentScale = ContentScale.Fit, modifier = Modifier.size(210.dp))
                    } else {
                        Icon(TablerIcons.Qrcode, null, modifier = Modifier.size(120.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SelectionContainer {
                        Text(url, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface)
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("FreePdfTool share link", url))
                            Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(TablerIcons.Copy, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy link")
                    }
                }
            }
            if (!srv.reachable) {
                ErrorCard("No Wi-Fi / hotspot connection detected. Connect this phone to the same Wi-Fi network as the other device (or turn on a hotspot) — the link above currently points to this phone only (127.0.0.1).")
            } else {
                NoteCard("Connected on ${srv.host}:${srv.port}. On any device on the same Wi-Fi, scan the QR or type the link in a browser to preview and download the files. The link contains a random access token, so keep it private.")
            }
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    for (f in shared) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(TablerIcons.Folder, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(f.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(formatBytes(f.file.length()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Button(
                onClick = { srv.close(); server = null },
                shape = RoundedCornerShape(13.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Icon(TablerIcons.WifiOff, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Stop sharing")
            }
            Text(
                "Serving ${shared.size} file(s) from a local HTTP server on port ${srv.port}. Closing this screen also stops sharing.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/* ============================== Collaborative Whiteboard (LAN live) ============================== */

private val BOARD_COLORS = listOf(
    0xFF1E88E5.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(),
    0xFFFB8C00.toInt(), 0xFF8E24AA.toInt(), 0xFF212121.toInt(),
)

@Composable
internal fun WhiteboardPanel(spec: ToolSpec) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf<WhiteboardServer?>(null) }
    var startError by remember { mutableStateOf<String?>(null) }
    var strokes by remember { mutableStateOf(emptyList<WbStroke>()) }
    var online by remember { mutableStateOf(true) }
    var localColor by remember { mutableStateOf(BOARD_COLORS[0]) }
    var widthRel by remember { mutableStateOf(0.006f) }
    var author by remember { mutableStateOf("Guest") }
    val localPoints = remember { mutableStateListOf<Float>() }

    LaunchedEffect(Unit) {
        try {
            server = withContext(Dispatchers.IO) { WhiteboardServer().start() }
        } catch (t: Throwable) {
            startError = "Could not start the whiteboard server: ${t.message ?: t.javaClass.simpleName}"
        }
    }
    DisposableEffect(Unit) {
        onDispose { server?.close() }
    }
    val shareUrl = server?.shareUrl

    LaunchedEffect(shareUrl) {
        val url = shareUrl ?: return@LaunchedEffect
        var since = 0
        var lastClear = 0
        while (true) {
            delay(700)
            try {
                val st = withContext(Dispatchers.IO) { WhiteboardClient.fetchState(url, since, 3000) }
                if (st.clearVersion != lastClear) {
                    lastClear = st.clearVersion
                    strokes = strokes.filter { it.id > st.clearVersion || st.strokes.any { n -> n.id == it.id } }
                }
                if (st.reset) {
                    strokes = st.strokes.ifEmpty { emptyList() }
                    since = maxOf(since, st.clearVersion)
                } else if (st.strokes.isNotEmpty()) {
                    val known = strokes.map { it.id }.toSet()
                    strokes = strokes + st.strokes.filter { it.id !in known }
                }
                val maxId = st.strokes.maxOfOrNull { it.id } ?: 0
                if (maxId > since) since = maxId
                online = true
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                online = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (startError != null) {
            ErrorCard(startError!!)
            return@Column
        }
        if (shareUrl == null) {
            Row(Modifier.fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Text("Starting whiteboard server…", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }
        val srv = server
        // Share strip: QR + link
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val qr = remember(shareUrl) { AndroidPdf.qrBitmap(shareUrl, 480) }
                if (qr != null) {
                    Image(bitmap = qr.asImageBitmap(), contentDescription = "Whiteboard QR code", modifier = Modifier.size(84.dp).clip(RoundedCornerShape(8.dp)))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(if (online) TablerIcons.Wifi else TablerIcons.WifiOff, null, modifier = Modifier.size(15.dp), tint = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        Text("Live whiteboard · scan to join", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    SelectionContainer {
                        Text(shareUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("FreePdfTool whiteboard link", shareUrl))
                                Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        ) { Text("Copy link", style = MaterialTheme.typography.labelMedium) }
                        if (srv != null && !srv.reachable) {
                            Text("· No Wi-Fi detected (local only)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.align(Alignment.CenterVertically))
                        }
                    }
                }
            }
        }

        // Toolbar: colours, width, name
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in BOARD_COLORS) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(c))
                        .border(width = if (localColor == c) 3.dp else 1.dp, color = if (localColor == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape = CircleShape)
                        .clickable { localColor = c },
                )
            }
            Spacer(Modifier.width(4.dp))
            for ((label, w) in listOf("Thin" to 0.003f, "Medium" to 0.006f, "Thick" to 0.012f)) {
                FilterChip(selected = widthRel == w, onClick = { widthRel = w }, label = { Text(label, style = MaterialTheme.typography.labelSmall) })
            }
            OutlinedTextField(
                value = author,
                onValueChange = { if (it.length <= 18) author = it },
                label = { Text("Your name", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                modifier = Modifier.width(120.dp),
                textStyle = MaterialTheme.typography.bodySmall,
                shape = RoundedCornerShape(10.dp),
            )
        }

        // Canvas
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                .pointerInput(shareUrl, localColor, widthRel, author) {
                    val url = shareUrl ?: return@pointerInput
                    fun norm(offset: Offset, w: Int, h: Int): Pair<Float, Float> =
                        (offset.x / w.coerceAtLeast(1)).coerceIn(0f, 1f) to (offset.y / h.coerceAtLeast(1)).coerceIn(0f, 1f)

                    fun post(points: List<Float>) {
                        if (points.size < 4) return
                        val pts = points.take(4000)
                        scope.launch {
                            val added = runCatching {
                                withContext(Dispatchers.IO) { WhiteboardClient.postStroke(url, localColor, widthRel, author.ifBlank { "Guest" }, pts) }
                            }.getOrNull()
                            if (added != null && strokes.none { it.id == added.id }) {
                                strokes = strokes + added
                                val maxId = strokes.maxOfOrNull { it.id } ?: 0
                                // The poller advances its own cursor; dedupe by id there.
                                if (maxId == added.id) online = true
                            } else if (added == null) {
                                online = false
                            }
                        }
                    }

                    detectDragGestures(
                        onDragStart = { offset ->
                            localPoints.clear()
                            val (x, y) = norm(offset, size.width, size.height)
                            localPoints.add(x); localPoints.add(y)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            if (localPoints.size < 4000) {
                                val (x, y) = norm(change.position, size.width, size.height)
                                localPoints.add(x); localPoints.add(y)
                            }
                        },
                        onDragEnd = {
                            val pts = localPoints.toList()
                            localPoints.clear()
                            post(pts)
                        },
                        onDragCancel = { localPoints.clear() },
                    )
                },
        ) {
            fun drawOne(colorArgb: Int, width: Float, pts: List<Float>) {
                if (pts.size < 4) return
                val w = size.width
                val h = size.height
                val path = Path()
                path.moveTo(pts[0] * w, pts[1] * h)
                var i = 2
                while (i + 1 < pts.size) {
                    path.lineTo(pts[i] * w, pts[i + 1] * h)
                    i += 2
                }
                val sw = (width * minOf(w, h)).coerceAtLeast(1.5f)
                drawPath(path, color = Color(colorArgb), style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
                // Round cap handles the start; draw the first point explicitly for very short strokes.
                drawCircle(color = Color(colorArgb), radius = sw / 2f, center = Offset(pts[0] * w, pts[1] * h))
            }
            for (s in strokes) drawOne(s.color, s.width, s.points)
            val preview = localPoints.toList()
            if (preview.size >= 4) drawOne(localColor, widthRel, preview)
        }

        // Bottom bar
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                (if (online) "● Live" else "● Reconnecting…") + " · ${strokes.size} stroke(s) · draw with your finger",
                style = MaterialTheme.typography.labelSmall,
                color = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
                maxLines = 2,
            )
            TextButton(
                onClick = {
                    strokes = emptyList()
                    localPoints.clear()
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { WhiteboardClient.clear(shareUrl) } }
                            .onFailure { online = false }
                    }
                },
            ) {
                Icon(TablerIcons.Eraser, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear board")
            }
        }
    }
}
