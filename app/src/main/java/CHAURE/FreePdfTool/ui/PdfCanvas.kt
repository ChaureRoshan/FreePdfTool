// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.ui

import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import CHAURE.FreePdfTool.DirectToolMode
import CHAURE.FreePdfTool.DragPreview
import CHAURE.FreePdfTool.Pt
import CHAURE.FreePdfTool.SelectionFrame
import CHAURE.FreePdfTool.engine.HandleId
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

data class LeafRect(val id: Int, val rect: Rect)

private data class SharpTile(val image: ImageBitmap, val src: Rect)

private const val MIN_SCALE = 0.1f
private const val MAX_SCALE = 12f
private const val MAX_TILE_PX = 4096
private const val SETTLE_MS = 150L
private const val GRID_STEP = 8f
private const val MAX_GRID_LINES = 500

// Callbacks from the canvas to the view model while Direct Edit mode is on.
// All coordinates are PDF user-space points.
class DirectCanvasCallbacks(
    val onTap: (Float, Float) -> Unit,
    val onDoubleTap: (Float, Float) -> Unit,
    val onLongPress: (Float, Float) -> Unit,
    val onBeginToolDrag: (Float, Float) -> Boolean,
    val onBeginHandleDrag: (HandleId, Float, Float) -> Boolean,
    val onStartObjectDrag: (Float, Float) -> Boolean,
    val onBeginMove: () -> Boolean,
    val onDragUpdate: (Float, Float) -> Unit,
    val onDragCommit: () -> Unit,
    val onDragCancel: () -> Unit,
    val onUserTransform: () -> Unit,
)

