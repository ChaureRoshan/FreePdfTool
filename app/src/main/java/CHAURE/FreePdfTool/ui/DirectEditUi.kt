package CHAURE.FreePdfTool.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.TablerIcons
import compose.icons.tablericons.Adjustments
import compose.icons.tablericons.AlertTriangle
import compose.icons.tablericons.ArrowBarDown
import compose.icons.tablericons.ArrowBarUp
import compose.icons.tablericons.ArrowDown
import compose.icons.tablericons.ArrowLeft
import compose.icons.tablericons.ArrowRight
import compose.icons.tablericons.ArrowUp
import compose.icons.tablericons.Clipboard
import compose.icons.tablericons.Copy
import compose.icons.tablericons.CursorText
import compose.icons.tablericons.Cut
import compose.icons.tablericons.DragDrop
import compose.icons.tablericons.FilePlus
import compose.icons.tablericons.GridDots
import compose.icons.tablericons.LayersSubtract
import compose.icons.tablericons.LayersUnion
import compose.icons.tablericons.Lock
import compose.icons.tablericons.LockOpen
import compose.icons.tablericons.Pencil
import compose.icons.tablericons.Photo
import compose.icons.tablericons.Resize
import compose.icons.tablericons.RowInsertBottom
import compose.icons.tablericons.RowInsertTop
import compose.icons.tablericons.Rotate
import compose.icons.tablericons.RotateClockwise
import compose.icons.tablericons.Scan
import compose.icons.tablericons.Select
import compose.icons.tablericons.Stack2
import compose.icons.tablericons.Trash
import compose.icons.tablericons.Writing
import CHAURE.FreePdfTool.AUTO_FONT_ID
import CHAURE.FreePdfTool.DirectAddImage
import CHAURE.FreePdfTool.DirectAddText
import CHAURE.FreePdfTool.DirectPropEdit
import CHAURE.FreePdfTool.DirectRowEdit
import CHAURE.FreePdfTool.DirectShapeRowEdit
import CHAURE.FreePdfTool.DirectTextEdit
import CHAURE.FreePdfTool.DirectToolMode
import CHAURE.FreePdfTool.FontOption
import CHAURE.FreePdfTool.FontSource
import CHAURE.FreePdfTool.PdfUiState
import CHAURE.FreePdfTool.PendingSave
import CHAURE.FreePdfTool.engine.Granularity
import CHAURE.FreePdfTool.engine.ImagePlacement
import CHAURE.FreePdfTool.engine.ZOrder
import kotlin.math.max

/* ============================== Direct Edit toolbar ============================== */

