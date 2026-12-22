// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.graphics.luminance
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import compose.icons.TablerIcons
import compose.icons.tablericons.LayoutBottombar
import compose.icons.tablericons.LayoutSidebarRight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import CHAURE.FreePdfTool.engine.Granularity
import CHAURE.FreePdfTool.engine.HandleId
import CHAURE.FreePdfTool.engine.NodeKind
import CHAURE.FreePdfTool.engine.ZOrder
import CHAURE.FreePdfTool.engine.findNode
import CHAURE.FreePdfTool.ui.DirectAddImageSheet
import CHAURE.FreePdfTool.ui.DirectAddTextSheet
import CHAURE.FreePdfTool.ui.DirectCanvasCallbacks
import CHAURE.FreePdfTool.ui.DirectContextBar
import CHAURE.FreePdfTool.ui.DirectPropertiesSheet
import CHAURE.FreePdfTool.ui.DirectRowEditSheet
import CHAURE.FreePdfTool.ui.DirectShapeRowSheet
import CHAURE.FreePdfTool.ui.DirectTextEditSheet
import CHAURE.FreePdfTool.ui.DirectToolbar
import CHAURE.FreePdfTool.ui.Dock
import CHAURE.FreePdfTool.ui.ElementEditSheet
import CHAURE.FreePdfTool.ui.HomeScreen
import CHAURE.FreePdfTool.ui.InPdfToolStudio
import CHAURE.FreePdfTool.ui.FitMode
import CHAURE.FreePdfTool.ui.InspectorDock
import CHAURE.FreePdfTool.ui.InspectorPane
import CHAURE.FreePdfTool.ui.InspectorToolbar
import CHAURE.FreePdfTool.ui.LeafRect
import CHAURE.FreePdfTool.ui.PdfCanvas
import CHAURE.FreePdfTool.ui.SaveWarningDialog
import CHAURE.FreePdfTool.ui.ThemeSettingsSheet
import CHAURE.FreePdfTool.ui.ToolsHub
import CHAURE.FreePdfTool.ui.theme.InspectorTheme
import CHAURE.FreePdfTool.ui.theme.ThemeState
import CHAURE.FreePdfTool.ui.theme.rememberThemeState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val incoming = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data
        setContent {
            val preferences = rememberThemeState()
            InspectorTheme(preferences.mode, preferences.dynamic, preferences.accent) {
                Surface(Modifier.fillMaxSize()) { InspectorScreen(incoming, preferences) }
            }
        }
    }
}

