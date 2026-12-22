package CHAURE.FreePdfTool.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
fun InspectorTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    accent: Accent = Accent.TEAL,
    content: @Composable () -> Unit,
) {
    val night = mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && isSystemInDarkTheme())
    val host = LocalContext.current
    val colors = if (Build.VERSION.SDK_INT >= 31 && dynamicColor) {
        if (night) dynamicDarkColorScheme(host) else dynamicLightColorScheme(host)
    } else {
        androidx.compose.runtime.remember(accent, night) { Palettes.scheme(accent, night) }
    }
    MaterialTheme(colorScheme = colors, typography = Typography, content = content)
}