@Composable
fun PdfCanvas(
    bitmap: ImageBitmap,
    pageIndex: Int,
    scaleState: MutableState<Float>,
    offsetState: MutableState<Offset>,
    leaves: List<LeafRect>,
    selectedRect: Rect?,
    highlightColor: Color,
    backdropColor: Color,
    runBoxes: List<LeafRect>,
    editingRunId: Int?,
    textBoxColor: Color,
    onEditRun: (Int) -> Unit,
    debugRows: List<Pair<String, String>> = emptyList(),
    fitMode: FitMode,
    onUserTransform: () -> Unit,
    onSelect: (Int?) -> Unit,
    renderTile: (suspend (pageIndex: Int, src: Rect, outW: Int, outH: Int) -> ImageBitmap?)? = null,
    modifier: Modifier = Modifier,
    // Direct Edit mode (off = the original inspector selection behavior)
    directMode: Boolean = false,
    pageTransform: PageTransform? = null,
    selectionFrame: SelectionFrame? = null,
    dragPreview: DragPreview? = null,
    snapGrid: Boolean = false,
    directTool: DirectToolMode = DirectToolMode.NONE,
    directCallbacks: DirectCanvasCallbacks? = null,
) {
    BoxWithConstraints(modifier) {
        val screen = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        var scale by scaleState
        var offset by offsetState
        var showDebug by remember { mutableStateOf(false) }
        var sharpTile by remember(bitmap, pageIndex) { mutableStateOf<SharpTile?>(null) }
        val sheet = Rect(Offset.Zero, Size(bitmap.width.toFloat(), bitmap.height.toFloat()))
        val tileSource by rememberUpdatedState(renderTile)
        val resetFit by rememberUpdatedState(onUserTransform)
        val edit by rememberUpdatedState(onEditRun)
        val select by rememberUpdatedState(onSelect)

        LaunchedEffect(screen, bitmap, fitMode) {
            if (screen.isEmpty() || sheet.isEmpty || fitMode == FitMode.NONE) return@LaunchedEffect
            val ratio = if (fitMode == FitMode.HEIGHT) screen.height / sheet.height else screen.width / sheet.width
            val margin = Offset(screen.width - ratio * sheet.width, screen.height - ratio * sheet.height)
            offset = Offset(margin.x.coerceAtLeast(0f), margin.y.coerceAtLeast(0f)) / 2f
            scale = ratio
        }

        LaunchedEffect(screen, bitmap, pageIndex, renderTile != null) {
            snapshotFlow { Pair(scaleState.value, offsetState.value) }.collectLatest { (zoom, origin) ->
                sharpTile = null
                val request = tileSource ?: return@collectLatest
                if (zoom <= 1f) return@collectLatest
                val window = Rect(-origin / zoom, Size(screen.width / zoom, screen.height / zoom))
                val crop = sheet.intersect(window)
                if (crop.width < 1 || crop.height < 1) return@collectLatest
                delay(SETTLE_MS)
                fun pixels(v: Float) = (zoom * v).roundToInt().coerceIn(1, MAX_TILE_PX)
                val preview = request(pageIndex, crop, pixels(crop.width), pixels(crop.height))
                if (preview != null) sharpTile = SharpTile(preview, crop)
            }
        }

        val density = androidx.compose.ui.platform.LocalDensity.current
        // Handle geometry shared by drawing and hit testing (kept in sync).
        val handleHalfPx = with(density) { 5.dp.toPx() }
        val rotateGapPx = with(density) { 26.dp.toPx() }
        val handleSlopPx = with(density) { 24.dp.toPx() }
        val guideColor = Color(0xFFE5396B)

        val cbState = rememberUpdatedState(directCallbacks)
        val frameState = rememberUpdatedState(selectionFrame)
        val toolState = rememberUpdatedState(directTool)
        val transformState = rememberUpdatedState(pageTransform)

        val gestureMod: Modifier = if (directMode && pageTransform != null) {
            Modifier.pointerInput(bitmap, pageTransform, directMode) {
                val tr = transformState.value ?: return@pointerInput
                handleDirectGestures(
                    transformProvider = { transformState.value ?: tr },
                    scaleState = scaleState,
                    offsetState = offsetState,
                    frameProvider = { frameState.value },
                    toolProvider = { toolState.value },
                    callbacks = { cbState.value },
                    handleHalfPx = handleHalfPx,
                    rotateGapPx = rotateGapPx,
                    handleSlopPx = handleSlopPx,
                )
            }
        } else {
            Modifier.pointerInput(pageIndex, bitmap) {
                detectTransformGestures { anchor, motion, amount, _ ->
                    if (amount == 1f && motion == Offset.Zero) return@detectTransformGestures
                    val pinned = (anchor - offset) / scale
                    val target = (amount * scale).coerceIn(MIN_SCALE, MAX_SCALE)
                    resetFit()
                    scale = target
                    offset = anchor + motion - pinned * target
                }
            }.pointerInput(leaves, runBoxes, pageIndex) {
                detectTapGestures(onTap = { where ->
                    val location = (where - offset) / scale
                    fun pick(boxes: List<LeafRect>) = boxes.asReversed().find { location in it.rect }?.id
                    val span = pick(runBoxes)
                    if (span == null) select(pick(leaves)) else edit(span)
                })
            }
        }

        val toggle = remember { { showDebug = !showDebug } }
        Canvas(Modifier.fillMaxSize().fourFingerTap(toggle).then(gestureMod)) {
            drawRect(backdropColor)
            val zoom = scale
            withTransform({
                translate(left = offset.x, top = offset.y)
                scale(zoom, zoom, Offset.Zero)
            }) {
                drawImage(bitmap)
                sharpTile?.let { detail ->
                    val area = detail.src
                    drawImage(detail.image,
                        dstOffset = IntOffset(area.left.roundToInt(), area.top.roundToInt()),
                        dstSize = IntSize(area.width.roundToInt(), area.height.roundToInt()),
                        filterQuality = FilterQuality.High)
                }
                if (!directMode) {
                    fun marker(area: Rect, color: Color, selected: Boolean) {
                        drawRect(color.copy(alpha = if (selected) .16f else .05f), area.topLeft, area.size)
                        val thickness = (if (selected) 2f else 1f) / zoom
                        drawRect(color, area.topLeft, area.size, style = Stroke(thickness))
                    }
                    runBoxes.forEach { if (it.id != editingRunId) marker(it.rect, textBoxColor.copy(alpha = .55f), false) }
                    selectedRect?.let { marker(it, highlightColor, true) }
                }
            }
            if (directMode && pageTransform != null) {
                drawDirectOverlay(
                    transform = pageTransform,
                    scale = scale,
                    offset = offset,
                    frame = selectionFrame,
                    preview = dragPreview,
                    snapGrid = snapGrid,
                    primary = highlightColor,
                    guideColor = guideColor,
                    handleHalfPx = handleHalfPx,
                    rotateGapPx = rotateGapPx,
                )
            }
        }

        if (showDebug) {
            var stats by remember { mutableStateOf(readMemStats()) }
            LaunchedEffect(Unit) {
                while (true) { delay(1200); stats = readMemStats() }
            }
            val dimensions = sharpTile?.image?.let { IntSize(it.width, it.height) }
            DebugOverlay(bitmap, scale, stats, dimensions, debugRows)
        }
    }
}

