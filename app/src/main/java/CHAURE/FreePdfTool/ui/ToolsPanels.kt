package CHAURE.FreePdfTool.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.ArrowDown
import compose.icons.tablericons.ArrowLeft
import compose.icons.tablericons.ArrowRight
import compose.icons.tablericons.ArrowUp
import compose.icons.tablericons.Camera
import compose.icons.tablericons.Copy
import compose.icons.tablericons.Folder
import compose.icons.tablericons.Photo
import compose.icons.tablericons.RotateClockwise
import compose.icons.tablericons.Trash
import compose.icons.tablericons.X
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import CHAURE.FreePdfTool.tools.AndroidPdf
import CHAURE.FreePdfTool.tools.DocRender
import CHAURE.FreePdfTool.tools.FontAssets
import CHAURE.FreePdfTool.tools.PagePlacement
import CHAURE.FreePdfTool.tools.PickedInput
import CHAURE.FreePdfTool.tools.ScanProcessor
import CHAURE.FreePdfTool.tools.Summarizer
import CHAURE.FreePdfTool.tools.SummaryStyle
import CHAURE.FreePdfTool.tools.ToolExec
import CHAURE.FreePdfTool.tools.ToolFiles
import CHAURE.FreePdfTool.tools.ToolResult
import CHAURE.FreePdfTool.tools.formatBytes
import java.io.File
import java.util.Locale

/* ============================== unavailable tool ============================== */

@Composable
internal fun UnavailablePanel(spec: ToolSpec, session: ToolSession, scope: CoroutineScope) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BadgeChip("Not supported offline")
                    Text(spec.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    spec.note.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 21.sp,
                )
            }
        }
        NoteCard(
            "Why? Converting speech in audio/video to text needs a speech-recognition model (hundreds of MB) that FreePdfTool does not bundle. " +
                "Nothing here uploads your audio anywhere, so the feature would not work offline either.",
        )
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Free ways to get audio into a PDF", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("1. Play the audio near your keyboard and use the keyboard's built-in voice typing (Gboard mic) to dictate it into a note.", style = MaterialTheme.typography.bodySmall, lineHeight = 18.sp)
                Text("2. Paste that transcript into FreePdfTool's PDF Tools → “Text / Markdown to PDF”.", style = MaterialTheme.typography.bodySmall, lineHeight = 18.sp)
                Text("3. For long recordings, use any speech-to-text service/app you trust, save the text, then build the PDF here — or run OCR on a printed transcript with Scan to PDF.", style = MaterialTheme.typography.bodySmall, lineHeight = 18.sp)
            }
        }
    }
}

/* ============================== HTML / Website -> PDF ============================== */

@Composable
internal fun HtmlPanel(spec: ToolSpec, session: ToolSession, scope: CoroutineScope) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf("url") }
    var url by remember { mutableStateOf("") }
    var html by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<PickedInput?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) picked = PickedInput(uri, ToolFiles.displayName(context, uri))
    }
    val ready = when (mode) {
        "url" -> url.isNotBlank()
        "html" -> html.isNotBlank()
        else -> picked != null
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == "url", onClick = { mode = "url" }, label = { Text("Website URL") })
            FilterChip(selected = mode == "html", onClick = { mode = "html" }, label = { Text("Paste HTML") })
            FilterChip(selected = mode == "file", onClick = { mode = "file" }, label = { Text("HTML file") })
        }
        when (mode) {
            "url" -> {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; session.clearError() },
                    label = { Text("Website address") },
                    placeholder = { Text("https://example.com/article") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("The page is downloaded on-device (up to 12 MB). Needs an internet connection for this step only.") },
                )
                NoteCard("JavaScript-heavy sites (social feeds, dashboards, login-only pages) may return little text. The page is reflowed into a clean, readable document — styling is simplified, not pixel-matched.")
            }
            "html" -> {
                OutlinedTextField(
                    value = html,
                    onValueChange = { html = it; session.clearError() },
                    label = { Text("HTML source") },
                    placeholder = { Text("<h1>Title</h1><p>Hello…</p>") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else -> {
                SlotPickerRow(
                    slot = InputSlot("file", "Choose an .html or .htm file", listOf("text/html", "application/xhtml+xml", "application/octet-stream", "text/plain"), hint = "HTML"),
                    picked = listOfNotNull(picked),
                    multiple = false,
                    onPick = {
                        runCatching { picker.launch(arrayOf("text/html", "application/xhtml+xml", "application/octet-stream", "text/plain")) }
                            .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
                    },
                    onRemove = { picked = null },
                )
            }
        }
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("Document title (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        RunBlock(
            session = session,
            scope = scope,
            label = "Convert to PDF",
            enabled = ready,
            note = spec.note,
        ) { progress ->
            val inputs = if (mode == "file") mapOf("file" to listOfNotNull(picked)) else emptyMap()
            ToolExec.runHtml(context, inputs, mapOf("url" to if (mode == "url") url else "", "html" to if (mode == "html") html else "", "title" to title), progress)
        }
    }
}