@Composable
fun DirectToolbar(
    state: PdfUiState,
    onGranularity: (Granularity) -> Unit,
    onOcr: () -> Unit,
    onAddText: () -> Unit,
    onAddImage: () -> Unit,
    onToggleSnap: () -> Unit,
    onToggleMulti: () -> Unit,
    onNudge: (Float, Float) -> Unit,
    onLock: () -> Unit,
    onGroup: () -> Unit,
    onUngroup: () -> Unit,
    onZOrder: (ZOrder) -> Unit,
    onCancelPlacement: () -> Unit,
    onCancelTool: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            tonalElevation = 2.dp,
            shadowElevation = 3.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (g in Granularity.entries) {
                    DirectChip(
                        label = g.short,
                        icon = null,
                        selected = state.granularity == g,
                        onClick = { onGranularity(g) },
                    )
                }
                ToolDividerLight()
                DirectChip(
                    label = if (state.ocrBusy) "Scanning…" else "OCR scan",
                    icon = TablerIcons.Scan,
                    busy = state.ocrBusy,
                    enabled = !state.ocrBusy && state.busy == null,
                    selected = state.pageIndex in state.ocrDonePages,
                    onClick = onOcr,
                )
                DirectChip(
                    label = "Add text",
                    icon = TablerIcons.Writing,
                    selected = state.placingText,
                    enabled = state.busy == null,
                    onClick = onAddText,
                )
                DirectChip(
                    label = "Add image",
                    icon = TablerIcons.Photo,
                    selected = state.placingImage,
                    enabled = state.busy == null,
                    onClick = onAddImage,
                )
                DirectChip(
                    label = "Snap 8 pt",
                    icon = TablerIcons.GridDots,
                    selected = state.snapGrid,
                    onClick = onToggleSnap,
                )
                DirectChip(
                    label = "Multi-select",
                    icon = TablerIcons.Select,
                    selected = state.multiSelect,
                    onClick = onToggleMulti,
                )
                ToolDividerLight()
                val canNudge = state.busy == null && state.selectedObjectIds.isNotEmpty() &&
                    !state.selectedObjectIds.all { it in state.lockedIds }
                NudgePad(enabled = canNudge, onNudge = onNudge)
                DirectChip(
                    label = if (state.lockedIds.isEmpty()) "Lock" else "Lock / unlock",
                    icon = TablerIcons.Lock,
                    selected = state.selectedObjectIds.isNotEmpty() &&
                        state.selectedObjectIds.all { it in state.lockedIds },
                    onClick = onLock,
                )
                DirectChip(
                    label = "Group",
                    icon = TablerIcons.LayersUnion,
                    onClick = onGroup,
                )
                DirectChip(
                    label = "Ungroup",
                    icon = TablerIcons.LayersSubtract,
                    onClick = onUngroup,
                )
                ZOrderMenu(onZOrder)
            }
        }
        if (state.placingText) {
            HintStrip(
                text = "Tap on the page where the new text should start",
                actionLabel = "Cancel",
                onAction = onCancelPlacement,
            )
        } else if (state.placingImage) {
            HintStrip(
                text = "Tap on the page where the image should be placed",
                actionLabel = "Cancel",
                onAction = onCancelPlacement,
            )
        } else if (state.toolMode != DirectToolMode.NONE) {
            val label = when (state.toolMode) {
                DirectToolMode.MOVE -> "move"
                DirectToolMode.RESIZE -> "resize (drag right/down to grow, left/up to shrink)"
                DirectToolMode.ROTATE -> "rotate around the selection centre"
                DirectToolMode.NONE -> ""
            }
            HintStrip(
                text = "Drag anywhere on the page to $label",
                actionLabel = "Done",
                onAction = onCancelTool,
            )
        }
    }
}

// Four-way 1 pt nudge pad. Offsets are in PDF points (x right, y up).
@Composable
private fun NudgePad(enabled: Boolean, onNudge: (Float, Float) -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.height(34.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NudgeButton(TablerIcons.ArrowLeft, "Nudge left 1 pt", enabled) { onNudge(-1f, 0f) }
            NudgeButton(TablerIcons.ArrowUp, "Nudge up 1 pt", enabled) { onNudge(0f, 1f) }
            NudgeButton(TablerIcons.ArrowDown, "Nudge down 1 pt", enabled) { onNudge(0f, -1f) }
            NudgeButton(TablerIcons.ArrowRight, "Nudge right 1 pt", enabled) { onNudge(1f, 0f) }
        }
    }
}

@Composable
private fun NudgeButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(32.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(16.dp),
            tint = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
        )
    }
}

@Composable
private fun ZOrderMenu(onZOrder: (ZOrder) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        DirectChip(
            label = "Arrange",
            icon = TablerIcons.Stack2,
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ZOrderItem("Bring forward", TablerIcons.ArrowUp) { expanded = false; onZOrder(ZOrder.FORWARD) }
            ZOrderItem("Send backward", TablerIcons.ArrowDown) { expanded = false; onZOrder(ZOrder.BACKWARD) }
            HorizontalDivider()
            ZOrderItem("Bring to front", TablerIcons.ArrowBarUp) { expanded = false; onZOrder(ZOrder.FRONT) }
            ZOrderItem("Send to back", TablerIcons.ArrowBarDown) { expanded = false; onZOrder(ZOrder.BACK) }
        }
    }
}

@Composable
private fun ZOrderItem(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        onClick = onClick,
    )
}

