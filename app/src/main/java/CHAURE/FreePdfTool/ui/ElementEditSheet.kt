// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import CHAURE.FreePdfTool.AUTO_FONT_ID
import CHAURE.FreePdfTool.EditTarget
import CHAURE.FreePdfTool.engine.EditRequest

private fun rgbText(value: Int?) = value?.let { (it and 0xffffff).toString(16).padStart(6, '0').uppercase() }.orEmpty()
private fun rgbValue(input: String): Int? {
    val hex = input.trim().removePrefix("#")
    return if (hex.matches(Regex("[a-fA-F0-9]{6}"))) hex.toInt(16) or (255 shl 24) else null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ElementEditSheet(target: EditTarget, onApply: (EditRequest) -> Unit,
                     onImportFont: (Uri) -> Unit, onDismiss: () -> Unit) {
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(onImportFont)
    }
    val caps = target.caps
    val dimensions = listOf(target.x, target.y, target.w, target.h)
    val fields = remember(target.node.id) {
        mutableStateListOf(*dimensions.map { it.toString() }.toTypedArray(),
            rgbText(target.fillArgb), rgbText(target.strokeArgb), target.text.orEmpty())
    }
    var choice by remember(target.node.id) { mutableStateOf<String?>(AUTO_FONT_ID) }
    var menu by remember { mutableStateOf(false) }
    val values = fields.take(4).map { it.trim().replace(',', '.').toFloatOrNull() }
    val labels = listOf("X", "Y", "Width", "Height", "Fill #RRGGBB", "Stroke #RRGGBB", "Text")
    fun invalid(i: Int): Boolean = when (i) {
        in 0..3 -> caps.canGeom && (values[i]?.isFinite() != true ||
            (i >= 2 && dimensions[i] > 0f && (values[i] ?: 0f) <= 0f))
        4, 5 -> fields[i].isNotBlank() && rgbValue(fields[i]) == null
        else -> false
    }
    @Composable fun input(i: Int, modifier: Modifier = Modifier) {
        OutlinedTextField(fields[i], { fields[i] = it }, modifier, label = { Text(labels[i]) },
            isError = invalid(i), singleLine = i != 6)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(target.node.label, style = MaterialTheme.typography.titleLarge, maxLines = 2)
            if (caps.canText) {
                input(6, Modifier.fillMaxWidth())
                val fontLabel = when (choice) {
                    null -> "Original font"
                    AUTO_FONT_ID -> "Automatic fallback"
                    else -> target.fontOptions.find { it.id == choice }?.displayName ?: "Choose font"
                }
                Box {
                    OutlinedButton(onClick = { menu = true }) { Text(fontLabel) }
                    DropdownMenu(menu, { menu = false }, modifier = Modifier.heightIn(max = 300.dp)) {
                        fun pick(value: String?) { choice = value; menu = false }
                        DropdownMenuItem({ Text("Original font") }, { pick(null) })
                        DropdownMenuItem({ Text("Automatic fallback") }, { pick(AUTO_FONT_ID) })
                        target.fontOptions.forEach { face ->
                            DropdownMenuItem({ Text(face.displayName + " · " + face.source.name.lowercase()) }, { pick(face.id) })
                        }
                    }
                }
                TextButton(onClick = { importFile.launch("*/*") }) { Text("Import font") }
            }
            if (caps.canGeom) {
                for (i in listOf(0, 2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    input(i, Modifier.weight(1f))
                    input(i + 1, Modifier.weight(1f))
                }
            }
            if (caps.canFill) input(4, Modifier.fillMaxWidth())
            if (caps.canStroke) input(5, Modifier.fillMaxWidth())
            target.colorSpace?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(enabled = fields.indices.none { invalid(it) }, onClick = {
                    fun number(i: Int) = if (caps.canGeom) values[i] ?: dimensions[i] else dimensions[i]
                    fun ratio(i: Int) = if (dimensions[i] == 0f) 1f else number(i) / dimensions[i]
                    val retype = caps.canText && (fields[6] != target.text.orEmpty() ||
                        (choice != null && choice != AUTO_FONT_ID))
                    onApply(EditRequest(number(0) - target.x, number(1) - target.y, ratio(2), ratio(3),
                        rgbValue(fields[4])?.takeIf { caps.canFill && it != target.fillArgb },
                        rgbValue(fields[5])?.takeIf { caps.canStroke && it != target.strokeArgb },
                        fields[6].takeIf { retype }, choice.takeIf { retype }))
                }) { Text("Apply") }
            }
        }
    }
}
