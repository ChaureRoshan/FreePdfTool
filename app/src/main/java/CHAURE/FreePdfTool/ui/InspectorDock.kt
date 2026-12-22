package CHAURE.FreePdfTool.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun InspectorDock(
    dock: Dock,
    transparent: Boolean,
    sizeDp: Dp,
    onResizePx: (Float) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val bottom = dock == Dock.BOTTOM
    val resize = rememberUpdatedState(onResizePx)
    val panel: @Composable () -> Unit = {
        val hitArea = if (bottom) Modifier.fillMaxWidth().height(24.dp)
            else Modifier.fillMaxHeight().width(24.dp)
        Box(hitArea.pointerInput(dock) {
            if (bottom) {
                detectVerticalDragGestures { event, amount ->
                    event.consume()
                    resize.value(amount)
                }
            } else {
                detectHorizontalDragGestures { event, amount ->
                    event.consume()
                    resize.value(amount)
                }
            }
        }, contentAlignment = Alignment.Center) {
            val grip = if (bottom) Modifier.size(44.dp, 5.dp) else Modifier.size(5.dp, 44.dp)
            Box(grip.background(MaterialTheme.colorScheme.outline, RoundedCornerShape(50)))
        }
        val radius = 18.dp
        Surface(
            modifier = if (bottom) Modifier.fillMaxWidth().height(sizeDp)
                else Modifier.fillMaxHeight().width(sizeDp),
            shape = RoundedCornerShape(topStart = radius,
                topEnd = if (bottom) radius else 0.dp,
                bottomStart = if (bottom) 0.dp else radius, bottomEnd = 0.dp),
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (transparent) .8f else 1f),
            tonalElevation = 3.dp, shadowElevation = 8.dp,
            content = content,
        )
    }
    if (bottom) Column(modifier) { panel() } else Row(modifier) { panel() }
}