/* ============================ Direct-mode gestures ============================ */

private enum class PressKind { PAN, TOOL, HANDLE, BOX, OBJECT }

private data class HandlePoint(val id: HandleId, val pos: Offset)

private fun computeHandles(corners: List<Offset>, rotateGapPx: Float): List<HandlePoint> {
    if (corners.size != 4) return emptyList()
    val bl = corners[0]
    val br = corners[1]
    val tr = corners[2]
    val tl = corners[3]
    val b = Offset((bl.x + br.x) * 0.5f, (bl.y + br.y) * 0.5f)
    val r = Offset((br.x + tr.x) * 0.5f, (br.y + tr.y) * 0.5f)
    val t = Offset((tr.x + tl.x) * 0.5f, (tr.y + tl.y) * 0.5f)
    val l = Offset((tl.x + bl.x) * 0.5f, (tl.y + bl.y) * 0.5f)
    val up = t - b
    val len = up.getDistance()
    val n = if (len > 1e-2f) Offset(up.x / len, up.y / len) else Offset(0f, -1f)
    val rot = t + n * rotateGapPx
    return listOf(
        HandlePoint(HandleId.BL, bl),
        HandlePoint(HandleId.B, b),
        HandlePoint(HandleId.BR, br),
        HandlePoint(HandleId.R, r),
        HandlePoint(HandleId.TR, tr),
        HandlePoint(HandleId.T, t),
        HandlePoint(HandleId.TL, tl),
        HandlePoint(HandleId.L, l),
        HandlePoint(HandleId.ROTATE, rot),
    )
}

private fun pointInPolygon(p: Offset, poly: List<Offset>): Boolean {
    if (poly.size < 3) return false
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[j]
        if ((a.y > p.y) != (b.y > p.y)) {
            val x = (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x
            if (p.x < x) inside = !inside
        }
        j = i
    }
    return inside
}