@Composable
fun InspectorScreen(initialUri: Uri? = null, themeState: ThemeState,
                    viewModel: PdfDocumentViewModel = viewModel()) {
    val state = viewModel.state
    val context = LocalContext.current
    val view = LocalView.current
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }
    // Non-null when a tool was launched directly from a home-screen tile.
    var initialToolId by remember { mutableStateOf<String?>(null) }
    // In-document Tools Studio (opened by the three-line menu while a PDF is open).
    var showStudio by remember { mutableStateOf(false) }
    var studioToolId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(initialUri) {
        if (!state.hasDocument && !state.loading) initialUri?.let { viewModel.open(context, it) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) viewModel.open(context, it)
    }
    fun pickPdf() { picker.launch(arrayOf("application/pdf")) }
    var separateCopy by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
        if (it != null) viewModel.requestSave(context, it, separateCopy)
    }
    fun save(copy: Boolean) {
        separateCopy = copy
        val base = state.fileName.substringBeforeLast('.').ifBlank { "Document" }
        export.launch(base + if (copy) "-copy.pdf" else "-edited.pdf")
    }
    val importFontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) viewModel.importFont(context, it)
    }
    val addImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) viewModel.prepareAddImage(context, it)
    }

    val config = LocalConfiguration.current
    val wide = config.screenHeightDp < config.screenWidthDp
    var dock by remember(wide) { mutableStateOf(if (wide) Dock.SIDE else Dock.BOTTOM) }
    var transparent by rememberSaveable { mutableStateOf(false) }
    var extent by remember(dock) { mutableStateOf(if (dock == Dock.SIDE) 340f else 300f) }
    val limit = if (dock == Dock.SIDE) config.screenWidthDp * .85f else config.screenHeightDp * .68f
    val ratio = LocalDensity.current.density
    val sizeDp = minOf(extent, limit).dp
    val onResize: (Float) -> Unit = { pixels ->
        extent = (sizeDp.value - pixels / ratio).coerceIn(minOf(160f,limit),limit)
    }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var fitMode by remember(state.documentToken) { mutableStateOf(FitMode.WIDTH) }
    LaunchedEffect(view, fullscreen) {
        val host = context as? Activity ?: return@LaunchedEffect
        val bars = WindowInsetsCompat.Type.systemBars()
        with(WindowCompat.getInsetsController(host.window, view)) {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) hide(bars) else show(bars)
        }
    }

    BackHandler(enabled = state.hasDocument && !showTools && !showStudio) {
        if (state.loading || state.busy != null) return@BackHandler
        if (state.directMode) {
            // Back peels off one transient direct-edit state at a time before
            // leaving Direct Edit mode, so nothing is lost by an accidental tap.
            when {
                state.placingText || state.placingImage || state.toolMode != DirectToolMode.NONE ->
                    viewModel.cancelToolMode()
                state.multiSelect -> viewModel.toggleMultiSelect()
                state.textEdit != null -> viewModel.dismissTextEdit()
                state.propEdit != null -> viewModel.dismissPropEdit()
                state.rowEdit != null -> viewModel.dismissRowEdit()
                state.shapeRowEdit != null -> viewModel.dismissShapeRowEdit()
                state.addText != null -> viewModel.dismissAddText()
                state.addImage != null -> viewModel.dismissAddImage()
                state.pendingSave != null -> viewModel.cancelPendingSave()
                else -> viewModel.setDirectMode(false)
            }
            return@BackHandler
        }
        fullscreen = false
        viewModel.closeDocument()
    }

    if (state.hasDocument) {
        val selected = state.page?.root?.let { findNode(it, state.selectedId) }
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                InspectorToolbar(state.fileName, fullscreen, state.pageIndex, state.pageCount,
                    state.dirty, state.canUndo, state.canRedo, selected?.text,
                    onCopyText = { viewModel.copySelectedText(context) },
                    onFitHeight = { fitMode = FitMode.HEIGHT }, onFitWidth = { fitMode = FitMode.WIDTH },
                    onPrev = { viewModel.showPage(state.pageIndex.dec()) },
                    onNext = { viewModel.showPage(state.pageIndex.inc()) },
                    onUndo = viewModel::undo, onRedo = viewModel::redo, onOpen = ::pickPdf,
                    onToggleFullscreen = { fullscreen = !fullscreen },
                    onSave = { save(false) }, onSaveAs = { save(true) },
                    onTools = { studioToolId = null; initialToolId = null; showStudio = true },
                    onSettings = { showSettings = true }, directMode = state.directMode,
                    onToggleDirect = { viewModel.setDirectMode(!state.directMode) })
                Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
                    Workspace(viewModel, state, dock, transparent, sizeDp, onResize, fitMode,
                        onUserTransform = { fitMode = FitMode.NONE },
                        onToggleDock = { dock = if (dock == Dock.SIDE) Dock.BOTTOM else Dock.SIDE },
                        onToggleTransparent = { transparent = !transparent; fitMode = FitMode.NONE },
                        onPickImage = { addImageLauncher.launch("image/*") })
                }
            }
            if (state.loading) BusyOverlay("Opening PDF") else state.busy?.let { BusyOverlay(it) }
        }
    } else if (state.loading) {
        BusyOverlay("Opening PDF")
    } else {
        HomeScreen(
            onOpenPdf = ::pickPdf,
            onOpenTool = { spec ->
                initialToolId = spec.id
                showTools = true
            },
            onSettings = { showSettings = true },
            error = state.error,
        )
    }

    if (showTools) {
        ToolsHub(
            hasDocument = state.hasDocument,
            initialToolId = initialToolId,
            onClose = {
                showTools = false
                initialToolId = null
            },
            onEditText = {
                if (state.hasDocument) {
                    showTools = false
                    initialToolId = null
                    fullscreen = false
                    viewModel.setDirectMode(true)
                }
            },
        )
    }

    if (showStudio && state.hasDocument) {
        InPdfToolStudio(
            viewModel = viewModel,
            state = state,
            initialToolId = studioToolId,
            onClose = {
                showStudio = false
                studioToolId = null
            },
            onOpenDirectEdit = {
                showStudio = false
                studioToolId = null
                fullscreen = false
                viewModel.setDirectMode(true)
            },
            onApplyPdf = { result ->
                showStudio = false
                studioToolId = null
                viewModel.openFile(context, result.file, result.name)
            },
        )
    }

    if (showSettings) ThemeSettingsSheet(themeState) { showSettings = false }
    state.editingId?.let { key ->
        val model = remember(key, state.page, state.fontCatalogTick) { viewModel.editTarget() }
        if (model != null) ElementEditSheet(model, { viewModel.applyEdit(context, it) },
            { viewModel.importFont(context, it) }, viewModel::cancelEdit)
    }
    /* ------------------------- Direct Edit sheets & dialogs ------------------------- */

    val fontOptions = remember(state.fontCatalogTick, state.documentToken) { viewModel.fontOptions() }
    val onImportFont: (Uri) -> Unit = { uri -> viewModel.importFont(context, uri) }

    state.textEdit?.let { edit ->
        DirectTextEditSheet(
            edit = edit,
            fonts = fontOptions,
            onApply = { text, size, color, keepFont, fallbackId ->
                viewModel.applyTextEdit(text, size, color, keepFont, fallbackId)
            },
            onImportFont = { importFontLauncher.launch("*/*") },
            onDismiss = { viewModel.dismissTextEdit() },
        )
    }

    state.propEdit?.let { edit ->
        DirectPropertiesSheet(
            edit = edit,
            onApply = { x, y, w, h, color -> viewModel.applyProperties(x, y, w, h, color) },
            onRotate = { deg ->
                viewModel.dismissPropEdit()
                viewModel.rotateSelected(deg)
            },
            onDismiss = { viewModel.dismissPropEdit() },
        )
    }

    state.rowEdit?.let { edit ->
        DirectRowEditSheet(
            edit = edit,
            onApply = { cells -> viewModel.applyRowEdit(cells) },
            onInsertRow = { cells, above -> viewModel.applyRowEdit(cells, insertAbove = above) },
            onDeleteRow = { viewModel.applyRowEdit(edit.cells, delete = true) },
            onDuplicateRow = { viewModel.applyRowEdit(edit.cells, duplicate = true) },
            onDismiss = { viewModel.dismissRowEdit() },
        )
    }

    state.shapeRowEdit?.let { edit ->
        DirectShapeRowSheet(
            edit = edit,
            onDuplicateAbove = { viewModel.applyShapeRowEdit(delete = false, above = true) },
            onDuplicateBelow = { viewModel.applyShapeRowEdit(delete = false, above = false) },
            onDeleteRow = { viewModel.applyShapeRowEdit(delete = true) },
            onDismiss = { viewModel.dismissShapeRowEdit() },
        )
    }

    state.addImage?.let { add ->
        DirectAddImageSheet(
            add = add,
            onApply = { x, y, w, h -> viewModel.applyAddImage(x, y, w, h) },
            onDismiss = { viewModel.dismissAddImage() },
        )
    }

    state.addText?.let { add ->
        DirectAddTextSheet(
            add = add,
            fonts = fontOptions,
            onApply = { text, size, color, fontId, rotation ->
                viewModel.applyAddText(text, size, color, fontId, rotation)
            },
            onImportFont = { importFontLauncher.launch("*/*") },
            onDismiss = { viewModel.dismissAddText() },
        )
    }

    state.pendingSave?.let { pending ->
        SaveWarningDialog(
            pending = pending,
            onConfirm = { viewModel.confirmPendingSave(context) },
            onCancel = { viewModel.cancelPendingSave() },
        )
    }
}

