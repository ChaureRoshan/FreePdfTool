// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.ui

import CHAURE.FreePdfTool.engine.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.TablerIcons
import compose.icons.tablericons.*

private data class VisibleItem(val obj: DrawNode, val indent: Int)

@Composable
fun InspectorPane(page: ParsedPage, expanded: Set<Int>, selectedId: Int?, swatchColors: Map<Int, Int>,
    revealTick: Int, showRaw: Boolean, canDelete: Boolean, dock: Dock, transparent: Boolean,
    onSelect: (Int) -> Unit, onToggleExpand: (Int) -> Unit, onToggleRaw: () -> Unit,
    onToggleDock: () -> Unit, onHideDock: () -> Unit, onToggleTransparent: () -> Unit,
    onDelete: () -> Unit, onEdit: (Int) -> Unit, modifier: Modifier = Modifier) {
    val visible = remember(page, expanded) {
        buildList {
            val pending = ArrayDeque<VisibleItem>()
            fun queue(parent: DrawNode, depth: Int) {
                for (child in parent.children.asReversed()) pending.addLast(VisibleItem(child, depth))
            }
            queue(page.root, 0)
            while (pending.isNotEmpty()) {
                val next = pending.removeLast()
                add(next)
                if (next.obj.id in expanded) queue(next.obj, next.indent + 1)
            }
        }
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(revealTick, page) {
        val position = visible.indexOfFirst { it.obj.id == selectedId }
        if (position != -1) scroll.scrollToItem(position)
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onHideDock) { Icon(TablerIcons.ChevronDown, "Hide inspector") }
            Text("Objects (" + page.leaves.size + ")", Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconToggleButton(showRaw, { onToggleRaw() }) { Icon(TablerIcons.Code, "PDF commands") }
            IconToggleButton(transparent, { onToggleTransparent() }) { Icon(TablerIcons.Droplet, "Transparency") }
            IconButton(onToggleDock) {
                Icon(if (dock == Dock.SIDE) TablerIcons.LayoutBottombar else TablerIcons.LayoutSidebarRight, "Move panel")
            }
            IconButton(onDelete, enabled = canDelete) { Icon(TablerIcons.Trash, "Delete selected object") }
        }
        HorizontalDivider()
        LazyColumn(state = scroll) {
            items(visible, key = { it.obj.id }) { entry ->
                val obj = entry.obj
                val active = obj.id == selectedId
                val bg = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                Row(Modifier.fillMaxWidth().background(bg).clickable { onSelect(obj.id) }
                    .padding(start = (8 + minOf(6,entry.indent) * 10).dp, end = 8.dp)
                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (obj.children.isNotEmpty()) {
                        val open = obj.id in expanded
                        IconButton({ onToggleExpand(obj.id) }, Modifier.size(36.dp)) {
                            Icon(if (open) TablerIcons.ChevronDown else TablerIcons.ChevronRight,
                                if (open) "Collapse" else "Expand")
                        }
                    }
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(obj.label, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(obj.detail, style = MaterialTheme.typography.labelSmall)
                        if (showRaw) Text(obj.raw, fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    (swatchColors[obj.id] ?: obj.colorArgb)?.let {
                        Spacer(Modifier.size(16.dp).background(Color(it), CircleShape))
                    }
                    if (active && obj.kind != NodeKind.GROUP)
                        IconButton({ onEdit(obj.id) }) { Icon(TablerIcons.Edit, "Edit selected object") }
                }
            }
        }
    }
}