@Composable
private fun HintStrip(text: String, actionLabel: String, onAction: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(TablerIcons.CursorText, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun ToolDividerLight() {
    Box(
        Modifier
            .padding(horizontal = 2.dp)
            .width(1.dp)
            .height(20.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

// Compact pill button used across the Direct Edit toolbars.
@Composable
private fun DirectChip(
    label: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    selected: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        color = bg,
        contentColor = fg,
        border = BorderStroke(
            1.dp,
            if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.height(34.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
            } else if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/* ============================== Floating context toolbar ============================== */

@Composable
fun DirectContextBar(
    hasSelection: Boolean,
    selectionLocked: Boolean,
    hasClipboard: Boolean,
    toolMode: DirectToolMode,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onPaste: () -> Unit,
    onDuplicate: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onResize: () -> Unit,
    onRotate: () -> Unit,
    onProperties: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canEdit = hasSelection && !selectionLocked
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            ContextAction("Edit", TablerIcons.Pencil, enabled = canEdit, toggled = false, onClick = onEdit)
            ContextAction("Copy", TablerIcons.Copy, enabled = canEdit, toggled = false, onClick = onCopy)
            ContextAction("Cut", TablerIcons.Cut, enabled = canEdit, toggled = false, onClick = onCut)
            ContextAction("Paste", TablerIcons.Clipboard, enabled = hasClipboard, toggled = false, onClick = onPaste)
            ContextAction("Duplicate", TablerIcons.FilePlus, enabled = canEdit, toggled = false, onClick = onDuplicate)
            ContextAction("Move", TablerIcons.DragDrop, enabled = canEdit, toggled = toolMode == DirectToolMode.MOVE, onClick = onMove)
            ContextAction("Resize", TablerIcons.Resize, enabled = canEdit, toggled = toolMode == DirectToolMode.RESIZE, onClick = onResize)
            ContextAction("Rotate", TablerIcons.Rotate, enabled = canEdit, toggled = toolMode == DirectToolMode.ROTATE, onClick = onRotate)
            ContextAction("Delete", TablerIcons.Trash, enabled = canEdit, toggled = false, onClick = onDelete)
            ContextAction("Properties", TablerIcons.Adjustments, enabled = canEdit, toggled = false, onClick = onProperties)
        }
    }
}

@Composable
private fun ContextAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    toggled: Boolean,
    onClick: () -> Unit,
) {
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.34f)
        toggled -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = if (toggled) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        contentColor = fg,
        modifier = Modifier.height(50.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(19.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/* ============================== Text edit sheet ============================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectTextEditSheet(
    edit: DirectTextEdit,
    fonts: List<FontOption>,
    onApply: (text: String, fontSize: Float, colorArgb: Int, keepFont: Boolean, fallbackFontId: String?) -> Unit,
    onImportFont: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(edit) { mutableStateOf(edit.text) }
    var sizeText by remember(edit) { mutableStateOf(fmtNum(edit.fontSize)) }
    var colorHex by remember(edit) { mutableStateOf(argbHex(edit.colorArgb)) }
    var keepFont by remember(edit) { mutableStateOf(edit.keepFont) }
    var fontId by remember(edit) {
        mutableStateOf(
            edit.fallbackFontId?.takeIf { it != AUTO_FONT_ID }
                ?: fonts.firstOrNull { it.id == "bundled:LiberationSans-Regular" }?.id
                ?: fonts.firstOrNull()?.id
                ?: AUTO_FONT_ID,
        )
    }
    var error by remember(edit) { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (edit.isOcr) "Edit OCR word" else "Edit text",
                style = MaterialTheme.typography.titleLarge,
            )
            val subtitle = buildString {
                if (edit.isOcr) {
                    append("Scanned word patched with real typeset text")
                } else {
                    if (edit.lineCount > 1) append("Paragraph · ${edit.lineCount} lines")
                    else append("Text object")
                    if (!edit.fontName.isNullOrBlank()) append(" · ${edit.fontName}")
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = text,
                onValueChange = { text = it; error = null },
                label = { Text(if (edit.lineCount > 1) "Text (one line per paragraph line)" else "Text") },
                minLines = if (edit.lineCount > 1) 3 else 1,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!edit.isOcr && edit.lineCount > 1) {
                Text(
                    "Line 1 of the text replaces the top line of the paragraph, line 2 the next, and so on. Extra lines fold into the last line; leave a line empty to clear it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = sizeText,
                    onValueChange = { sizeText = it; error = null },
                    label = { Text("Font size (pt)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = colorHex,
                    onValueChange = { colorHex = it; error = null },
                    label = { Text("Color #RRGGBB") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.weight(1f),
                )
            }
            ColorSwatches(current = colorHex) { colorHex = it; error = null }

            if (!edit.isOcr) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = keepFont,
                        onCheckedChange = { keepFont = it; error = null },
                    )
                    Column {
                        Text("Keep original font", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Re-uses the PDF's own font bytes. Turn off to substitute a font when the embedded or subset font lacks a glyph.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (edit.isOcr || !keepFont) {
                DirectFontPicker(
                    label = if (edit.isOcr) "Font for the new text" else "Replacement font",
                    options = fonts,
                    selectedId = fontId,
                    onSelect = { fontId = it; error = null },
                    onAddCustom = onImportFont,
                )
            }
            if (edit.isOcr) {
                Text(
                    "The scanned pixels under this word are covered with the sampled background colour and the text is typeset above them, so the new word can be selected, moved and copied like any other text.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = {
                    val size = sizeText.trim().toFloatOrNull()
                    val color = parseArgbHex(colorHex)
                    when {
                        size == null || size <= 0f || size > 720f -> {
                            error = "Enter a font size between 0 and 720 pt"
                        }
                        color == null -> error = "Colour must be #RRGGBB"
                        else -> {
                            error = null
                            onApply(
                                text, size, color,
                                !edit.isOcr && keepFont,
                                if (edit.isOcr || !keepFont) fontId else null,
                            )
                        }
                    }
                }) { Text("Apply") }
            }
        }
    }
}

/* ============================== Properties sheet ============================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectPropertiesSheet(
    edit: DirectPropEdit,
    onApply: (x: Float, y: Float, w: Float, h: Float, colorArgb: Int?) -> Unit,
    onRotate: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var xs by remember(edit) { mutableStateOf(fmtNum(edit.x)) }
    var ys by remember(edit) { mutableStateOf(fmtNum(edit.y)) }
    var ws by remember(edit) { mutableStateOf(fmtNum(edit.w)) }
    var hs by remember(edit) { mutableStateOf(fmtNum(edit.h)) }
    val initialColor = when {
        edit.hasText -> edit.textColorArgb
        edit.hasPath -> edit.fillArgb ?: edit.strokeArgb
        else -> null
    }
    var colorHex by remember(edit) { mutableStateOf(initialColor?.let(::argbHex) ?: "") }
    var error by remember(edit) { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = edit.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Position and size in PDF points (origin bottom-left). Change X / Y to move; change W / H to resize from the bottom-left corner.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DirectNumberField("X", xs, { xs = it; error = null }, Modifier.weight(1f))
                DirectNumberField("Y", ys, { ys = it; error = null }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DirectNumberField("W", ws, { ws = it; error = null }, Modifier.weight(1f))
                DirectNumberField("H", hs, { hs = it; error = null }, Modifier.weight(1f))
            }
            // Exact quarter turns around the selection centre, applied as their
            // own undoable edit (the sheet closes so the new bounds show up).
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { onRotate(-90f) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(TablerIcons.Rotate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Rotate −90°", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onRotate(90f) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(TablerIcons.RotateClockwise, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Rotate +90°", maxLines = 1)
                }
            }
            if (edit.colorEnabled) {
                OutlinedTextField(
                    value = colorHex,
                    onValueChange = { colorHex = it; error = null },
                    label = { Text(if (edit.hasText) "Text color #RRGGBB" else "Fill & stroke color #RRGGBB") },
                    singleLine = true,
                    placeholder = { Text("unchanged") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth(),
                )
                ColorSwatches(current = colorHex) { colorHex = it; error = null }
                Text(
                    "Leave the colour blank to keep it unchanged. Images and scanned OCR words keep their pixels; move, resize, rotate, copy or delete those instead.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (edit.hasOcr) {
                Text(
                    "OCR words are scanned pixels. Geometry is applied by re-typesetting the word; use Edit to change its text.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (edit.hasImage) {
                Text(
                    "Raster images keep their pixels: position, size and rotation can be changed, colours cannot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = {
                    val x = xs.trim().toFloatOrNull()
                    val y = ys.trim().toFloatOrNull()
                    val w = ws.trim().toFloatOrNull()
                    val h = hs.trim().toFloatOrNull()
                    val trimmedColor = colorHex.trim()
                    val parsedColor = if (trimmedColor.isEmpty()) null else parseArgbHex(trimmedColor)
                    when {
                        x == null || y == null || w == null || h == null -> error = "X, Y, W and H must be numbers"
                        w < 1f || h < 1f -> error = "Width and height must be at least 1 pt"
                        edit.colorEnabled && trimmedColor.isNotEmpty() && parsedColor == null ->
                            error = "Colour must be #RRGGBB or empty"
                        else -> {
                            val colorArg = if (edit.colorEnabled && parsedColor != null && parsedColor != initialColor) parsedColor else null
                            error = null
                            onApply(x, y, w, h, colorArg)
                        }
                    }
                }) { Text("Apply") }
            }
        }
    }
}

/* ============================== Table row sheet ============================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectRowEditSheet(
    edit: DirectRowEdit,
    onApply: (List<String>) -> Unit,
    onInsertRow: (cells: List<String>, above: Boolean) -> Unit,
    onDeleteRow: () -> Unit,
    onDuplicateRow: () -> Unit,
    onDismiss: () -> Unit,
) {
    var cells by remember(edit) { mutableStateOf(edit.cells) }
    var insertAbove by remember(edit) { mutableStateOf<Boolean?>(null) }
    var newCells by remember(edit) { mutableStateOf<List<String>>(emptyList()) }
    var insertError by remember(edit) { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val rowNo = edit.rowIndex + 1
    val total = max(edit.tableRowCount, rowNo)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val above = insertAbove
            if (above == null) {
                Text(
                    text = "Table row $rowNo of $total",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    "Edit any cell and apply. “Duplicate below” copies this row under it, “Insert above / below” adds a new row, and “Delete row” removes this one — rows below shift by one row pitch each time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                cells.forEachIndexed { i, value ->
                    OutlinedTextField(
                        value = value,
                        onValueChange = { newValue ->
                            cells = cells.toMutableList().also { it[i] = newValue }
                        },
                        label = { Text("Column ${i + 1}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (cells.isEmpty()) {
                    Text(
                        "This row has no detected cell positions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onDuplicateRow,
                        enabled = edit.cells.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(TablerIcons.FilePlus, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Duplicate below", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onDeleteRow,
                        enabled = edit.tableRowCount != 1 && edit.cells.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            TablerIcons.Trash,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (edit.tableRowCount != 1) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Delete row", maxLines = 1)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            newCells = List(edit.cells.size) { "" }
                            insertError = null
                            insertAbove = true
                        },
                        enabled = edit.cells.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(TablerIcons.RowInsertTop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Insert above", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            newCells = List(edit.cells.size) { "" }
                            insertError = null
                            insertAbove = false
                        },
                        enabled = edit.cells.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(TablerIcons.RowInsertBottom, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Insert below", maxLines = 1)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = { onApply(cells) }) { Text("Apply cells") }
                }
            } else {
                Text(
                    text = if (above) "New row above row $rowNo" else "New row below row $rowNo",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    "Type the cells of the new row. At least one cell must have text; filling two or more columns is the most reliable. The new row is typeset in each column's own font and colour.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                newCells.forEachIndexed { i, value ->
                    OutlinedTextField(
                        value = value,
                        onValueChange = { newValue ->
                            newCells = newCells.toMutableList().also { it[i] = newValue }
                            insertError = null
                        },
                        label = { Text("New column ${i + 1}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    "Rows below and horizontal rules shift by one row pitch to make room. Vertical rules are not resized (same limitation as duplicate/delete row).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                insertError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    TextButton(onClick = {
                        insertAbove = null
                        insertError = null
                    }) { Text("Back") }
                    Button(onClick = {
                        if (newCells.none { it.isNotBlank() }) {
                            insertError = "Enter at least one cell value"
                        } else {
                            insertError = null
                            onInsertRow(newCells, above)
                        }
                    }) { Text("Insert row") }
                }
            }
        }
    }
}

/* ============================== Add text sheet ============================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectAddTextSheet(
    add: DirectAddText,
    fonts: List<FontOption>,
    onApply: (text: String, fontSize: Float, colorArgb: Int, fontId: String?, rotationDeg: Float) -> Unit,
    onImportFont: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(add) { mutableStateOf("") }
    var sizeText by remember(add) { mutableStateOf("16") }
    var colorHex by remember(add) { mutableStateOf("#000000") }
    var rotationText by remember(add) { mutableStateOf("0") }
    var fontId by remember(add) {
        mutableStateOf(
            fonts.firstOrNull { it.id == "bundled:LiberationSans-Regular" }?.id
                ?: fonts.firstOrNull()?.id
                ?: AUTO_FONT_ID,
        )
    }
    var error by remember(add) { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Add text", style = MaterialTheme.typography.titleLarge)
            Text(
                text = "Bottom-left of the first line at X ${fmtNum(add.x)}, Y ${fmtNum(add.y)} pt. Rotation is in degrees, counter-clockwise.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; error = null },
                label = { Text("Text") },
                minLines = 2,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = sizeText,
                    onValueChange = { sizeText = it; error = null },
                    label = { Text("Font size (pt)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = rotationText,
                    onValueChange = { rotationText = it; error = null },
                    label = { Text("Rotation °") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                value = colorHex,
                onValueChange = { colorHex = it; error = null },
                label = { Text("Color #RRGGBB") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth(),
            )
            ColorSwatches(current = colorHex) { colorHex = it; error = null }
            DirectFontPicker(
                label = "Font",
                options = fonts,
                selectedId = fontId,
                onSelect = { fontId = it; error = null },
                onAddCustom = onImportFont,
            )
            Text(
                "The chosen font is embedded in the PDF when it is not already present. Use “Add custom font” to import your own TTF / OTF file.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = {
                    val size = sizeText.trim().toFloatOrNull()
                    val rot = rotationText.trim().toFloatOrNull()
                    val color = parseArgbHex(colorHex)
                    when {
                        text.trim().isEmpty() -> error = "Enter some text"
                        size == null || size <= 0f || size > 720f -> error = "Enter a font size between 0 and 720 pt"
                        rot == null -> error = "Rotation must be a number"
                        color == null -> error = "Colour must be #RRGGBB"
                        else -> {
                            error = null
                            onApply(text.trimEnd(), size, color, fontId, rot)
                        }
                    }
                }) { Text("Add") }
            }
        }
    }
}

/* ============================== Add image sheet ============================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectAddImageSheet(
    add: DirectAddImage,
    onApply: (x: Float, y: Float, w: Float, h: Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var xs by remember(add) { mutableStateOf(fmtNum(add.x)) }
    var ys by remember(add) { mutableStateOf(fmtNum(add.y)) }
    var ws by remember(add) { mutableStateOf(fmtNum(add.w)) }
    var hs by remember(add) { mutableStateOf(fmtNum(add.h)) }
    var lockAspect by remember(add) { mutableStateOf(true) }
    var error by remember(add) { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val aspect = add.aspect

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Add image", style = MaterialTheme.typography.titleLarge)
            Text(
                "${add.pxW} × ${add.pxH} px · page area ${fmtNum(add.pageMinX)}, ${fmtNum(add.pageMinY)} to ${fmtNum(add.pageMinX + add.pageW)}, ${fmtNum(add.pageMinY + add.pageH)} pt. X / Y is the bottom-left corner of the image on the page; W / H is its printed size in PDF points.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val preview = add.preview
            if (preview != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                ) {
                    Image(
                        bitmap = preview,
                        contentDescription = "Selected image preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .padding(6.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DirectNumberField("X", xs, { xs = it; error = null }, Modifier.weight(1f))
                DirectNumberField("Y", ys, { ys = it; error = null }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DirectNumberField(
                    label = "W",
                    value = ws,
                    onValueChange = {
                        ws = it
                        error = null
                        if (lockAspect) {
                            val wv = it.trim().toFloatOrNull()
                            if (wv != null && wv > 0f) hs = fmtNum(ImagePlacement.lockedHeight(wv, aspect))
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                DirectNumberField(
                    label = "H",
                    value = hs,
                    onValueChange = {
                        hs = it
                        error = null
                        if (lockAspect) {
                            val hv = it.trim().toFloatOrNull()
                            if (hv != null && hv > 0f) ws = fmtNum(ImagePlacement.lockedWidth(hv, aspect))
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = lockAspect, onCheckedChange = { lockAspect = it })
                Spacer(Modifier.width(4.dp))
                Text(
                    "Lock aspect ratio (${fmtNum(aspect)})",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "The picture is embedded into the PDF as an image — after placing, select it to move, resize, rotate, copy or delete it. Photos are stored as JPEG, images with transparency are stored losslessly.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = {
                    val x = xs.trim().toFloatOrNull()
                    val y = ys.trim().toFloatOrNull()
                    val w = ws.trim().toFloatOrNull()
                    val h = hs.trim().toFloatOrNull()
                    when {
                        x == null || y == null || w == null || h == null ->
                            error = "X, Y, W and H must be numbers"
                        !ImagePlacement.validBounds(x, y, w, h) ->
                            error = "Width and height must be between 1 and 5000 pt"
                        else -> {
                            error = null
                            onApply(x, y, w, h)
                        }
                    }
                }) { Text("Place image") }
            }
        }
    }
}

/* ============================== Shape row sheet ============================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectShapeRowSheet(
    edit: DirectShapeRowEdit,
    onDuplicateAbove: () -> Unit,
    onDuplicateBelow: () -> Unit,
    onDeleteRow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val rowNo = edit.rowIndex + 1
    val total = max(edit.rowCount, rowNo)
    val singular = if (edit.kindLabel == "Circles") "Circle" else "Ellipse"

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "$singular row $rowNo of $total",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "${edit.shapesInRow} vector ${edit.kindLabel.lowercase()} on this row · centre Y ${fmtNum(edit.rowBounds.centerY)} pt · row width ${fmtNum(edit.rowBounds.width)} pt",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Rows are circles / ellipses whose centres line up horizontally. “Copy above / below” duplicates this row's shapes and moves the other shape rows to make room; “Delete row” removes this row's shapes and pulls the rows below up.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onDuplicateAbove,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(TablerIcons.RowInsertTop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy above", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onDuplicateBelow,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(TablerIcons.RowInsertBottom, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy below", maxLines = 1)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text("Close") }
                OutlinedButton(onClick = onDeleteRow) {
                    Icon(
                        TablerIcons.Trash,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Delete row")
                }
            }
            Text(
                "Works on vector ${edit.kindLabel.lowercase()} drawn as closed paths. Raster photos, text labels and other shapes on the page are not shifted, and a circle drawn as an image or from arcs other than cubic Béziers is not detected as a circle row.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/* ============================== Save warning dialog ============================== */

@Composable
fun SaveWarningDialog(
    pending: PendingSave,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        icon = {
            Icon(
                TablerIcons.AlertTriangle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(pending.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                pending.lines.forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("•", style = MaterialTheme.typography.bodyMedium)
                        Text(line, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Edits are written to a new copy at the location you picked; the file you opened is left untouched.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Save anyway") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel") }
        },
    )
}

/* ============================== Small shared controls ============================== */

@Composable
private fun DirectNumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

private val SWATCHES: List<Int> = listOf(
    0xFF000000.toInt(),
    0xFF424242.toInt(),
    0xFFFFFFFF.toInt(),
    0xFFD32F2F.toInt(),
    0xFFE53935.toInt(),
    0xFFF57C00.toInt(),
    0xFFFBC02D.toInt(),
    0xFF388E3C.toInt(),
    0xFF0097A7.toInt(),
    0xFF1976D2.toInt(),
    0xFF303F9F.toInt(),
    0xFF7B1FA2.toInt(),
    0xFFC2185B.toInt(),
)

@Composable
private fun ColorSwatches(current: String, onPick: (String) -> Unit) {
    val cur = parseArgbHex(current)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (argb in SWATCHES) {
            val selected = cur == argb
            val color = Color(argb)
            Box(
                modifier = Modifier
                    .size(if (selected) 30.dp else 26.dp)
                    .border(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = CircleShape,
                    )
                    .padding(3.dp)
                    .background(color, CircleShape)
                    .clickable { onPick(argbHex(argb)) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DirectFontPicker(
    label: String,
    options: List<FontOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onAddCustom: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = options.firstOrNull { it.id == selectedId }
    val text = selected?.let(::fontOptionLabel) ?: if (options.isEmpty()) "No fonts available" else "Choose a font"
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = text,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(fontOptionLabel(opt)) },
                    onClick = { onSelect(opt.id); expanded = false },
                )
            }
            if (options.isNotEmpty()) HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Add custom font…") },
                onClick = { expanded = false; onAddCustom() },
            )
        }
    }
}

private fun fontOptionLabel(o: FontOption): String = when (o.source) {
    FontSource.SYSTEM -> "${o.displayName} (system)"
    FontSource.CUSTOM -> "${o.displayName} (custom)"
    FontSource.BUNDLED -> o.displayName
}

private fun fmtNum(v: Float): String {
    val r = Math.round(v * 100f) / 100f
    return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
}

private fun argbHex(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

private fun parseArgbHex(s: String): Int? {
    val t = s.trim().removePrefix("#")
    if (t.length != 6) return null
    val v = t.toIntOrNull(16) ?: return null
    return (0xFF shl 24) or v
}
