package CHAURE.FreePdfTool.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.ArrowLeft
import compose.icons.tablericons.ChevronLeft
import compose.icons.tablericons.ChevronRight
import compose.icons.tablericons.CircleCheck
import compose.icons.tablericons.FileText
import compose.icons.tablericons.InfoCircle
import compose.icons.tablericons.LayoutGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import CHAURE.FreePdfTool.PdfDocumentViewModel
import CHAURE.FreePdfTool.PdfUiState
import CHAURE.FreePdfTool.tools.PickedInput
import CHAURE.FreePdfTool.tools.ResultFile
import java.io.File

/**
 * In-document Tools Studio: a three-line-menu destination that keeps the open
 * PDF visible while the user picks any tool. The open PDF is attached as the
 * input automatically (when the tool accepts a PDF) and generated PDF results
 * are previewed right in the viewer, before/after, without leaving the page.
 */
@Composable
fun InPdfToolStudio(
    viewModel: PdfDocumentViewModel,
    state: PdfUiState,
    initialToolId: String? = null,
    onClose: () -> Unit,
    onOpenDirectEdit: () -> Unit,
    onApplyPdf: (ResultFile) -> Unit,
) {
    val context = LocalContext.current
    var activeId by remember(initialToolId) {
        mutableStateOf(initialToolId?.takeIf { ToolsCatalog.find(it) != null })
    }
    var currentPdf by remember { mutableStateOf<PickedInput?>(null) }
    var sourceReady by remember { mutableStateOf(false) }
    var sourceError by remember { mutableStateOf<String?>(null) }

    // Snapshot the live in-memory document (including Direct Edit changes)
    // and hand it to tools as a private file:// picked input.
    LaunchedEffect(state.documentToken) {
        sourceReady = false
        sourceError = null
        currentPdf = null
        val bytes = viewModel.snapshotBytes()
        if (bytes != null && bytes.isNotEmpty()) {
            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "studio").apply { mkdirs() }
                    val file = File(dir, "current-working.pdf")
                    file.writeBytes(bytes)
                    PickedInput(Uri.fromFile(file), state.fileName.ifBlank { "document.pdf" })
                }.getOrNull()
            }
            if (prepared != null) {
                currentPdf = prepared
            } else {
                sourceError = "Could not prepare the open PDF for tools."
            }
        } else {
            sourceError = "Could not prepare the open PDF for tools."
        }
        sourceReady = true
    }

    val activeSpec = activeId?.let { ToolsCatalog.find(it) }
    val session = remember(activeSpec?.id) {
        activeSpec?.let { ToolSession(context) }
    }
    DisposableEffect(session) {
        onDispose { session?.cancel() }
    }

    val previewFile = remember(session?.result) {
        session?.result?.files?.firstOrNull { it.mime == "application/pdf" && it.file.exists() }
    }

    fun back() {
        if (activeId != null) {
            activeId = null
        } else {
            onClose()
        }
    }

    BackHandler(enabled = true) { back() }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            StudioTopBar(
                activeSpec = activeSpec,
                fileName = state.fileName,
                sourceReady = sourceReady,
                onBack = { back() },
            )
            BoxWithConstraints(modifier = Modifier.fillMaxSize().weight(1f)) {
                val wide = maxWidth >= 700.dp || maxWidth > maxHeight * 1.15f
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        StudioPreviewPane(
                            state = state,
                            resultFile = previewFile,
                            hasResult = session?.result != null,
                            modifier = Modifier.weight(0.46f).fillMaxHeight(),
                        )
                        Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)))
                        StudioPanelArea(
                            activeSpec = activeSpec,
                            currentPdf = currentPdf,
                            sourceReady = sourceReady,
                            sourceError = sourceError,
                            session = session,
                            onSelectTool = { activeId = it.id },
                            onBackToTools = { activeId = null },
                            onOpenDirectEdit = onOpenDirectEdit,
                            onApplyResult = onApplyPdf,
                            modifier = Modifier.weight(0.54f).fillMaxHeight(),
                        )
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        StudioPreviewPane(
                            state = state,
                            resultFile = previewFile,
                            hasResult = session?.result != null,
                            modifier = Modifier.fillMaxWidth().weight(0.36f),
                        )
                        Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)))
                        StudioPanelArea(
                            activeSpec = activeSpec,
                            currentPdf = currentPdf,
                            sourceReady = sourceReady,
                            sourceError = sourceError,
                            session = session,
                            onSelectTool = { activeId = it.id },
                            onBackToTools = { activeId = null },
                            onOpenDirectEdit = onOpenDirectEdit,
                            onApplyResult = onApplyPdf,
                            modifier = Modifier.fillMaxWidth().weight(0.64f),
                        )
                    }
                }
            }
        }
    }
}

/* ============================== top bar ============================== */

