package CHAURE.FreePdfTool.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.selection.SelectionContainer
import compose.icons.TablerIcons
import compose.icons.tablericons.AlertTriangle
import compose.icons.tablericons.ArrowLeft
import compose.icons.tablericons.ChevronRight
import compose.icons.tablericons.CircleCheck
import compose.icons.tablericons.FileExport
import compose.icons.tablericons.Folder
import compose.icons.tablericons.InfoCircle
import compose.icons.tablericons.Search
import compose.icons.tablericons.Share
import compose.icons.tablericons.X
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import CHAURE.FreePdfTool.tools.PickedInput
import CHAURE.FreePdfTool.tools.ProgressFn
import CHAURE.FreePdfTool.tools.ResultFile
import CHAURE.FreePdfTool.tools.ToolExec
import CHAURE.FreePdfTool.tools.ToolFiles
import CHAURE.FreePdfTool.tools.ToolResult
import CHAURE.FreePdfTool.tools.formatBytes
import java.util.Locale

/* ============================== shared session state ============================== */

@Stable
class ToolSession(val context: Context) {
    var running by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var progress by mutableStateOf<Float?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var result by mutableStateOf<ToolResult?>(null)
        private set
    private var job: Job? = null

    fun launch(scope: CoroutineScope, block: suspend (ProgressFn) -> ToolResult) {
        if (running) return
        running = true
        error = null
        result = null
        status = ""
        progress = null
        job = scope.launch {
            try {
                val r = withContext(Dispatchers.Default) {
                    block { msg, p ->
                        status = msg
                        progress = p
                    }
                }
                result = r
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                error = ToolExec.friendlyError(t)
            } finally {
                running = false
                status = ""
                progress = null
            }
        }
    }

    fun clearError() {
        error = null
    }

    fun reset() {
        if (running) return
        error = null
        result = null
        status = ""
        progress = null
    }

    fun cancel() {
        job?.cancel()
        job = null
        running = false
        status = ""
        progress = null
    }
}

fun shareResultFile(context: Context, file: ResultFile) {
    runCatching {
        val intent = ToolFiles.shareIntent(context, file.file, file.mime).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(intent)
    }.onFailure { Toast.makeText(context, "No app available to share this file", Toast.LENGTH_SHORT).show() }
}

/* ============================== small shared UI atoms ============================== */

@Composable
internal fun BadgeChip(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun NoteCard(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Icon(TablerIcons.InfoCircle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 17.sp)
        }
    }
}

@Composable
internal fun ErrorCard(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
            Icon(TablerIcons.AlertTriangle, null, modifier = Modifier.size(18.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, lineHeight = 17.sp)
        }
    }
}

