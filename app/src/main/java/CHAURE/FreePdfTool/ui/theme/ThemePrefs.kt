package CHAURE.FreePdfTool.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

enum class ThemeMode(val label: String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark")
}

enum class Accent(val label: String) {
    TEAL("Teal"), BLUE("Blue"), VIOLET("Violet"), GREEN("Green"), AMBER("Amber")
}

private data class Appearance(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val dynamic: Boolean = true,
    val accent: Accent = Accent.TEAL,
)

@Stable
class ThemeState(private val storage: SharedPreferences) {
    private var selection by mutableStateOf(restore())
    val mode get() = selection.mode
    val dynamic get() = selection.dynamic
    val accent get() = selection.accent

    private fun restore(): Appearance {
        val saved = storage.all
        val defaults = Appearance()
        return Appearance(
            ThemeMode.entries.find { it.name == saved["mode"] } ?: defaults.mode,
            saved["dynamic"] as? Boolean ?: defaults.dynamic,
            Accent.entries.find { it.name == saved["accent"] } ?: defaults.accent,
        )
    }

    private fun save(next: Appearance) {
        if (next == selection) return
        selection = next
        storage.edit()
            .putBoolean("dynamic", next.dynamic)
            .putString("mode", next.mode.name)
            .putString("accent", next.accent.name)
            .apply()
    }

    fun updateMode(value: ThemeMode) = save(selection.copy(mode = value))
    fun updateDynamic(value: Boolean) = save(selection.copy(dynamic = value))
    fun updateAccent(value: Accent) = save(selection.copy(accent = value))
    fun reset() = save(Appearance())
}

@Composable
fun rememberThemeState(): ThemeState {
    val app = LocalContext.current.applicationContext
    return remember(app) { ThemeState(app.getSharedPreferences("theme_prefs", Context.MODE_PRIVATE)) }
}