// One unified pointer state machine for Direct Edit mode: taps, double taps,
// long press, one-finger object/selection/handle drags and pan, plus two-finger
// pinch zoom that cancels any in-progress drag. All deltas that reach the view
// model are PDF-space points.
private suspend fun PointerInputScope.handleDirectGestures(
    transformProvider: () -> PageTransform,
    scaleState: MutableState<Float>,
    offsetState: MutableState<Offset>,
    frameProvider: () -> SelectionFrame?,
    toolProvider: () -> DirectToolMode,
    callbacks: () -> DirectCanvasCallbacks?,
    handleHalfPx: Float,
    rotateGapPx: Float,
    handleSlopPx: Float,
) {
    val tapSlopPx = viewConfiguration.touchSlop
    val doubleTapSlopPx = tapSlopPx * 2f
    val doubleTapMs = viewConfiguration.doubleTapTimeoutMillis
    val longPressMs = viewConfiguration.longPressTimeoutMillis
    var lastTapTime = 0L
    var lastTapPos = Offset.Zero

    fun viewToPdf(p: Offset): Offset {
        val s = scaleState.value
        val o = offsetState.value
        return transformProvider().fromBitmap((p.x - o.x) / s, (p.y - o.y) / s)
    }

    fun viewToPdfDelta(d: Offset): Offset {
        val s = scaleState.value
        return transformProvider().deltaFromBitmap(d.x / s, d.y / s)
    }

    fun viewPoint(p: Pt): Offset {
        val s = scaleState.value
        val o = offsetState.value
        val b = transformProvider().toBitmap(p.x, p.y)
        return Offset(b.x * s + o.x, b.y * s + o.y)
    }

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val cb = callbacks() ?: return@awaitEachGesture
        val downPos = down.position
        val pressPdf = viewToPdf(downPos)
        val frame = frameProvider()
        val tool = toolProvider()
        val frameEditable = frame != null && frame.editable && !frame.locked
        val outlinePts = if (frame != null) frame.outline.map { viewPoint(it) } else emptyList()
        val handles = if (frameEditable && outlinePts.size == 4) computeHandles(outlinePts, rotateGapPx) else emptyList()

        var candidate = PressKind.OBJECT
        var handle: HandleId? = null
        if (frameEditable && tool != DirectToolMode.NONE) {
            candidate = PressKind.TOOL
        } else if (frameEditable) {
            val near = handles.minByOrNull { (it.pos - downPos).getDistanceSquared() }
            if (near != null && (near.pos - downPos).getDistance() <= handleSlopPx) {
                candidate = PressKind.HANDLE
                handle = near.id
            } else if (pointInPolygon(downPos, outlinePts)) {
                candidate = PressKind.BOX
            }
        }

        var dragActive = false
        var panning = false
        var pinchMode = false
        var longPressFired = false
        var moved = false
        var upPos: Offset? = null
        val downWall = SystemClock.uptimeMillis()

        while (true) {
            val maybeEvent: androidx.compose.ui.input.pointer.PointerEvent? = if (
                !moved && !longPressFired && !pinchMode && !dragActive && !panning
            ) {
                val remain = longPressMs - (SystemClock.uptimeMillis() - downWall)
                if (remain > 0) {
                    this.withTimeoutOrNull(remain) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
            } else {
                awaitPointerEvent()
            }
            if (maybeEvent == null) {
                // Long-press timeout elapsed with the finger still down and still.
                longPressFired = true
                if (!moved) cb.onLongPress(pressPdf.x, pressPdf.y)
                continue
            }
            val event = maybeEvent
            val pressedCount = event.changes.count { it.pressed }
            if (pressedCount > 1) {
                if (dragActive) {
                    cb.onDragCancel()
                    dragActive = false
                }
                if (!pinchMode) {
                    pinchMode = true
                    longPressFired = true
                }
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = true)
                if (zoom != 1f || pan != Offset.Zero) {
                    cb.onUserTransform()
                    val s = scaleState.value
                    val o = offsetState.value
                    val ns = (s * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                    offsetState.value = centroid - (centroid - o) * (ns / s) + pan
                    scaleState.value = ns
                }
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
                continue
            }
            if (pinchMode) {
                // One finger lifted after a pinch: swallow the rest of the gesture.
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
                continue
            }
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) {
                if (dragActive) cb.onDragCancel()
                dragActive = false
                break
            }
            if (!change.pressed) {
                if (change.isConsumed) {
                    if (dragActive) cb.onDragCancel()
                    dragActive = false
                } else {
                    upPos = change.position
                }
                break
            }
            val delta = change.position - downPos
            val dist = delta.getDistance()
            if (!moved && dist > tapSlopPx) {
                moved = true
                longPressFired = true
            }
            if (moved && !dragActive && !panning) {
                var started = false
                when (candidate) {
                    PressKind.TOOL -> {
                        started = cb.onBeginToolDrag(pressPdf.x, pressPdf.y)
                    }
                    PressKind.HANDLE -> {
                        started = cb.onBeginHandleDrag(handle ?: HandleId.BR, pressPdf.x, pressPdf.y)
                    }
                    PressKind.BOX -> {
                        started = cb.onBeginMove()
                    }
                    PressKind.OBJECT -> {
                        started = cb.onStartObjectDrag(pressPdf.x, pressPdf.y)
                    }
                    PressKind.PAN -> started = false
                }
                if (started) dragActive = true else panning = true
            }
            if (dragActive) {
                val pd = viewToPdfDelta(delta)
                cb.onDragUpdate(pd.x, pd.y)
                change.consume()
            } else if (panning) {
                val d = change.position - change.previousPosition
                if (d != Offset.Zero) {
                    offsetState.value = offsetState.value + d
                    cb.onUserTransform()
                }
                change.consume()
            }
        }

        when {
            pinchMode -> Unit
            dragActive -> cb.onDragCommit()
            panning -> Unit
            longPressFired -> Unit
            upPos != null -> {
                val up = upPos ?: return@awaitEachGesture
                val pdf = viewToPdf(up)
                val now = SystemClock.uptimeMillis()
                if (now - lastTapTime <= doubleTapMs && (up - lastTapPos).getDistance() <= doubleTapSlopPx) {
                    lastTapTime = 0L
                    cb.onDoubleTap(pdf.x, pdf.y)
                } else {
                    lastTapTime = now
                    lastTapPos = up
                    cb.onTap(pdf.x, pdf.y)
                }
            }
        }
    }
}