/* ============================== Merge PDF ============================== */

@Composable
internal fun MergePanel(
    spec: ToolSpec,
    session: ToolSession,
    scope: CoroutineScope,
    initialFiles: List<PickedInput> = emptyList(),
) {
    val context = LocalContext.current
    val files = remember { mutableStateListOf<PickedInput>().apply { addAll(initialFiles) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        for (u in uris) {
            if (files.none { it.uri == u }) files.add(PickedInput(u, ToolFiles.displayName(context, u)))
        }
        session.clearError()
    }
    fun move(index: Int, delta: Int) {
        val j = index + delta
        if (j !in files.indices) return
        val tmp = files[index]
        files[index] = files[j]
        files[j] = tmp
        session.clearError()
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        NoteCard("Add two or more PDFs, then use the arrows to set the exact order they will be merged in.")
        if (files.isNotEmpty()) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    for ((i, f) in files.withIndex()) {
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(24.dp))
                            Text(f.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { move(i, -1) }, enabled = i > 0, modifier = Modifier.size(36.dp)) {
                                Icon(TablerIcons.ArrowUp, "Move up", modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { move(i, 1) }, enabled = i < files.size - 1, modifier = Modifier.size(36.dp)) {
                                Icon(TablerIcons.ArrowDown, "Move down", modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { files.removeAt(i); session.clearError() }, modifier = Modifier.size(36.dp)) {
                                Icon(TablerIcons.X, "Remove", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        FilledTonalButton(
            onClick = {
                runCatching { picker.launch(arrayOf("application/pdf")) }
                    .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(TablerIcons.Folder, null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (files.isEmpty()) "Add PDF files" else "Add more PDFs")
        }
        RunBlock(
            session = session,
            scope = scope,
            label = if (files.size >= 2) "Merge ${files.size} PDFs" else "Merge PDF",
            enabled = files.size >= 2,
            note = spec.note,
        ) { progress ->
            ToolExec.merge(context, files.toList(), progress)
        }
        if (files.size < 2) {
            Text("Add at least two PDF files to enable merging.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/* ============================== Organize Pages ============================== */

private data class OrgPage(val key: Long, val sourceIndex: Int, val rotation: Int, val bmp: android.graphics.Bitmap?)

@Composable
internal fun OrganizePanel(
    spec: ToolSpec,
    session: ToolSession,
    scope: CoroutineScope,
    initialPicked: PickedInput? = null,
) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf<PickedInput?>(null) }
    val pages = remember { mutableStateListOf<OrgPage>() }
    var selectedKey by remember { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var nextKey by remember { mutableStateOf(1L) }
    var fileName by remember { mutableStateOf("") }

    fun load(p: PickedInput) {
        picked = p
        fileName = p.name
        pages.clear()
        selectedKey = null
        loadError = null
        session.reset()
        loading = true
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { ToolFiles.readUri(context, p.uri) }
                val rendered = AndroidPdf.renderSelected(context, bytes, dpi = 28, pages = null, maxPages = 150)
                pages.clear()
                var k = nextKey
                for ((idx, bmp) in rendered) {
                    pages.add(OrgPage(k++, idx, 0, bmp))
                }
                nextKey = k
                selectedKey = pages.firstOrNull()?.key
            } catch (t: Throwable) {
                loadError = ToolExec.friendlyError(t)
                picked = null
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

    val selectedIndex = pages.indexOfFirst { it.key == selectedKey }
    fun mutate(block: (MutableList<OrgPage>) -> Unit) {
        block(pages)
        session.clearError()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (session.running || session.error != null || session.result != null) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ProgressCard(session)
                session.error?.let { ErrorCard(it) }
                session.result?.let { res -> ResultCard(res) { f -> shareResultFile(context, f) } }
                OutlinedButton(onClick = { session.reset() }, enabled = !session.running, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Back to page editor")
                }
                if (!spec.note.isNullOrBlank()) NoteCard(spec.note)
            }
            return@Column
        }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                if (picked != null) {
                    Text(fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
            }
            if (picked == null && !loading) {
                NoteCard("Choose a PDF to see page thumbnails. You can then reorder, rotate, duplicate or delete pages before saving a rebuilt copy. Previews are limited to 150 pages.")
                if (loadError != null) ErrorCard(loadError!!)
                if (!spec.note.isNullOrBlank()) NoteCard(spec.note)
                return@Column
            }
            if (loading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text("Rendering page thumbnails…", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (picked != null && !loading) {
            if (selectedIndex >= 0) {
                val sel = pages[selectedIndex]
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Selected: position ${selectedIndex + 1} of ${pages.size} · original page ${sel.sourceIndex + 1} · ${((sel.rotation % 360) + 360) % 360}°",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                            OrgAction("Rotate left", TablerIcons.RotateClockwise) { mutate { it[selectedIndex] = sel.copy(rotation = (sel.rotation - 90 + 360) % 360) } }
                            OrgAction("Rotate right", TablerIcons.RotateClockwise) { mutate { it[selectedIndex] = sel.copy(rotation = (sel.rotation + 90) % 360) } }
                            OrgAction("Earlier", TablerIcons.ArrowLeft) {
                                if (selectedIndex > 0) {
                                    mutate { list ->
                                        val a = list.removeAt(selectedIndex)
                                        list.add(selectedIndex - 1, a)
                                    }
                                }
                            }
                            OrgAction("Later", TablerIcons.ArrowRight) {
                                if (selectedIndex < pages.size - 1) {
                                    mutate { list ->
                                        val a = list.removeAt(selectedIndex)
                                        list.add(selectedIndex + 1, a)
                                    }
                                }
                            }
                            OrgAction("Copy", TablerIcons.Copy) {
                                val key = nextKey++
                                mutate { list -> list.add(selectedIndex + 1, OrgPage(key, sel.sourceIndex, sel.rotation, sel.bmp)) }
                                selectedKey = key
                            }
                            OrgAction("Delete", TablerIcons.Trash) {
                                mutate { list -> list.removeAt(selectedIndex) }
                                selectedKey = pages.getOrNull(selectedIndex.coerceAtMost(pages.size - 1))?.key
                            }
                        }
                    }
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(100.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gridItems(pages, key = { it.key }) { page ->
                    val isSel = page.key == selectedKey
                    val rotateDeg = ((page.rotation % 360) + 360) % 360
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSel) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(
                                width = if (isSel) 2.dp else 1.dp,
                                color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { selectedKey = page.key }
                            .padding(6.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(0.72f), contentAlignment = Alignment.Center) {
                            if (page.bmp != null && !page.bmp.isRecycled) {
                                Image(
                                    bitmap = page.bmp.asImageBitmap(),
                                    contentDescription = "Page ${page.sourceIndex + 1}",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().rotate(rotateDeg.toFloat()),
                                )
                            } else {
                                Icon(TablerIcons.Folder, null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "pos ${pages.indexOf(page) + 1} · p.${page.sourceIndex + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            val p = picked ?: return@Button
                            val placements = pages.map { PagePlacement(it.sourceIndex, ((it.rotation % 360) + 360) % 360) }
                            session.launch(scope) { progress -> ToolExec.organize(context, p, placements, progress) }
                        },
                        enabled = pages.isNotEmpty() && !session.running,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("Save rebuilt PDF (${pages.size} page${if (pages.size == 1) "" else "s"})", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun OrgAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 4.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 9.5.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/* ============================== Summarize PDF (extractive) ============================== */

@Composable
internal fun SummarizePanel(
    spec: ToolSpec,
    session: ToolSession,
    scope: CoroutineScope,
    initialPicked: PickedInput? = null,
) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf(initialPicked) }
    var style by remember { mutableStateOf(SummaryStyle.BULLETS) }
    var title by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            picked = PickedInput(uri, ToolFiles.displayName(context, uri))
            session.reset()
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BadgeChip("Extractive · works fully offline")
        SlotPickerRow(
            slot = InputSlot("file", "Choose a PDF to summarize", listOf("application/pdf"), hint = "PDF"),
            picked = listOfNotNull(picked),
            multiple = false,
            onPick = {
                runCatching { picker.launch(arrayOf("application/pdf")) }
                    .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
            },
            onRemove = { picked = null; session.reset() },
        )
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Summary style", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in SummaryStyle.values()) {
                        FilterChip(selected = style == s, onClick = { style = s }, label = { Text(s.title) })
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (optional)") },
                    placeholder = { Text("Defaults to the file name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        NoteCard(
            "How it works: this is an extractive summarizer. It scores every sentence in the PDF (TF-IDF against the document's main topics, position and cue words) and shows the best ones as bullet points, a quick paragraph or a detailed summary. It never invents new sentences — every line is taken from your document. It is not a generative chatbot-style summary.",
        )
        RunBlock(
            session = session,
            scope = scope,
            label = "Summarize PDF",
            enabled = picked != null,
            note = null,
        ) { progress ->
            val p = picked ?: throw java.io.IOException("Choose a PDF first")
            progress("Extracting text…", 0.1f)
            val pages = ToolExec.pagesText(context, p)
            if (pages.all { it.isBlank() }) {
                throw java.io.IOException("No selectable text was found. This PDF is probably a scan — run OCR Searchable PDF first, then summarize it.")
            }
            progress("Scoring sentences…", 0.4f)
            val docTitle = title.trim().ifBlank { p.name }
            val summary = withContext(Dispatchers.Default) { Summarizer.summarize(pages, style, docTitle) }
            progress("Building summary PDF…", 0.7f)
            val fonts = FontAssets.load(context)
            val pdf = withContext(Dispatchers.Default) {
                DocRender.renderDocument(Summarizer.toBlocks(summary), fonts, title = "Summary", pageNumbers = true)
            }
            val text = Summarizer.toText(summary)
            val base = ToolFiles.sanitizeName(p.name.substringBeforeLast('.', p.name), "document")
            val pdfFile = ToolExec.saveOut(context, base + "_summary.pdf", pdf)
            val txtFile = ToolExec.saveOut(context, base + "_summary.txt", text.toByteArray(Charsets.UTF_8))
            val info = ArrayList<String>()
            info.addAll(summary.lines)
            if (summary.keywords.isNotEmpty()) info.add("Keywords: " + summary.keywords.joinToString(", "))
            ToolResult(
                title = "Summarize PDF",
                summary = "${summary.style.title} · ${summary.sourcePages} page(s) · about ${summary.readingMinutes} min reading time",
                details = listOf(
                    "${summary.wordCount} words analysed, ${summary.lines.size} key sentence(s) selected",
                    "Extractive — every sentence comes from the PDF itself",
                ),
                infoLines = info,
                files = listOf(pdfFile, txtFile),
                longText = text,
                note = spec.note,
            )
        }
    }
}

/* ============================== Compare PDFs ============================== */

@Composable
internal fun ComparePanel(
    spec: ToolSpec,
    session: ToolSession,
    scope: CoroutineScope,
    initialA: PickedInput? = null,
) {
    val context = LocalContext.current
    var a by remember { mutableStateOf(initialA) }
    var b by remember { mutableStateOf<PickedInput?>(null) }
    val pickerA = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { a = PickedInput(uri, ToolFiles.displayName(context, uri)); session.reset() }
    }
    val pickerB = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { b = PickedInput(uri, ToolFiles.displayName(context, uri)); session.reset() }
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SlotPickerRow(
            slot = InputSlot("a", "Original PDF (A)", listOf("application/pdf"), hint = "PDF"),
            picked = listOfNotNull(a), multiple = false,
            onPick = {
                runCatching { pickerA.launch(arrayOf("application/pdf")) }
                    .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
            },
            onRemove = { a = null; session.reset() },
        )
        SlotPickerRow(
            slot = InputSlot("b", "Revised PDF (B)", listOf("application/pdf"), hint = "PDF"),
            picked = listOfNotNull(b), multiple = false,
            onPick = {
                runCatching { pickerB.launch(arrayOf("application/pdf")) }
                    .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
            },
            onRemove = { b = null; session.reset() },
        )
        NoteCard("Compares the text of both PDFs line by line and reports added, removed and changed lines, with a side-by-side summary table in the report. Layout, fonts, colours and images are not compared. Scanned PDFs need OCR first.")
        RunBlock(
            session = session,
            scope = scope,
            label = "Compare A ↔ B",
            enabled = a != null && b != null,
            note = spec.note,
        ) { progress ->
            ToolExec.compare(context, a!!, b!!, progress)
        }
    }
}

/* ============================== Scan to PDF ============================== */

@Composable
internal fun ScanPanel(spec: ToolSpec, session: ToolSession, scope: CoroutineScope) {
    val context = LocalContext.current
    val photos = remember { mutableStateListOf<PickedInput>() }
    var autoCrop by remember { mutableStateOf(true) }
    var deskew by remember { mutableStateOf(true) }
    var mode by remember { mutableStateOf(ScanProcessor.Mode.ENHANCE) }
    var pageSize by remember { mutableStateOf("A4") }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        for (u in uris) photos.add(PickedInput(u, ToolFiles.displayName(context, u)))
        session.clearError()
    }
    // Holds the file/uri created just before launching the camera.
    var pendingCapture by remember { mutableStateOf<PickedInput?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val p = pendingCapture
        pendingCapture = null
        if (ok && p != null) {
            photos.add(p)
            session.clearError()
        } else if (p != null) {
            runCatching { p.uri.path?.let { File(it).delete() } }
        }
    }
    fun launchCamera() {
        runCatching {
            val dir = File(ToolFiles.workDir(context), "scan").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(java.util.Date())
            val file = File(dir, "capture_$stamp.jpg")
            val uri = ToolFiles.shareUri(context, file)
            pendingCapture = PickedInput(uri, file.name)
            takePicture.launch(uri)
        }.onFailure {
            pendingCapture = null
            Toast.makeText(context, "No camera app available on this device", Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { launchCamera() }, enabled = !session.running, shape = RoundedCornerShape(13.dp), modifier = Modifier.weight(1f)) {
                Icon(TablerIcons.Camera, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Capture page")
            }
            FilledTonalButton(
                onClick = {
                    runCatching { gallery.launch(arrayOf("image/*")) }
                        .onFailure { Toast.makeText(context, "No file picker available", Toast.LENGTH_SHORT).show() }
                },
                enabled = !session.running,
                shape = RoundedCornerShape(13.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(TablerIcons.Photo, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add photos")
            }
        }
        if (photos.isEmpty()) {
            NoteCard("Capture each page with the camera, or add existing photos from the gallery. Pages are processed on-device: auto-crop the page edges, straighten tilted shots and enhance contrast before building a PDF.")
        } else {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    for ((i, p) in photos.withIndex()) {
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(24.dp))
                            Text(p.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { photos.removeAt(i) }, modifier = Modifier.size(36.dp)) {
                                Icon(TablerIcons.X, "Remove", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Scan processing", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Auto-crop page edges", style = MaterialTheme.typography.bodyMedium) }
                    androidx.compose.material3.Switch(checked = autoCrop, onCheckedChange = { autoCrop = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Straighten (deskew)", style = MaterialTheme.typography.bodyMedium) }
                    androidx.compose.material3.Switch(checked = deskew, onCheckedChange = { deskew = it })
                }
                Text("Enhancement", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in ScanProcessor.Mode.values()) {
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.title) })
                    }
                }
                Text("Page size", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = pageSize == "A4", onClick = { pageSize = "A4" }, label = { Text("A4 portrait") })
                    FilterChip(selected = pageSize == "FIT", onClick = { pageSize = "FIT" }, label = { Text("Fit page to photo") })
                }
            }
        }
        RunBlock(
            session = session,
            scope = scope,
            label = if (photos.isEmpty()) "Scan to PDF" else "Create PDF from ${photos.size} page(s)",
            enabled = photos.isNotEmpty(),
            note = null,
        ) { progress ->
            val list = photos.toList()
            if (list.isEmpty()) throw java.io.IOException("Capture or add at least one photo first")
            val processed = ArrayList<ByteArray>()
            for ((i, p) in list.withIndex()) {
                progress("Processing photo ${i + 1} / ${list.size}…", 0.05f + 0.35f * i / list.size)
                val raw = ToolFiles.readUri(context, p.uri, maxBytes = 60L * 1024 * 1024)
                if (mode == ScanProcessor.Mode.ORIGINAL && !autoCrop && !deskew) {
                    processed.add(raw)
                } else {
                    val bytes = withContext(Dispatchers.Default) {
                        val decoded = AndroidPdf.decodeImage(raw, 2600) ?: throw java.io.IOException("Could not read photo #${i + 1}. Try JPG/PNG photos.")
                        var src = decoded
                        try {
                            val out = ScanProcessor.process(src, autoCrop, deskew, mode)
                            if (out !== src) src.recycle()
                            src = out
                            val flat = AndroidPdf.flattenOnWhite(src)
                            val jpeg = AndroidPdf.bitmapToJpeg(flat, 92)
                            if (flat !== src) flat.recycle()
                            jpeg
                        } finally {
                            if (!src.isRecycled) src.recycle()
                        }
                    }
                    processed.add(bytes)
                }
            }
            progress("Building PDF…", 0.45f)
            ToolExec.scanToPdf(context, processed, pageSize, mode != ScanProcessor.Mode.ORIGINAL, progress)
        }
    }
}