@Composable
private fun Workspace(
    viewModel: PdfDocumentViewModel,
    state: PdfUiState,
    dock: Dock,
    transparent: Boolean,
    sizeDp: Dp,
    onResize: (Float) -> Unit,
    fitMode: FitMode,
    onUserTransform: () -> Unit,
    onToggleDock: () -> Unit,
    onToggleTransparent: () -> Unit,
    onPickImage: () -> Unit,
) {
    val page = state.page ?: return
    val transform = state.pageTransform
    // The Inspect panel starts closed so the page fills the workspace; the
    // floating chip opens it. Its state is kept while it is hidden.
    var dockHidden by rememberSaveable { mutableStateOf(true) }

    val context = LocalContext.current
    val (leafRects, runBoxes) = remember(page, transform) {
        val objects = mutableListOf<LeafRect>()
        val spans = mutableListOf<LeafRect>()
        if (transform != null) for (item in page.leaves) {
            item.bounds?.let { objects.add(LeafRect(item.id, transform.toRect(it))) }
            if (item.kind == NodeKind.TEXT) for (span in item.children) {
                if (!span.text.isNullOrBlank()) span.bounds?.let { spans.add(LeafRect(span.id, transform.toRect(it))) }
            }
        }
        objects to spans
    }
    val selection = remember(page, state.selectedId) { findNode(page.root, state.selectedId) }
    val selectedRect = selection?.bounds?.let { transform?.toRect(it) }
    var editingRunId by remember(page, state.directMode) { mutableStateOf<Int?>(null) }
    val scaleState = remember(state.documentToken) { mutableStateOf(1f) }
    val offsetState = remember(state.documentToken) { mutableStateOf(Offset.Zero) }
    val fontDebugRows = remember(editingRunId, state.fontCatalogTick) {
        editingRunId?.let(viewModel::fontDecisionFor)?.let { decision ->
            listOf("Original" to decision.original, "Match" to decision.step, "Face" to decision.match.orEmpty())
        }.orEmpty()
    }


    // Direct Edit mode wiring: the canvas talks to the view model through this
    // callback bundle (all coordinates in PDF points).
    val directCallbacks = if (state.directMode) {
        DirectCanvasCallbacks(
            onTap = { x, y -> viewModel.directTap(x, y) },
            onDoubleTap = { x, y -> viewModel.directDoubleTap(x, y) },
            onLongPress = { x, y -> viewModel.directLongPress(x, y) },
            onBeginToolDrag = { x, y -> viewModel.beginToolDrag(x, y) },
            onBeginHandleDrag = { h, x, y ->
                if (h == HandleId.ROTATE) viewModel.beginRotateDrag(x, y) else viewModel.beginResizeDrag(h)
            },
            onStartObjectDrag = { x, y ->
                viewModel.directDragStart(x, y) != null && viewModel.beginMoveDrag()
            },
            onBeginMove = { viewModel.beginMoveDrag() },
            onDragUpdate = { dx, dy -> viewModel.updateDrag(dx, dy) },
            onDragCommit = { viewModel.commitDrag() },
            onDragCancel = { viewModel.cancelDrag() },
            onUserTransform = onUserTransform,
        )
    } else null
    val selectionFrame = if (state.directMode) {
        remember(state.semantic, state.selectedObjectIds, state.lockedIds, state.groups, state.page) {
            viewModel.selectionFrame()
        }
    } else null

    val canvas: @Composable (Modifier) -> Unit = { mod ->
        val bmp = state.bitmap
        if (bmp != null) {
            Box(mod) {
                val palette = MaterialTheme.colorScheme
                PdfCanvas(bmp, state.pageIndex, scaleState, offsetState, leafRects, selectedRect,
                    palette.primary, palette.surfaceVariant, runBoxes, editingRunId, palette.outline,
                    onEditRun = { editingRunId = it }, debugRows = fontDebugRows,
                    fitMode = fitMode, onUserTransform = onUserTransform,
                    onSelect = { viewModel.select(it, true) },
                    renderTile = { number, crop, width, height ->
                        viewModel.renderRegion(number, crop.left, crop.top, crop.right, crop.bottom, width, height)?.asImageBitmap()
                    }, modifier = Modifier.fillMaxSize(),
                    directMode = state.directMode,
                    pageTransform = transform,
                    selectionFrame = selectionFrame,
                    dragPreview = state.drag,
                    snapGrid = state.snapGrid,
                    directTool = state.toolMode,
                    directCallbacks = directCallbacks,
                )
                if (state.directMode) {
                    DirectToolbar(
                        state = state,
                        onGranularity = { viewModel.setGranularity(it) },
                        onOcr = { viewModel.runOcr() },
                        onAddText = {
                            if (state.placingText) viewModel.cancelToolMode() else viewModel.startAddText()
                        },
                        onAddImage = {
                            if (state.placingImage) viewModel.cancelToolMode() else onPickImage()
                        },
                        onToggleSnap = { viewModel.toggleSnapGrid() },
                        onToggleMulti = { viewModel.toggleMultiSelect() },
                        onNudge = { dx, dy -> viewModel.nudgeSelection(dx, dy) },
                        onLock = { viewModel.toggleLockSelection() },
                        onGroup = { viewModel.groupSelected() },
                        onUngroup = { viewModel.ungroupSelected() },
                        onZOrder = { viewModel.zOrderSelected(it) },
                        onCancelPlacement = { viewModel.cancelToolMode() },
                        onCancelTool = { viewModel.cancelToolMode() },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 4.dp),
                    )
                    if (state.selectedObjectIds.isNotEmpty() || state.hasClipboard) {
                        val selLocked = state.selectedObjectIds.isNotEmpty() &&
                            state.selectedObjectIds.all { it in state.lockedIds }
                        DirectContextBar(
                            hasSelection = state.selectedObjectIds.isNotEmpty(),
                            selectionLocked = selLocked,
                            hasClipboard = state.hasClipboard,
                            toolMode = state.toolMode,
                            onEdit = { viewModel.editSelected() },
                            onCopy = { viewModel.copySelected() },
                            onCut = { viewModel.cutSelected() },
                            onPaste = { viewModel.pasteClipboard() },
                            onDuplicate = { viewModel.duplicateSelection() },
                            onMove = { viewModel.setToolMode(DirectToolMode.MOVE) },
                            onDelete = { viewModel.deleteSelection() },
                            onResize = { viewModel.setToolMode(DirectToolMode.RESIZE) },
                            onRotate = { viewModel.setToolMode(DirectToolMode.ROTATE) },
                            onProperties = { viewModel.openProperties() },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                        )
                    }
                }
                editingRunId?.let { id ->
                    val span = findNode(page.root, id) ?: return@let
                    val box = span.bounds?.let { transform?.toRect(it) } ?: return@let
                    val family = remember(id, state.fontCatalogTick) {
                        runCatching {
                            when (val source = viewModel.inlineFontFace(id)) {
                                null -> null
                                is FontCatalog.FaceSource.FileFace -> FontFamily(Font(file = source.file))
                                is FontCatalog.FaceSource.Asset -> FontFamily(Font(assetManager = context.assets, path = source.path))
                            }
                        }.getOrNull()
                    }
                    val factor = remember(id, state.fontCatalogTick) { viewModel.inlineFontScale(id) }
                    TextOverlay(id, span.text.orEmpty(), box, offsetState.value, scaleState.value, family,
                        factor, Color(span.colorArgb ?: 0xff000000.toInt()), { editingRunId = null }) {
                        editingRunId = null
                        viewModel.applyInlineText(context, id, it)
                    }
                }
            }
        } else Box(mod, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
    val pane: @Composable () -> Unit = {
        InspectorPane(page, state.expanded, state.selectedId, state.swatchColors, state.revealTick,
            state.showRaw, selection != null, dock, transparent, { viewModel.select(it) },
            viewModel::toggleExpand, viewModel::toggleRaw, onToggleDock, { dockHidden = true },
            onToggleTransparent, viewModel::deleteSelected, viewModel::beginEdit)
    }

    // Direct Edit is a focused canvas-first mode: the inspector dock steps
    // aside so the page, blue selection box and floating toolbars get the
    // whole workspace. Leaving Direct Edit brings the dock straight back.
    if (state.directMode) {
        Box(Modifier.fillMaxSize()) {
            canvas(Modifier.fillMaxSize())
        }
    } else if (dockHidden) {
        Box(Modifier.fillMaxSize()) {
            canvas(Modifier.fillMaxSize())
            Surface(
                onClick = { dockHidden = false },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                tonalElevation = 3.dp,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(if (dock == Dock.BOTTOM) Alignment.BottomEnd else Alignment.CenterEnd)
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (dock == Dock.BOTTOM) TablerIcons.LayoutBottombar else TablerIcons.LayoutSidebarRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Inspect", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    } else if (transparent) {
        Box(Modifier.fillMaxSize()) {
            canvas(Modifier.fillMaxSize())
            val edge = if (dock == Dock.BOTTOM) Alignment.BottomCenter else Alignment.CenterEnd
            InspectorDock(dock, true, sizeDp, onResize, Modifier.align(edge), pane)
        }
    } else {
        val panel: @Composable () -> Unit = { InspectorDock(dock, false, sizeDp, onResize, content = pane) }
        if (dock == Dock.BOTTOM) Column {
            canvas(Modifier.fillMaxWidth().weight(1f))
            panel()
        } else Row {
            canvas(Modifier.fillMaxHeight().weight(1f))
            panel()
        }
    }
}

@Composable
private fun TextOverlay(key: Int, original: String, box: Rect, pan: Offset, zoom: Float,
                        family: FontFamily?, ratio: Float, ink: Color, cancel: () -> Unit,
                        submit: (String) -> Unit) {
    val focus = remember(key) { FocusRequester() }
    val origin = pan + box.topLeft * zoom
    var input by remember(key) { mutableStateOf(TextFieldValue(original, TextRange(original.length))) }
    val paper = if (ink.luminance() > .65f) Color.DarkGray else Color.White
    BackHandler(onBack = cancel)
    Box(Modifier.fillMaxSize().pointerInput(key) { detectTapGestures { submit(input.text) } }) {
        with(LocalDensity.current) {
            val width = (box.width * zoom).toDp().coerceAtLeast(50.dp)
            val height = (box.height * zoom).toDp().coerceAtLeast(24.dp)
            val style = TextStyle(fontSize = (box.height * ratio * zoom).coerceAtLeast(14f).toSp(),
                fontFamily = family, color = ink, platformStyle = PlatformTextStyle(includeFontPadding = false))
            BasicTextField(input, { input = it },
                Modifier.offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
                    .size(width, height).background(paper).border(1.dp, MaterialTheme.colorScheme.primary)
                    .focusRequester(focus),
                textStyle = style, singleLine = true, cursorBrush = SolidColor(ink),
                keyboardActions = KeyboardActions(onDone = { submit(input.text) }),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done))
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
}

@Composable
private fun BusyOverlay(message: String) {
    androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        Surface(shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Text(message)
            }
        }
    }
}
