package CHAURE.FreePdfTool.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

object Palettes {
    private data class Ink(val deep: Color, val bright: Color)

    private val inks = mapOf(
        Accent.TEAL to Ink(Color(0xFF006860), Color(0xFF72E1CF)),
        Accent.BLUE to Ink(Color(0xFF2156AA), Color(0xFFABC9FF)),
        Accent.VIOLET to Ink(Color(0xFF6534BC), Color(0xFFD1B9FF)),
        Accent.GREEN to Ink(Color(0xFF286336), Color(0xFF98E6A8)),
        Accent.AMBER to Ink(Color(0xFF874D00), Color(0xFFFFC279)),
    )

    fun swatch(accent: Accent) = inks.getValue(accent).deep

    fun scheme(accent: Accent, dark: Boolean): androidx.compose.material3.ColorScheme {
        val ink = inks.getValue(accent)
        val paper = if (dark) Color(0xFF17181C) else Color(0xFFFAFAFD)
        val text = if (dark) Color(0xFFF3F3F7) else Color(0xFF191B21)
        val base = if (dark) darkColorScheme() else lightColorScheme()
        val key = if (dark) ink.bright else ink.deep
        return base.copy(
            background = paper, surface = paper, onSurface = text, onBackground = text,
            primary = key, onPrimary = if (dark) Color(0xFF10141C) else Color.White,
            primaryContainer = lerp(paper, key, if (dark) .22f else .14f),
            onPrimaryContainer = text, surfaceTint = key,
            inversePrimary = if (dark) ink.deep else ink.bright,
            secondary = lerp(key, text, .32f),
        )
    }
}
