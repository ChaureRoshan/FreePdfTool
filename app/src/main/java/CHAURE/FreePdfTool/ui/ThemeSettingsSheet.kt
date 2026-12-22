package CHAURE.FreePdfTool.ui

import CHAURE.FreePdfTool.ui.theme.*
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeSettingsSheet(theme: ThemeState, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Appearance", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = theme::reset) { Text("Reset") }
            }
            Column(Modifier.selectableGroup()) {
                for (option in ThemeMode.entries) {
                    AppearanceOption(option.label, option == theme.mode) { theme.updateMode(option) }
                }
            }
            HorizontalDivider()
            val supportsWallpaper = Build.VERSION.SDK_INT >= 31
            if (supportsWallpaper) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Use wallpaper colors", Modifier.weight(1f))
                    Switch(checked = theme.dynamic, onCheckedChange = theme::updateDynamic)
                }
            }
            if (!supportsWallpaper || !theme.dynamic) {
                Text("Accent color", style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    for (choice in Accent.entries) {
                        AppearanceOption(choice.label, choice == theme.accent, choice) {
                            theme.updateAccent(choice)
                        }
                    }
                }
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
}

@Composable
private fun AppearanceOption(label: String, active: Boolean, accent: Accent? = null, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(active, role = Role.RadioButton, onClick = select),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (accent != null) Spacer(Modifier.size(22.dp).background(Palettes.swatch(accent), CircleShape))
        Text(label, Modifier.weight(1f))
        RadioButton(selected = active, onClick = null)
    }
}
