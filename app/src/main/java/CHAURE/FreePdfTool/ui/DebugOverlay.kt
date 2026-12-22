// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.ui

import android.os.Debug
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import java.util.Locale

data class MemStats(val pssMb: Int, val heapUsedMb: Int, val heapMaxMb: Int)

fun readMemStats(): MemStats = with(Runtime.getRuntime()) {
    val mib = 1048576L
    MemStats((Debug.getPss() / 1024).toInt(), ((totalMemory() - freeMemory()) / mib).toInt(),
        (maxMemory() / mib).toInt())
}

@Composable
fun DebugOverlay(bitmap: ImageBitmap, scale: Float, mem: MemStats, tilePx: IntSize? = null,
                 extraRows: List<Pair<String, String>> = emptyList(), modifier: Modifier = Modifier) {
    fun size(w: Int, h: Int) = String.format(Locale.ROOT, "%d × %d  %.1f MiB", w, h, w.toDouble() * h / 262144)
    val summary = buildString {
        appendLine("PSS  " + mem.pssMb + " MiB")
        appendLine("Heap " + mem.heapUsedMb + " / " + mem.heapMaxMb + " MiB")
        appendLine("Page " + size(bitmap.width, bitmap.height))
        appendLine("Tile " + (tilePx?.let { size(it.width, it.height) } ?: "off"))
        append("Zoom " + (scale * 100).toInt() + "%")
        extraRows.forEach { (k, v) -> append("\n" + k + "  " + v) }
    }
    Surface(modifier.padding(10.dp), shape = RoundedCornerShape(10.dp), color = Color(0xDD161822)) {
        Text(summary, Modifier.padding(10.dp), color = Color.White, fontFamily = FontFamily.Monospace,
            fontSize = 12.sp, lineHeight = 17.sp)
    }
}

fun Modifier.fourFingerTap(onTap: () -> Unit): Modifier = pointerInput(onTap) {
    awaitEachGesture {
        val down = awaitFirstDown(false, PointerEventPass.Initial)
        val origins = mutableMapOf(down.id to down.position)
        var reached = false
        var valid = true
        do {
            val frame = awaitPointerEvent(PointerEventPass.Initial)
            val count = frame.changes.count { it.pressed }
            reached = reached || count == 4
            for (touch in frame.changes) {
                val anchor: Offset = origins.getOrPut(touch.id) { touch.position }
                if (touch.uptimeMillis - down.uptimeMillis > 500 ||
                    (touch.position - anchor).getDistance() > 40.dp.toPx()) valid = false
                if (reached) touch.consume()
            }
        } while (count > 0)
        if (valid && reached && origins.size == 4) onTap()
    }
}