/* ============================ Direct-mode overlay ============================ */

private fun DrawScope.drawDirectOverlay(
    transform: PageTransform,
    scale: Float,
    offset: Offset,
    frame: SelectionFrame?,
    preview: DragPreview?,
    snapGrid: Boolean,
    primary: Color,
    guideColor: Color,
    handleHalfPx: Float,
    rotateGapPx: Float,
) {
    fun viewPoint(x: Float, y: Float): Offset {
        val b = transform.toBitmap(x, y)
        return Offset(b.x * scale + offset.x, b.y * scale + offset.y)
    }

    fun viewPoint(p: Pt): Offset = viewPoint(p.x, p.y)

    val crop = transform.cropBounds()
    val hair = 1.dp.toPx()

    // Snap grid: every 8 PDF points, only when the user turned it on.
    if (snapGrid) {
        val gridColor = primary.copy(alpha = 0.10f)
        val step = GRID_STEP
        val x0 = ceil(crop.minX / step) * step
        val y0 = ceil(crop.minY / step) * step
        val cols = ((crop.maxX - x0) / step).toInt() + 1
        val rows = ((crop.maxY - y0) / step).toInt() + 1
        if (cols in 0..MAX_GRID_LINES) {
            var i = 0
            while (i < cols) {
                val x = x0 + i * step
                drawLine(gridColor, viewPoint(x, crop.minY), viewPoint(x, crop.maxY), strokeWidth = hair)
                i++
            }
        }
        if (rows in 0..MAX_GRID_LINES) {
            var i = 0
            while (i < rows) {
                val y = y0 + i * step
                drawLine(gridColor, viewPoint(crop.minX, y), viewPoint(crop.maxX, y), strokeWidth = hair)
                i++
            }
        }
    }

    val outline = preview?.outline ?: frame?.outline
    if (outline == null || outline.isEmpty()) return
    val pts = outline.map { viewPoint(it) }

    // Individual object boxes (only meaningful when more than one box is selected).
    val parts = preview?.parts ?: frame?.parts ?: emptyList()
    if (parts.size > 1) {
        val partColor = primary.copy(alpha = 0.55f)
        for (part in parts) {
            if (part.size < 3) continue
            val path = Path()
            part.forEachIndexed { i, p ->
                val v = viewPoint(p)
                if (i == 0) path.moveTo(v.x, v.y) else path.lineTo(v.x, v.y)
            }
            path.close()
            drawPath(path, partColor, style = Stroke(width = 1.dp.toPx()))
        }
    }

    // Alignment guides shown while dragging.
    if (preview != null) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()), 0f)
        for (gx in preview.guidesX) {
            drawLine(
                guideColor,
                viewPoint(gx, crop.minY),
                viewPoint(gx, crop.maxY),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = dash,
            )
        }
        for (gy in preview.guidesY) {
            drawLine(
                guideColor,
                viewPoint(crop.minX, gy),
                viewPoint(crop.maxX, gy),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = dash,
            )
        }
    }

    // Blue selection box.
    val locked = frame?.locked == true && preview == null
    val boxPath = Path()
    pts.forEachIndexed { i, p -> if (i == 0) boxPath.moveTo(p.x, p.y) else boxPath.lineTo(p.x, p.y) }
    if (pts.size >= 3) boxPath.close()
    val boxColor = if (locked) Color(0xFF9E9E9E) else primary
    if (!locked && pts.size >= 3) drawPath(boxPath, primary.copy(alpha = 0.10f))
    drawPath(
        path = boxPath,
        color = boxColor,
        style = Stroke(
            width = 2.dp.toPx(),
            join = StrokeJoin.Round,
            cap = StrokeCap.Round,
            pathEffect = if (locked) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f) else null,
        ),
    )

    // Handles + rotate grip (not on locked boxes).
    val editable = frame?.editable == true && !(frame.locked && preview == null)
    if (editable && pts.size == 4) {
        val handles = computeHandles(pts, rotateGapPx)
        // Stem from top-edge midpoint to the rotate handle.
        val topMid = handles.first { it.id == HandleId.T }.pos
        val rot = handles.first { it.id == HandleId.ROTATE }.pos
        drawLine(primary, topMid, rot, strokeWidth = 1.5.dp.toPx())
        for (h in handles) {
            if (h.id == HandleId.ROTATE) {
                drawCircle(Color.White, radius = handleHalfPx + 1.dp.toPx(), center = h.pos)
                drawCircle(primary, radius = handleHalfPx, center = h.pos)
                drawCircle(primary.copy(alpha = 0.35f), radius = handleHalfPx * 0.45f, center = h.pos)
            } else {
                val r = handleHalfPx + 1.5.dp.toPx()
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(h.pos.x - r, h.pos.y - r),
                    size = Size(r * 2f, r * 2f),
                    cornerRadius = CornerRadius(2.5.dp.toPx()),
                )
                drawRoundRect(
                    color = primary,
                    topLeft = Offset(h.pos.x - r, h.pos.y - r),
                    size = Size(r * 2f, r * 2f),
                    cornerRadius = CornerRadius(2.5.dp.toPx()),
                    style = Stroke(width = 1.8.dp.toPx()),
                )
            }
        }
    }

    // Live size / angle read-out while dragging.
    if (preview != null) {
        val pdfBounds = previewBounds(preview)
        val text = if (preview.rotationDeg != null) {
            formatAngle(preview.rotationDeg)
        } else {
            "${formatPt(pdfBounds.first)} × ${formatPt(pdfBounds.second)} pt"
        }
        val left = pts.minOf { it.x }
        val top = pts.minOf { it.y }
        val padH = 8.dp.toPx()
        val padV = 4.dp.toPx()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 12.dp.toPx()
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val tw = paint.measureText(text)
        val th = paint.textSize
        var bx = left
        var by = top - th - padV * 2f - 10.dp.toPx()
        if (by < 4.dp.toPx()) by = pts.maxOf { it.y } + 10.dp.toPx()
        bx = bx.coerceIn(4.dp.toPx(), (size.width - tw - padH * 2f - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()))
        by = by.coerceIn(4.dp.toPx(), (size.height - th - padV * 2f - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()))
        drawRoundRect(
            color = primary,
            topLeft = Offset(bx, by),
            size = Size(tw + padH * 2f, th + padV * 2f),
            cornerRadius = CornerRadius(6.dp.toPx()),
        )
        val baseline = by + padV + th * 0.82f
        drawContext.canvas.nativeCanvas.drawText(text, bx + padH, baseline, paint)
    }
}

private fun previewBounds(p: DragPreview): Pair<Float, Float> {
    if (p.outline.isEmpty()) return 0f to 0f
    val minX = p.outline.minOf { it.x }
    val maxX = p.outline.maxOf { it.x }
    val minY = p.outline.minOf { it.y }
    val maxY = p.outline.maxOf { it.y }
    return (maxX - minX) to (maxY - minY)
}

private fun formatPt(v: Float): String {
    val r = Math.round(v * 10f) / 10f
    return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
}

private fun formatAngle(deg: Float): String {
    val r = Math.round(deg * 10f) / 10f
    return "${if (r > 0) "+" else ""}${if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()}°"
}