@Composable
internal fun ProgressCard(session: ToolSession) {
    if (!session.running) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(session.status.ifBlank { "Working…" }, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            val p = session.progress
            if (p != null) {
                LinearProgressIndicator(progress = { p.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun RunBlock(
    session: ToolSession,
    scope: CoroutineScope,
    label: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    showResult: Boolean = true,
    note: String? = null,
    block: suspend (ProgressFn) -> ToolResult,
) {
    val context = LocalContext.current
    Button(
        onClick = { session.launch(scope) { progress -> block(progress) } },
        enabled = enabled && !session.running,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth().height(50.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
    }
    ProgressCard(session)
    session.error?.let { ErrorCard(it) }
    if (showResult) {
        session.result?.let { res -> ResultCard(res) { file -> shareResultFile(context, file) } }
    }
    if (note != null) NoteCard(note)
}

// Provided by the in-document Tools Studio so every result card (including
// custom panels like Organize or Merge) can promote a generated PDF into the
// open document with one tap.
internal data class StudioActions(val onApplyPdf: ((ResultFile) -> Unit)?)

internal val LocalStudioActions = androidx.compose.runtime.staticCompositionLocalOf<StudioActions?> { null }

@Composable
internal fun ResultCard(result: ToolResult, onShare: (ResultFile) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<ResultFile?>(null) }
    var savedMsg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(result) { savedMsg = null }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val target = pending
        pending = null
        val uri = res.data?.data
        if (res.resultCode == Activity.RESULT_OK && uri != null && target != null) {
            scope.launch {
                val err = runCatching { withContext(Dispatchers.IO) { ToolFiles.writeToUri(context, uri, target.file) } }.exceptionOrNull()
                val msg = if (err == null) "Saved ${target.name}" else "Could not save: ${err.message ?: "unknown error"}"
                savedMsg = msg
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun startSave(file: ResultFile) {
        pending = file
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = file.mime
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        val err = runCatching { saveLauncher.launch(intent) }.exceptionOrNull()
        if (err != null) {
            pending = null
            Toast.makeText(context, "No file manager available to save", Toast.LENGTH_SHORT).show()
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(TablerIcons.CircleCheck, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(result.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(result.summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            if (result.details.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (d in result.details) {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            Text(d, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (result.infoLines.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (line in result.infoLines) {
                                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, lineHeight = 17.sp)
                            }
                        }
                    }
                }
            }
            if (!result.longText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            result.longText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp),
                            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(10.dp),
                        )
                    }
                }
            }
            for (f in result.files) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Icon(TablerIcons.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(formatBytes(f.file.length()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val studio = LocalStudioActions.current
                        val apply = studio?.onApplyPdf
                        if (apply != null && f.mime == "application/pdf") {
                            Button(
                                onClick = { apply(f) },
                                shape = RoundedCornerShape(11.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(TablerIcons.FileExport, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(7.dp))
                                Text("Use as the open PDF")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (apply != null && f.mime == "application/pdf") {
                                OutlinedButton(onClick = { startSave(f) }, shape = RoundedCornerShape(11.dp), modifier = Modifier.weight(1f)) {
                                    Text("Save to device")
                                }
                            } else {
                                Button(onClick = { startSave(f) }, shape = RoundedCornerShape(11.dp), modifier = Modifier.weight(1f)) {
                                    Text("Save to device")
                                }
                            }
                            OutlinedButton(onClick = { onShare(f) }, shape = RoundedCornerShape(11.dp), modifier = Modifier.weight(1f)) {
                                Icon(TablerIcons.Share, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share")
                            }
                        }
                    }
                }
            }
            savedMsg?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

// A button that opens the system picker for one optional/required slot.
@Composable
internal fun SlotPickerRow(
    slot: InputSlot,
    picked: List<PickedInput>,
    multiple: Boolean,
    onPick: () -> Unit,
    onRemove: (PickedInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (slot.label.isNotBlank()) {
            Text(slot.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        }
        if (picked.isNotEmpty()) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    for (p in picked) {
                        Row(Modifier.padding(start = 10.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(TablerIcons.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(p.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { onRemove(p) }, modifier = Modifier.size(34.dp)) {
                                Icon(TablerIcons.X, "Remove", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        FilledTonalButton(onClick = onPick, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            Icon(TablerIcons.Folder, null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    picked.isEmpty() -> slot.label.ifBlank { "Choose a file" }
                    multiple -> "Add more files"
                    else -> "Replace file"
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun FieldInput(field: FieldSpec, value: Any?, onChange: (Any) -> Unit) {
    when (field.kind) {
        FieldKind.BOOL -> {
            val checked = value as? Boolean ?: false
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(field.label, style = MaterialTheme.typography.bodyMedium)
                    if (field.help != null) Text(field.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(10.dp))
                Switch(checked = checked, onCheckedChange = { onChange(it) })
            }
        }
        FieldKind.CHOICE -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(field.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (opt in field.choices) {
                        FilterChip(
                            selected = (value as? String) == opt.value,
                            onClick = { onChange(opt.value) },
                            label = { Text(opt.label, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
                if (field.help != null) Text(field.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        FieldKind.MULTILINE -> {
            OutlinedTextField(
                value = (value as? String).orEmpty(),
                onValueChange = onChange,
                label = { Text(field.label) },
                placeholder = field.placeholder.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                minLines = 4,
                maxLines = 10,
                supportingText = field.help?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium,
            )
        }
        else -> {
            val kb = when (field.kind) {
                FieldKind.INT -> KeyboardType.Number
                FieldKind.DECIMAL, FieldKind.PAGES -> KeyboardType.Text
                else -> KeyboardType.Text
            }
            OutlinedTextField(
                value = (value as? String).orEmpty(),
                onValueChange = onChange,
                label = { Text(field.label) },
                placeholder = field.placeholder.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (field.kind == FieldKind.INT) KeyboardType.Number else kb),
                supportingText = field.help?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/* ============================== Tools Hub root ============================== */

@Composable
fun ToolsHub(
    hasDocument: Boolean,
    onClose: () -> Unit,
    onEditText: () -> Unit,
    initialToolId: String? = null,
) {
    // When launched straight from a home-screen tile we skip the catalog and
    // Back returns to home; when opened from the toolbar's Tools button Back
    // returns to the catalog.
    val directTool = initialToolId != null
    var activeId by remember { mutableStateOf<String?>(initialToolId) }
    var message by remember { mutableStateOf<String?>(null) }

    fun leaveTool() {
        if (directTool) {
            onClose()
        } else {
            activeId = null
            message = null
        }
    }

    BackHandler(enabled = true) {
        if (activeId != null) leaveTool() else onClose()
    }

    val activeSpec = activeId?.let { ToolsCatalog.find(it) }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (activeSpec == null) {
            CatalogScreen(
                message = message,
                onDismissMessage = { message = null },
                onOpen = { spec ->
                    message = null
                    if (spec.id == "edit-text") {
                        if (hasDocument) {
                            onEditText()
                        } else {
                            message = "Open a PDF first — then tap Edit PDF Text to enter Direct Edit mode."
                        }
                    } else {
                        activeId = spec.id
                    }
                },
                onClose = onClose,
            )
        } else {
            ToolScreen(
                spec = activeSpec,
                hasDocument = hasDocument,
                onBack = { leaveTool() },
                onMessage = { message = it },
                onEditText = onEditText,
            )
        }
    }
}

@Composable
private fun CatalogScreen(
    message: String?,
    onDismissMessage: () -> Unit,
    onOpen: (ToolSpec) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf("") }
    val filtered = remember(query, selectedGroup) { filterTools(query, selectedGroup.ifEmpty { null }) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val columns = gridColumns()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrandBadge(size = 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "PDF Tools",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.3).sp,
                    )
                    Text(
                        "${ToolsCatalog.count()} tools · 100% offline · free forever",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    onClick = onClose,
                    shape = RoundedCornerShape(50),
                    color = premiumCardColor(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, premiumBorderColor()),
                ) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(TablerIcons.X, "Close tools", modifier = Modifier.size(20.dp))
                    }
                }
            }
            PremiumSearchField(
                query = query,
                onQueryChange = { query = it },
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
            CategoryPillRow(
                selected = selectedGroup.ifEmpty { null },
                onSelect = { g ->
                    selectedGroup = g.orEmpty()
                    scope.launch { listState.scrollToItem(0) }
                },
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (message != null) {
                    item(key = "msg") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            onClick = onDismissMessage,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(TablerIcons.InfoCircle, null, modifier = Modifier.size(17.dp))
                                Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                Icon(TablerIcons.X, "Dismiss", modifier = Modifier.size(15.dp))
                            }
                        }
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
                        val groupTools = filtered.filter { it.group == group }
                        if (groupTools.isEmpty()) continue
                        item(key = "h:$group") {
                            ToolSectionHeader(
                                group = group,
                                subtitle = sub,
                                count = groupTools.size,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        toolGridRows(groupTools, columns, onOpen)
                    }
                }
                item(key = "support") { SupportFooter(Modifier.padding(top = 6.dp)) }
            }
        }
    }
}

@Composable
private fun ToolScreen(
    spec: ToolSpec,
    hasDocument: Boolean,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onEditText: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(spec.id) { ToolSession(context) }
    DisposableEffect(spec.id) {
        onDispose { session.cancel() }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp, shadowElevation = 3.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).height(60.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(TablerIcons.ArrowLeft, "Back to tools", modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(spec.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(spec.group, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (spec.badge != null) {
                    BadgeChip(spec.badge)
                    Spacer(Modifier.width(10.dp))
                }
            }
        }
        Box(Modifier.fillMaxSize().weight(1f)) {
            ToolPanelBody(
                spec = spec,
                session = session,
                scope = scope,
                hasDocument = hasDocument,
                onEditText = onEditText,
                onBack = onBack,
            )
        }
    }
}

// Shared panel dispatcher used by the standalone Tools hub and by the
// in-document Tools Studio. `initialPdf` pre-fills the open PDF where the
// tool accepts a PDF input.
@Composable
internal fun ToolPanelBody(
    spec: ToolSpec,
    session: ToolSession,
    scope: CoroutineScope,
    hasDocument: Boolean,
    onEditText: () -> Unit,
    onBack: () -> Unit,
    initialPdf: PickedInput? = null,
) {
    when {
        spec.unavailable -> UnavailablePanel(spec, session, scope)
        spec.id == "edit-text" -> EditTextPanel(spec, hasDocument, onEditText, onBack)
        spec.id == "html-pdf" -> HtmlPanel(spec, session, scope)
        spec.id == "merge-pdf" -> MergePanel(spec, session, scope, initialFiles = listOfNotNull(initialPdf))
        spec.id == "organize-pdf" -> OrganizePanel(spec, session, scope, initialPicked = initialPdf)
        spec.id == "summarize" -> SummarizePanel(spec, session, scope, initialPicked = initialPdf)
        spec.id == "chat-pdf" -> ChatPanel(spec, initialPicked = initialPdf)
        spec.id == "compare-pdf" -> ComparePanel(spec, session, scope, initialA = initialPdf)
        spec.id == "gst-invoice" -> GstInvoicePanel(spec, session, scope)
        spec.id == "pos-billing" -> PosBillingPanel(spec, session, scope)
        spec.id == "scan-pdf" -> ScanPanel(spec, session, scope)
        spec.id == "p2p-share" -> P2pSharePanel(spec, initialPicked = initialPdf)
        spec.id == "whiteboard" -> WhiteboardPanel(spec)
        else -> GenericToolPanel(spec, session, scope, initialPdf = initialPdf)
    }
}

/* ============================== generic declarative runner ============================== */

@Composable
internal fun GenericToolPanel(
    spec: ToolSpec,
    session: ToolSession,
    scope: CoroutineScope,
    header: (@Composable () -> Unit)? = null,
    extraInputs: (@Composable () -> Unit)? = null,
    onInputsValuesChanged: (() -> Unit)? = null,
    initialPdf: PickedInput? = null,
) {
    val context = LocalContext.current
    // Tools whose main "file" slot accepts a PDF automatically receive the PDF
    // that is already open in the viewer. The user can still remove/replace it.
    val presetInputs = remember(spec.id, initialPdf) {
        if (initialPdf != null && spec.slots.any { it.key == "file" && it.mime.contains("application/pdf") }) {
            mapOf("file" to listOf(initialPdf))
        } else {
            emptyMap()
        }
    }
    var inputs by remember(spec.id, presetInputs) { mutableStateOf<Map<String, List<PickedInput>>>(presetInputs) }
    val values = remember(spec.id) {
        mutableStateMapOf<String, Any>().apply {
            for (f in spec.fields) {
                val d = f.default
                when {
                    d is Boolean -> put(f.key, d)
                    d != null -> put(f.key, d.toString())
                    else -> put(f.key, if (f.kind == FieldKind.BOOL) false else "")
                }
            }
        }
    }
    var pendingSlot by remember { mutableStateOf<String?>(null) }
    val singlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val key = pendingSlot
        pendingSlot = null
        if (uri != null && key != null) {
            val slot = spec.slots.firstOrNull { it.key == key }
            val picked = PickedInput(uri, ToolFiles.displayName(context, uri))
            inputs = if (slot?.multiple == true) {
                inputs + (key to (inputs[key].orEmpty() + picked).distinctBy { it.uri.toString() })
            } else {
                inputs + (key to listOf(picked))
            }
            onInputsValuesChanged?.invoke()
            session.clearError()
        }
    }
    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val key = pendingSlot
        pendingSlot = null
        if (uris.isNotEmpty() && key != null) {
            val picks = uris.map { PickedInput(it, ToolFiles.displayName(context, it)) }
            inputs = inputs + (key to (inputs[key].orEmpty() + picks).distinctBy { it.uri.toString() })
            onInputsValuesChanged?.invoke()
            session.clearError()
        }
    }
    fun pick(slot: InputSlot) {
        pendingSlot = slot.key
        runCatching {
            if (slot.multiple) multiPicker.launch(slot.mime.toTypedArray())
            else singlePicker.launch(slot.mime.toTypedArray())
        }.onFailure {
            pendingSlot = null
            Toast.makeText(context, "No file picker available on this device", Toast.LENGTH_SHORT).show()
        }
    }
    val requiredOk = spec.slots.filter { !it.optional }.all { !inputs[it.key].isNullOrEmpty() }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding().imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        header?.invoke()
        for (slot in spec.slots) {
            val picked = inputs[slot.key].orEmpty()
            SlotPickerRow(
                slot = slot,
                picked = picked,
                multiple = slot.multiple,
                onPick = { pick(slot) },
                onRemove = { p ->
                    inputs = inputs + (slot.key to picked.filterNot { it.uri == p.uri })
                    session.clearError()
                },
            )
        }
        extraInputs?.invoke()
        if (spec.fields.isNotEmpty()) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (f in spec.fields) {
                        FieldInput(field = f, value = values[f.key]) { newValue ->
                            values[f.key] = newValue
                            session.clearError()
                        }
                    }
                }
            }
        }
        RunBlock(
            session = session,
            scope = scope,
            label = spec.actionLabel,
            enabled = requiredOk,
            note = spec.note,
        ) { progress ->
            ToolExec.execute(context, spec, inputs, values.toMap(), progress)
        }
        if (!requiredOk) {
            Text(
                "Choose the required file(s) above to enable “${spec.actionLabel}”.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/* ============================== edit text shortcut panel ============================== */

@Composable
internal fun EditTextPanel(spec: ToolSpec, hasDocument: Boolean, onEditText: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Direct PDF Editing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Open a PDF, tap Direct edit and select any text, image, shape or table cell on the page. You can change the wording, font, size and colour, move or resize objects, edit table rows, add new text and delete elements. Every change is undoable and saving always writes a new copy.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 21.sp,
                )
            }
        }
        if (hasDocument) {
            Button(onClick = onEditText, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text("Open Direct Edit for the current PDF", style = MaterialTheme.typography.titleSmall)
            }
        } else {
            NoteCard("No PDF is open right now. Close this panel, tap “Open a PDF”, then come back to Edit PDF Text — or tap the Direct edit button in the toolbar once a file is loaded.")
            OutlinedButton(onClick = onBack, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Back to tools")
            }
        }
        NoteCard(spec.note ?: "")
    }
}

// Keeps imports honest for Uri (used by panels in the sibling file).
@Suppress("unused")
private fun keepUriType(uri: Uri): Uri = uri
