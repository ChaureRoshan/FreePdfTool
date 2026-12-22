// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.TablerIcons
import compose.icons.tablericons.*

@Composable
fun InspectorToolbar(fileName: String, fullscreen: Boolean, pageIndex: Int, pageCount: Int,
    dirty: Boolean, canUndo: Boolean, canRedo: Boolean, copyText: String?, onCopyText: () -> Unit,
    onFitWidth: () -> Unit, onFitHeight: () -> Unit, onToggleFullscreen: () -> Unit,
    onPrev: () -> Unit, onNext: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit,
    onOpen: () -> Unit, onTools: () -> Unit, onSave: () -> Unit, onSaveAs: () -> Unit,
    onSettings: () -> Unit, directMode: Boolean, onToggleDirect: () -> Unit,
    modifier: Modifier = Modifier) {
    var options by remember { mutableStateOf(false) }
    @Composable fun action(icon: ImageVector, title: String, click: () -> Unit, active: Boolean = true) {
        IconButton(onClick = click, enabled = active) { Icon(icon, title, Modifier.size(21.dp)) }
    }
    Surface(modifier.fillMaxWidth(), tonalElevation = 2.dp) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text((if (dirty) "• " else "") + fileName, Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                action(TablerIcons.Tools, "PDF tools", onTools)
                action(TablerIcons.DeviceFloppy, "Save", onSave, dirty)
                Box {
                    action(TablerIcons.DotsVertical, "File options", { options = true })
                    DropdownMenu(options, { options = false }) {
                        listOf("Open PDF" to onOpen, "Save" to onSave, "Save as" to onSaveAs,
                            FitMode.WIDTH.title to onFitWidth, FitMode.HEIGHT.title to onFitHeight,
                            "Appearance" to onSettings).forEach { (label, task) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { options = false; task() })
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = directMode, onClick = onToggleDirect,
                    label = { Text(if (directMode) "Done" else "Direct edit") })
                if (copyText != null) action(TablerIcons.Copy, "Copy text", onCopyText)
                action(TablerIcons.ChevronLeft, "Previous page", onPrev, pageIndex > 0)
                Text((pageIndex + 1).coerceAtMost(pageCount).toString() + " / " + pageCount)
                action(TablerIcons.ChevronRight, "Next page", onNext, pageIndex + 1 < pageCount)
                action(TablerIcons.ArrowBackUp, "Undo", onUndo, canUndo)
                action(TablerIcons.ArrowForwardUp, "Redo", onRedo, canRedo)
                action(TablerIcons.AspectRatio, "Fit width", onFitWidth)
                action(if (fullscreen) TablerIcons.Minimize else TablerIcons.Maximize,
                    if (fullscreen) "Exit full screen" else "Full screen", onToggleFullscreen)
            }
        }
    }
}