@Composable
private fun StudioTopBar(
    activeSpec: ToolSpec?,
    fileName: String,
    sourceReady: Boolean,
    onBack: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        shadowElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .height(58.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(42.dp)) {
                Icon(TablerIcons.ArrowLeft, "Back", modifier = Modifier.size(22.dp))
            }
            if (activeSpec != null) {
                val accent = if (activeSpec.unavailable) MaterialTheme.colorScheme.outline else groupAccent(activeSpec.group)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.68f)))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(activeSpec.icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        activeSpec.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (sourceReady) "On ${fileName.ifBlank { "open PDF" }}" else "Preparing open PDF…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                BrandBadge(size = 36.dp)
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "PDF Tools Studio",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.2).sp,
                        maxLines = 1,
                    )
                    Text(
                        "${ToolsCatalog.count()} tools · ${fileName.ifBlank { "open PDF" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.13f),
                contentColor = MaterialTheme.colorScheme.primary,
            ) {
                Text(
                    "OFFLINE",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, letterSpacing = 0.6.sp),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
        }
    }
}

/* ============================== preview pane ============================== */

@Composable
private fun StudioPreviewPane(
    state: PdfUiState,
    resultFile: ResultFile?,
    hasResult: Boolean,
    modifier: Modifier = Modifier,
) {
    var showResult by remember(resultFile) { mutableStateOf(resultFile != null) }
    val showingResult = resultFile != null && showResult

    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (showingResult) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
                )
                Text(
                    when {
                        showingResult -> "Result preview · ${resultFile!!.name}"
                        resultFile != null -> "Open PDF · ${state.fileName}"
                        else -> "Open PDF · ${state.fileName}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (resultFile != null) {
                    PreviewToggle("Before", selected = !showingResult) { showResult = false }
                    PreviewToggle("Result", selected = showingResult) { showResult = true }
                } else if (hasResult) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.13f),
                        contentColor = MaterialTheme.colorScheme.primary,
                    ) {
                        Text(
                            "Result ready below",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                } else {
                    Text(
                        "page ${state.pageIndex + 1} / ${state.pageCount.coerceAtLeast(1)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f))
                    .border(1.dp, premiumBorderColor().copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (showingResult) {
                    PdfFilePreview(resultFile!!.file, modifier = Modifier.fillMaxSize())
                } else {
                    val bmp = state.bitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "Open PDF page ${state.pageIndex + 1}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewToggle(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun PdfFilePreview(file: File, modifier: Modifier = Modifier) {
    var pageCount by remember(file.path) { mutableStateOf(0) }
    var page by remember(file.path) { mutableStateOf(0) }
    var bitmap by remember(file.path) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(file.path) { mutableStateOf(true) }
    var failed by remember(file.path) { mutableStateOf(false) }

    LaunchedEffect(pageCount, page) {
        if (pageCount > 0 && page >= pageCount) page = 0
    }

    LaunchedEffect(file.path, file.length(), file.lastModified(), page) {
        loading = true
        failed = false
        val rendered = withContext(Dispatchers.IO) {
            runCatching { renderPreviewPage(file, page) }.getOrNull()
        }
        if (rendered != null) {
            pageCount = rendered.first
            bitmap = rendered.second.asImageBitmap()
        } else {
            failed = true
            bitmap = null
        }
        loading = false
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "Result PDF page ${page + 1}",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (failed) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Icon(
                    TablerIcons.InfoCircle,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    "This PDF can't be previewed (it may be password-protected). The generated file is still ready below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (loading && !failed) {
            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
        }
        if (pageCount > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.58f))
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { if (page > 0) page-- },
                    enabled = page > 0,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        TablerIcons.ChevronLeft,
                        "Previous result page",
                        tint = if (page > 0) Color.White else Color.White.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    "${page + 1} / $pageCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(
                    onClick = { if (page < pageCount - 1) page++ },
                    enabled = page < pageCount - 1,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        TablerIcons.ChevronRight,
                        "Next result page",
                        tint = if (page < pageCount - 1) Color.White else Color.White.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

// Renders one page of a generated PDF. PdfRenderer is happy on the cache file
// produced by the tool runner, and keeping this off the main thread avoids
// jank while a big page is rasterised.
private fun renderPreviewPage(file: File, pageIndex: Int): Pair<Int, Bitmap> {
    val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    try {
        PdfRenderer(pfd).use { renderer ->
            val count = renderer.pageCount
            if (count <= 0) throw java.io.IOException("Empty PDF")
            val idx = pageIndex.coerceIn(0, count - 1)
            renderer.openPage(idx).use { p ->
                val targetWidth = 1400f
                val scale = (targetWidth / p.width.coerceAtLeast(1)).coerceIn(1.5f, 4.0f)
                val w = (p.width * scale).toInt().coerceAtLeast(1)
                val h = (p.height * scale).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return count to bmp
            }
        }
    } finally {
        pfd.close()
    }
}

/* ============================== tool panel area ============================== */

@Composable
private fun StudioPanelArea(
    activeSpec: ToolSpec?,
    currentPdf: PickedInput?,
    sourceReady: Boolean,
    sourceError: String?,
    session: ToolSession?,
    onSelectTool: (ToolSpec) -> Unit,
    onBackToTools: () -> Unit,
    onOpenDirectEdit: () -> Unit,
    onApplyResult: (ResultFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
        when {
            !sourceReady -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        Text(
                            "Preparing the open PDF for tools…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            activeSpec == null -> {
                StudioToolBrowser(
                    currentPdf = currentPdf,
                    sourceError = sourceError,
                    onOpenTool = onSelectTool,
                )
            }
            session == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Tool unavailable", style = MaterialTheme.typography.bodyMedium)
                }
            }
            else -> {
                val scope = rememberCoroutineScope()
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            onClick = onBackToTools,
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(TablerIcons.LayoutGrid, null, modifier = Modifier.size(13.dp))
                                Text("All tools", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            toolContextLabel(activeSpec),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // A freshly password-protected PDF cannot become the open
                    // working document without its password, so it is Save /
                    // Share only. Every other generated PDF can be opened and
                    // edited further in the viewer.
                    val canApply = activeSpec.id != "protect-pdf"
                    val pdfResult = if (canApply) {
                        session.result?.files?.firstOrNull { it.mime == "application/pdf" && it.file.exists() }
                    } else {
                        null
                    }
                    if (pdfResult != null) {
                        StudioResultStrip(
                            result = pdfResult,
                            onApply = { onApplyResult(pdfResult) },
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        )
                    }
                    CompositionLocalProvider(
                        LocalStudioActions provides StudioActions(
                            onApplyPdf = if (canApply) onApplyResult else null,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().weight(1f)) {
                            ToolPanelBody(
                                spec = activeSpec,
                                session = session,
                                scope = scope,
                                hasDocument = true,
                                onEditText = onOpenDirectEdit,
                                onBack = onBackToTools,
                                initialPdf = currentPdf,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioResultStrip(
    result: ResultFile,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 11.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(TablerIcons.CircleCheck, null, modifier = Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Result preview updated",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    result.name,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = onApply,
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Text(
                    "Use as open PDF",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                )
            }
        }
    }
}

private fun toolContextLabel(spec: ToolSpec): String = when {
    spec.unavailable -> "Not available offline"
    spec.id == "edit-text" -> "Opens Direct Edit on the open PDF"
    spec.id == "scan-pdf" -> "New PDF from camera or photos"
    toolUsesOpenPdf(spec) -> "Uses the open PDF automatically"
    else -> "Creates a new PDF — open PDF stays untouched"
}

// Tools that can consume the currently open PDF as their input. Everything
// else creates a new PDF (from images, Office files, forms, whiteboard, …).
internal fun toolUsesOpenPdf(spec: ToolSpec): Boolean {
    if (spec.unavailable) return false
    if (spec.id in setOf("edit-text", "summarize", "chat-pdf", "compare-pdf", "p2p-share", "merge-pdf", "organize-pdf")) {
        return true
    }
    return spec.slots.any { it.key == "file" && it.mime.contains("application/pdf") }
}

/* ============================== in-studio tool browser ============================== */

@Composable
private fun StudioToolBrowser(
    currentPdf: PickedInput?,
    sourceError: String?,
    onOpenTool: (ToolSpec) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedGroup by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val columns = 2
    val filtered = remember(query, selectedGroup) {
        filterTools(query, selectedGroup.ifEmpty { null })
    }

    Column(modifier.fillMaxSize()) {
        Surface(
            shape = RoundedCornerShape(13.dp),
            color = premiumCardColor(),
            border = BorderStroke(1.dp, premiumBorderColor()),
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        TablerIcons.FileText,
                        null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "USING THE OPEN PDF",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.7.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        currentPdf?.name ?: "Open PDF could not be attached",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    TablerIcons.CircleCheck,
                    null,
                    tint = if (currentPdf != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        PremiumSearchField(
            query = query,
            onQueryChange = { query = it },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 9.dp, bottom = 7.dp),
            placeholder = "Search ${ToolsCatalog.count()} tools — compress, OCR, GST, chat…",
        )
        CategoryPillRow(
            selected = selectedGroup.ifEmpty { null },
            onSelect = { group ->
                selectedGroup = group.orEmpty()
                scope.launch { listState.scrollToItem(0) }
            },
            modifier = Modifier.padding(bottom = 7.dp),
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (currentPdf == null) {
                item(key = "source-warning") {
                    ErrorCard(
                        sourceError
                            ?: "The open PDF could not be attached. Tools that need a PDF will ask you to choose one.",
                    )
                }
            }
            if (filtered.isEmpty()) {
                item(key = "empty") {
                    EmptyToolsState(
                        query = query,
                        selectedGroup = selectedGroup,
                        onReset = { query = ""; selectedGroup = "" },
                    )
                }
            } else {
                if (query.isNotBlank()) {
                    item(key = "count") {
                        Text(
                            "${filtered.size} tool${if (filtered.size == 1) "" else "s"} found",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                for ((group, sub) in ToolsCatalog.groups) {
                    val tools = filtered.filter { it.group == group }
                    if (tools.isEmpty()) continue
                    item(key = "h:$group") {
                        ToolSectionHeader(
                            group = group,
                            subtitle = sub,
                            count = tools.size,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    toolGridRows(tools, columns, onOpenTool)
                }
            }
        }
    }
}
