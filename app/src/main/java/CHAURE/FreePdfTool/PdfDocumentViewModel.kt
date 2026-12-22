// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.rendering.PDFRenderer
import CHAURE.FreePdfTool.engine.Affine
import CHAURE.FreePdfTool.engine.Bounds
import CHAURE.FreePdfTool.engine.ClipboardContent
import CHAURE.FreePdfTool.engine.ContentStreamEngine
import CHAURE.FreePdfTool.engine.DirectEditEngine
import CHAURE.FreePdfTool.engine.DirectGeometry
import CHAURE.FreePdfTool.engine.DirectResult
import CHAURE.FreePdfTool.engine.DocumentSecurity
import CHAURE.FreePdfTool.engine.DocumentSecurityCheck
import CHAURE.FreePdfTool.engine.DrawNode
import CHAURE.FreePdfTool.engine.EditCaps
import CHAURE.FreePdfTool.engine.EditRequest
import CHAURE.FreePdfTool.engine.EditResult
import CHAURE.FreePdfTool.engine.ElementEditor
import CHAURE.FreePdfTool.engine.Granularity
import CHAURE.FreePdfTool.engine.HandleId
import CHAURE.FreePdfTool.engine.ImagePlacement
import CHAURE.FreePdfTool.engine.NodeKind
import CHAURE.FreePdfTool.engine.OcrWordBox
import CHAURE.FreePdfTool.engine.ParsedPage
import CHAURE.FreePdfTool.engine.PathShape
import CHAURE.FreePdfTool.engine.SemanticKind
import CHAURE.FreePdfTool.engine.SemanticObject
import CHAURE.FreePdfTool.engine.SemanticPage
import CHAURE.FreePdfTool.engine.SemanticReconciler
import CHAURE.FreePdfTool.engine.ShapeRowEditor
import CHAURE.FreePdfTool.engine.TableRegion
import CHAURE.FreePdfTool.engine.TableRowEditor
import CHAURE.FreePdfTool.engine.TextReplacement
import CHAURE.FreePdfTool.engine.TextSlice
import CHAURE.FreePdfTool.engine.TextEditPlanner
import CHAURE.FreePdfTool.engine.TextStructureAnalyzer
import CHAURE.FreePdfTool.engine.ZOrder
import CHAURE.FreePdfTool.engine.collectGroupIds
import CHAURE.FreePdfTool.engine.expandGroups
import CHAURE.FreePdfTool.engine.findNode
import CHAURE.FreePdfTool.tools.AndroidPdf
import CHAURE.FreePdfTool.ui.PageTransform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class PdfDocumentViewModel : ViewModel() {

    var state by mutableStateOf(PdfUiState())
        private set

    private var document: PDDocument? = null
    var parsed: ParsedPage? = null
        private set

    private var pdfRenderer: PdfRenderer? = null

    private var cacheFile: File? = null
    private val renderMutex = Mutex()

    private var fontCatalog: FontCatalog? = null
    private var embeddedFonts = false
    private var embeddedImages = false

    private val undoStack = ArrayDeque<EditSnapshot>()
    private val redoStack = ArrayDeque<EditSnapshot>()
    private var historyBytes = 0L

    // Direct editing runtime state (not all of it needs to trigger Compose).
    private var appContext: Context? = null
    private var clipboard: ClipboardContent? = null
    private var ocrClip: List<OcrWordBox> = emptyList()
    private var clipboardPasteCount = 0
    private val ocrByPage = HashMap<Int, List<OcrWordBox>>()
    private var pageBitmap: Bitmap? = null
    private var dragSession: DragSession? = null
    private var docToken = 0
    private var pendingImage: LoadedImage? = null
    private var pendingSelectBounds: Bounds? = null
    private var pendingSelectPage: Int = -1

    private class LoadedImage(val bitmap: Bitmap, val jpeg: Boolean)

    private fun resetDirectRuntime() {
        clipboard = null
        ocrClip = emptyList()
        clipboardPasteCount = 0
        ocrByPage.clear()
        pageBitmap = null
        dragSession = null
        pendingImage = null
        pendingSelectBounds = null
        pendingSelectPage = -1
    }

    fun open(context: Context, uri: Uri) {
        loadPdf(context, displayName(context, uri)) {
            if (uri.scheme == "file") {
                File(uri.path ?: throw java.io.IOException("Cannot open the selected file")).readBytes()
            } else {
                context.contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Cannot open the selected file" }.readBytes()
                }
            }
        }
    }

    // Used by the in-document Tools Studio when a generated result should
    // become the document currently open in the viewer.
    fun openFile(context: Context, file: File, name: String) {
        loadPdf(context, name.ifBlank { file.name }) { file.readBytes() }
    }

    private fun loadPdf(context: Context, name: String, read: () -> ByteArray) {
        if (state.loading || state.busy != null) return
        val app = context.applicationContext
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            var staged: File? = null
            var opened: PDDocument? = null
            try {
                val session = withContext(Dispatchers.IO) {
                    val bytes = read()
                    val source = File.createTempFile("viewer-", ".pdf", app.cacheDir)
                    staged = source
                    source.writeBytes(bytes)
                    val pdf = PDDocument.load(bytes)
                    opened = pdf
                    require(pdf.numberOfPages > 0) { "PDF has no pages" }
                    Triple(pdf, source, FontCatalog(app))
                }
                renderMutex.withLock {
                    releaseSession()
                    document = session.first
                    cacheFile = session.second
                    opened = null
                    staged = null
                    appContext = app
                    fontCatalog = session.third
                    openRenderer(session.second)
                }
                state = PdfUiState(loading = true, pageCount = session.first.numberOfPages,
                    fileName = name, documentToken = ++docToken)
                renderPage(0)
                state = state.copy(loading = false, hasDocument = state.bitmap != null)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                state = state.copy(error = e.message ?: "Unable to open PDF", loading = false)
            } finally {
                runCatching { opened?.close() }
                staged?.delete()
            }
        }
    }

    // In-memory snapshot of the currently open PDF (including pending edits
    // and Direct Edit changes) so in-document tools can consume it as input.
    suspend fun snapshotBytes(): ByteArray? = withContext(Dispatchers.IO) {
        val doc = document ?: return@withContext null
        try {
            renderMutex.withLock {
                val out = java.io.ByteArrayOutputStream()
                doc.save(out)
                out.toByteArray()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "snapshot failed", t)
            null
        }
    }

    fun showPage(index: Int) {
        val doc = document ?: return
        if (index < 0 || index >= doc.numberOfPages || index == state.pageIndex) return
        if (state.busy != null) return
        viewModelScope.launch {
            state = state.copy(
                busy = "Loading page", toolMode = DirectToolMode.NONE,
                placingText = false, placingImage = false, textEdit = null, propEdit = null, rowEdit = null,
                shapeRowEdit = null, addText = null, addImage = null,
                selectedObjectIds = emptyList(), multiSelect = false, drag = null,
            )
            dragSession = null
            pendingImage = null
            pendingSelectBounds = null
            pendingSelectPage = -1
            renderPage(index, keepSelection = false)
            state = state.copy(busy = null, pageIndex = index, selectedObjectIds = emptyList(), toolMode = DirectToolMode.NONE)
        }
    }

    private fun item(id: Int?) = parsed?.root?.let { findNode(it, id) }

    fun select(id: Int?, reveal: Boolean = false) {
        val tick = state.revealTick + if (reveal) 1 else 0
        state = state.copy(revealTick = tick, selectedId = id)
    }

    fun copySelectedText(context: Context) {
        val selected = item(state.selectedId)?.text ?: return
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Selection", selected))
        toast("Text copied")
    }

    fun toggleExpand(id: Int) {
        val nodes = state.expanded.toMutableSet()
        if (!nodes.add(id)) nodes.remove(id)
        state = state.copy(expanded = nodes)
    }

    fun toggleRaw() { state = state.copy(showRaw = state.showRaw.not()) }


    /* ======================= Direct editing ======================= */

    fun setDirectMode(on: Boolean) {
        if (on == state.directMode) return
        state = state.copy(
            directMode = on,
            selectedObjectIds = emptyList(),
            toolMode = DirectToolMode.NONE,
            placingText = false,
            placingImage = false,
            multiSelect = false,
            drag = null,
            textEdit = null, propEdit = null, rowEdit = null, addText = null,
            addImage = null, shapeRowEdit = null,
        )
        dragSession = null
        pendingImage = null
        pendingSelectBounds = null
        pendingSelectPage = -1
    }

    fun setGranularity(g: Granularity) {
        state = state.copy(granularity = g)
    }

    fun toggleSnapGrid() {
        state = state.copy(snapGrid = !state.snapGrid)
    }

    fun toggleMultiSelect() {
        val on = !state.multiSelect
        state = state.copy(multiSelect = on)
        toast(if (on) "Multi-select on: tap objects to add or remove" else "Multi-select off")
    }

    fun setToolMode(mode: DirectToolMode) {
        if (state.busy != null || state.placingText || state.placingImage) return
        state = state.copy(
            toolMode = if (state.toolMode == mode) DirectToolMode.NONE else mode,
            placingText = false,
            placingImage = false,
        )
    }

    fun cancelToolMode() {
        pendingImage = null
        pendingSelectBounds = null
        pendingSelectPage = -1
        state = state.copy(toolMode = DirectToolMode.NONE, placingText = false, placingImage = false)
    }

    private fun toast(message: String, long: Boolean = false) {
        val ctx = appContext ?: return
        Toast.makeText(ctx, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    // What the context toolbar can act on: the expanded selection minus locked
    // objects, split into text, drawing leaves and OCR words.
    private class SelectionPayload(
        val ids: Set<String>,
        val textObjects: List<SemanticObject>,
        val slices: List<TextSlice>,
        val leafObjects: List<SemanticObject>,
        val leafNodes: List<DrawNode>,
        val ocrObjects: List<SemanticObject>,
        val bounds: Bounds?,
    )

    private fun buildPayload(): SelectionPayload? {
        if (state.selectedObjectIds.isEmpty()) return null
        val sem = state.semantic ?: return null
        val parsedPage = parsed ?: return null
        val ids = expandGroups(state.selectedObjectIds.toSet(), state.groups) - state.lockedIds
        if (ids.isEmpty()) return null
        val objs = ids.mapNotNull { sem.byId(it) }
        if (objs.isEmpty()) return null
        val textObjs = objs.filter { it.slices.isNotEmpty() && it.kind != SemanticKind.OCR_WORD }
        val slices = TextEditPlanner.dedupeSlices(textObjs.flatMap { it.slices })
        val leafObjs = objs.filter { it.leafId != null }
        val leafMap = parsedPage.leaves.associateBy { it.id }
        val leafNodes = leafObjs.mapNotNull { leafMap[it.leafId] }
        val ocrObjs = objs.filter { it.kind == SemanticKind.OCR_WORD }
        val bounds = Bounds.unionOf(objs.map { it.bounds })
        if (!bounds.isValid) return null
        return SelectionPayload(ids, textObjs, slices, leafObjs, leafNodes, ocrObjs, bounds)
    }

    // Bounds of other objects the selection can snap to (containers are left
    // out; near-page-size backgrounds and objects overlapping the selection,
    // such as the selected block's own words/lines, are never useful targets).
    private fun snapTargets(selectedIds: Set<String>): List<Bounds> {
        val sem = state.semantic ?: return emptyList()
        val page = state.pageTransform?.cropBounds()
        val pageArea = (page?.area ?: 1f).coerceAtLeast(1f)
        val selObjs = selectedIds.mapNotNull { sem.byId(it) }
        val selBounds = if (selObjs.isEmpty()) null else Bounds.unionOf(selObjs.map { it.bounds })
        val out = ArrayList<Bounds>()
        for (o in sem.objects) {
            if (o.id in selectedIds) continue
            if (o.kind == SemanticKind.TABLE || o.kind == SemanticKind.TABLE_ROW || o.kind == SemanticKind.TABLE_CELL) continue
            val b = o.bounds
            if (b.width <= 0f || b.height <= 0f) continue
            if (b.area >= 0.5f * pageArea) continue
            if (selBounds != null && selBounds.isValid) {
                val iw = min(b.maxX, selBounds.maxX) - max(b.minX, selBounds.minX)
                val ih = min(b.maxY, selBounds.maxY) - max(b.minY, selBounds.minY)
                if (iw > 0f && ih > 0f && iw * ih > 0.25f * b.area) continue
            }
            out.add(b)
        }
        return out
    }

    // Snap targets for the current editable selection (used by the canvas for
    // drags that start on the selection box or in an armed tool mode).
    fun currentSnapTargets(): List<Bounds> {
        val expanded = expandGroups(state.selectedObjectIds.toSet(), state.groups)
        return snapTargets(expanded)
    }

    // What the canvas needs to start a drag on an object that wasn't selected:
    // the object's new selection bounds and the other boxes to snap against.
    fun directDragStart(x: Float, y: Float): DragTarget? {
        if (state.busy != null || state.placingText || state.placingImage) return null
        val sem = state.semantic ?: return null
        val obj = sem.hit(state.granularity, x, y) ?: return null
        if (obj.id in state.lockedIds) {
            state = state.copy(selectedObjectIds = listOf(obj.id))
            return null
        }
        val expanded = expandGroups(state.selectedObjectIds.toSet(), state.groups)
        val next = if (obj.id in expanded) expanded else if (state.multiSelect) {
            expandGroups(expanded + obj.id, state.groups)
        } else {
            expandGroups(setOf(obj.id), state.groups)
        }
        state = state.copy(selectedObjectIds = next.toList(), toolMode = DirectToolMode.NONE)
        val payload = buildPayload() ?: return null
        val b = payload.bounds ?: return null
        return DragTarget(b, snapTargets(next))
    }

    /* --------------------------- selection frame & drags --------------------------- */

    // Outline of the whole selection (including locked members, so a locked
    // object still shows where it is) and the individual boxes inside it.
    // Returned in PDF user space; the canvas maps it to screen coordinates.
    fun selectionFrame(): SelectionFrame? {
        if (state.selectedObjectIds.isEmpty()) return null
        val sem = state.semantic ?: return null
        val ids = expandGroups(state.selectedObjectIds.toSet(), state.groups)
        val objs = ids.mapNotNull { sem.byId(it) }
        if (objs.isEmpty()) return null
        val union = Bounds.unionOf(objs.map { it.bounds })
        if (!union.isValid) return null
        val parts = ArrayList<Bounds>()
        val seen = HashSet<String>()
        for (o in objs) {
            if (o.kind == SemanticKind.TABLE || o.kind == SemanticKind.TABLE_ROW || o.kind == SemanticKind.TABLE_CELL) continue
            val k = boundsKey(o.bounds)
            if (seen.add(k)) parts.add(o.bounds.copy())
        }
        // Only objects that can actually be edited get handles/parts; a plain
        // form XObject or fully locked selection is shown as a locked box.
        val editableObjs = ids.filter { it !in state.lockedIds }.mapNotNull { sem.byId(it) }
        val locked = editableObjs.isEmpty()
        val editable = editableObjs.any {
            it.slices.isNotEmpty() || it.kind == SemanticKind.OCR_WORD ||
                (it.leafId != null && (it.kind == SemanticKind.PATH || it.kind == SemanticKind.IMAGE))
        }
        return SelectionFrame(
            outline = startPolygon(union),
            bounds = union,
            parts = parts.map { startPolygon(it) },
            locked = locked,
            editable = editable,
        )
    }

    private fun boundsKey(b: Bounds): String =
        "${(b.minX * 10).roundToInt()}:${(b.minY * 10).roundToInt()}:${(b.maxX * 10).roundToInt()}:${(b.maxY * 10).roundToInt()}"

    private fun startPolygon(b: Bounds): List<Pt> = listOf(
        Pt(b.minX, b.minY), Pt(b.maxX, b.minY), Pt(b.maxX, b.maxY), Pt(b.minX, b.maxY),
    )

    private fun mapPoly(poly: List<Pt>, m: Affine): List<Pt> =
        poly.map { Pt(m.mapX(it.x, it.y), m.mapY(it.x, it.y)) }

    private fun DragSession.affine(): Affine = when (kind) {
        DragKind.MOVE -> Affine.translate(dx, dy)
        DragKind.RESIZE -> Affine.scaleAbout(sx, sy, ax, ay)
        DragKind.ROTATE -> Affine.rotateAbout(deg, centerX, centerY)
    }

    private fun previewOf(
        s: DragSession,
        guidesX: List<Float> = emptyList(),
        guidesY: List<Float> = emptyList(),
        rotationDeg: Float? = null,
    ): DragPreview {
        val m = s.affine()
        return DragPreview(
            label = when (s.kind) {
                DragKind.MOVE -> "Move"
                DragKind.RESIZE -> "Resize"
                DragKind.ROTATE -> "Rotate"
            },
            outline = mapPoly(startPolygon(s.start), m),
            parts = s.parts.map { mapPoly(startPolygon(it), m) },
            guidesX = guidesX,
            guidesY = guidesY,
            rotationDeg = rotationDeg,
        )
    }

    // Starts a one-finger drag of the current selection. The canvas decides
    // which one from what it hit: a handle (resize/rotate), the selection box
    // (move) or an armed tool mode. Returns false when nothing editable is
    // selected, in which case the canvas pans instead.
    fun beginMoveDrag(): Boolean = beginDrag(DragKind.MOVE, HandleId.BR, 0f, 0f)

    fun beginResizeDrag(handle: HandleId): Boolean = beginDrag(DragKind.RESIZE, handle, 0f, 0f)

    fun beginRotateDrag(pressX: Float, pressY: Float): Boolean =
        beginDrag(DragKind.ROTATE, HandleId.ROTATE, pressX, pressY)

    private fun beginDrag(kind: DragKind, handle: HandleId, pressX: Float, pressY: Float): Boolean {
        if (state.busy != null || state.placingText) return false
        val payload = buildPayload() ?: return false
        val start = payload.bounds ?: return false
        if (payload.slices.isEmpty() && payload.leafNodes.isEmpty() && payload.ocrObjects.isEmpty()) return false
        val ids = expandGroups(state.selectedObjectIds.toSet(), state.groups) - state.lockedIds
        val parts = ArrayList<Bounds>()
        val seen = HashSet<String>()
        for (id in ids) {
            val o = state.semantic?.byId(id) ?: continue
            if (o.kind == SemanticKind.TABLE || o.kind == SemanticKind.TABLE_ROW || o.kind == SemanticKind.TABLE_CELL) continue
            if (seen.add(boundsKey(o.bounds))) parts.add(o.bounds.copy())
        }
        val s = DragSession(
            kind = kind,
            handle = handle,
            start = start.copy(),
            parts = parts,
            others = snapTargets(ids),
            page = pageBoundsNow(),
            centerX = start.centerX,
            centerY = start.centerY,
            pressX = pressX,
            pressY = pressY,
        )
        dragSession = s
        state = state.copy(toolMode = DirectToolMode.NONE, drag = previewOf(s))
        return true
    }

    // Live update while the finger moves. Raw deltas are PDF-space offsets
    // from the drag origin; snapping turns them into the committed delta and
    // the preview's outline/guides are derived from the same numbers so what
    // the user sees is exactly what is applied on release.
    fun updateDrag(rawDx: Float, rawDy: Float) {
        val s = dragSession ?: return
        s.moved = true
        val grid = if (state.snapGrid) DirectGeometry.DEFAULT_GRID else null
        when (s.kind) {
            DragKind.MOVE -> {
                val snap = DirectGeometry.snapMove(s.start, rawDx, rawDy, s.others, s.page, grid)
                s.dx = snap.dx
                s.dy = snap.dy
                state = state.copy(
                    drag = previewOf(s, listOfNotNull(snap.guideX), listOfNotNull(snap.guideY)),
                )
            }
            DragKind.RESIZE -> {
                val r = DirectGeometry.resize(s.start, s.handle, rawDx, rawDy, s.others, s.page, grid)
                s.sx = r.sx
                s.sy = r.sy
                s.ax = r.anchorX
                s.ay = r.anchorY
                state = state.copy(
                    drag = previewOf(s, listOfNotNull(r.guideX), listOfNotNull(r.guideY)),
                )
            }
            DragKind.ROTATE -> {
                val v0x = s.pressX - s.centerX
                val v0y = s.pressY - s.centerY
                val v1x = v0x + rawDx
                val v1y = v0y + rawDy
                val cross = v0x * v1y - v0y * v1x
                val dot = v0x * v1x + v0y * v1y
                val len = hypot(v0x, v0y) * hypot(v1x, v1y)
                val raw = if (len < 1e-3f) 0f
                else Math.toDegrees(atan2(cross, dot).toDouble()).toFloat()
                s.deg = if (len < 1e-3f) 0f else DirectGeometry.rotationMagnet(raw)
                state = state.copy(drag = previewOf(s, rotationDeg = s.deg))
            }
        }
    }

    // Applies the previewed drag as one undoable edit.
    fun commitDrag() {
        val s = dragSession ?: return
        dragSession = null
        if (state.drag != null) state = state.copy(drag = null)
        if (!s.moved) return
        when (s.kind) {
            DragKind.MOVE -> runTransform(TransformSpec.Move(s.dx, s.dy), "Moving")
            DragKind.RESIZE -> runTransform(TransformSpec.Resize(s.sx, s.sy, s.ax, s.ay), "Resizing")
            DragKind.ROTATE -> runTransform(TransformSpec.Rotate(s.deg, s.centerX, s.centerY), "Rotating")
        }
    }

    fun cancelDrag() {
        dragSession = null
        if (state.drag != null) state = state.copy(drag = null)
    }

    // Arms the current selection so a drag anywhere on the page moves, resizes
    // (bottom-right handle) or rotates (around the centre) it. Returns false
    // when nothing editable is selected.
    fun beginToolDrag(pressX: Float, pressY: Float): Boolean = when (state.toolMode) {
        DirectToolMode.MOVE -> beginMoveDrag()
        DirectToolMode.RESIZE -> beginResizeDrag(HandleId.BR)
        DirectToolMode.ROTATE -> {
            // Rotate around the centre starting from a virtual point above the
            // box, so a drag anywhere on the page behaves the same as the handle.
            val b = buildPayload()?.bounds
            if (b == null) false
            else beginRotateDrag(b.centerX, b.maxY + max(b.width, b.height) * 0.25f + 12f)
        }
        DirectToolMode.NONE -> false
    }

    fun directTap(x: Float, y: Float) {
        if (state.busy != null) return
        if (state.placingText) {
            val crop = state.pageTransform?.cropBounds()
            state = state.copy(
                placingText = false,
                addText = DirectAddText(x, y, crop?.width ?: 612f, crop?.height ?: 792f),
            )
            return
        }
        if (state.placingImage) {
            val img = pendingImage
            if (img == null) {
                state = state.copy(placingImage = false)
                toast("Pick the image again")
                return
            }
            val page = pageBoundsNow()
            val b = ImagePlacement.defaultBounds(x, y, page, img.bitmap.width, img.bitmap.height)
            state = state.copy(
                placingImage = false,
                addImage = DirectAddImage(
                    preview = img.bitmap.asImageBitmap(),
                    pxW = img.bitmap.width,
                    pxH = img.bitmap.height,
                    pageMinX = page.minX,
                    pageMinY = page.minY,
                    pageW = page.width,
                    pageH = page.height,
                    x = b.minX,
                    y = b.minY,
                    w = b.width,
                    h = b.height,
                ),
            )
            return
        }
        val sem = state.semantic ?: return
        val obj = sem.hit(state.granularity, x, y)
        if (obj == null) {
            // Taps between objects only clear the selection in single-select
            // mode; with Multi-select on they keep what is already selected.
            if (!state.multiSelect) {
                state = state.copy(selectedObjectIds = emptyList(), toolMode = DirectToolMode.NONE)
            }
            return
        }
        if (state.multiSelect) {
            toggleSelection(obj.id)
            if (state.toolMode != DirectToolMode.NONE) state = state.copy(toolMode = DirectToolMode.NONE)
        } else {
            state = state.copy(selectedObjectIds = listOf(obj.id), toolMode = DirectToolMode.NONE)
        }
    }

    private fun toggleSelection(id: String) {
        val sem = state.semantic ?: return
        val members = expandGroups(setOf(id), state.groups).filter { sem.byId(it) != null }
        if (members.isEmpty()) return
        val cur = state.selectedObjectIds.toMutableList()
        if (cur.containsAll(members)) {
            cur.removeAll(members.toSet())
        } else {
            for (m in members) if (m !in cur) cur.add(m)
        }
        state = state.copy(selectedObjectIds = cur.distinct())
    }

    fun directLongPress(x: Float, y: Float) {
        if (state.busy != null || state.placingText || state.placingImage) return
        val sem = state.semantic ?: return
        val obj = sem.hit(state.granularity, x, y)
        if (obj == null) {
            state = state.copy(multiSelect = true, toolMode = DirectToolMode.NONE)
            toast("Multi-select on: tap objects to add or remove")
            return
        }
        toggleSelection(obj.id)
        state = state.copy(multiSelect = true, toolMode = DirectToolMode.NONE)
        val count = expandGroups(state.selectedObjectIds.toSet(), state.groups).size
        toast("Multi-select on: $count selected")
    }

    fun directDoubleTap(x: Float, y: Float) {
        if (state.busy != null || state.placingText || state.placingImage) return
        val sem = state.semantic ?: return
        val obj = sem.hit(state.granularity, x, y) ?: return
        if (obj.id in state.lockedIds) {
            state = state.copy(selectedObjectIds = listOf(obj.id))
            toast("This object is locked")
            return
        }
        state = state.copy(selectedObjectIds = listOf(obj.id), toolMode = DirectToolMode.NONE)
        if (openRowFor(obj, sem)) return
        if (openShapeRowFor(obj)) return
        when {
            obj.kind == SemanticKind.OCR_WORD -> openTextEditForOcr(obj)
            obj.slices.isNotEmpty() -> openTextEdit(obj)
            else -> openProperties()
        }
    }

    private fun openRowFor(obj: SemanticObject, sem: SemanticPage): Boolean {
        val table = sem.tables.firstOrNull { t -> t.rows.any { it.objectId == obj.id } } ?: return false
        val row = table.rows.firstOrNull { it.objectId == obj.id } ?: return false
        val cols = table.columnBounds.size
            .coerceAtLeast((row.cells.maxOfOrNull { it.colIndex } ?: -1) + 1)
            .coerceAtLeast(1)
        val texts = MutableList(cols) { "" }
        for (c in row.cells) if (c.colIndex in 0 until cols) texts[c.colIndex] = c.text
        state = state.copy(
            selectedObjectIds = listOf(obj.id),
            rowEdit = DirectRowEdit(
                tableId = table.id,
                rowIndex = row.index,
                cells = texts,
                columnBounds = table.columnBounds.map { it.copy() },
                rowBounds = row.bounds.copy(),
                tableRowCount = table.rows.size,
            ),
        )
        return true
    }

    private fun openTextEdit(obj: SemanticObject) {
        val sem = state.semantic ?: return
        val parsedPage = parsed ?: return
        val size = obj.style?.fontSize?.takeIf { it > 0f }
            ?: obj.slices.firstNotNullOfOrNull { s -> findNode(parsedPage.root, s.runId)?.fontSize?.takeIf { f -> f > 0f } }
            ?: max(6f, obj.bounds.height * 0.8f)
        val bg = sampleRegionBackground(obj.bounds)
        val fg = sampleTextColor(obj.bounds, bg) ?: obj.colorArgb ?: obj.style?.colorArgb ?: 0xFF000000.toInt()
        val lineCount = TextEditPlanner.linesFor(sem, obj, parsedPage).size
        state = state.copy(
            textEdit = DirectTextEdit(
                objectId = obj.id,
                text = obj.text,
                fontSize = size,
                colorArgb = fg,
                keepFont = true,
                fallbackFontId = defaultFontId(),
                fontName = obj.style?.fontName,
                isOcr = false,
                bounds = obj.bounds.copy(),
                lineCount = lineCount,
            ),
        )
    }

    private fun openTextEditForOcr(obj: SemanticObject) {
        val bg = sampleRegionBackground(obj.bounds)
        val fg = sampleTextColor(obj.bounds, bg) ?: 0xFF000000.toInt()
        state = state.copy(
            textEdit = DirectTextEdit(
                objectId = obj.id,
                text = obj.text,
                fontSize = max(6f, obj.bounds.height * OCR_FONT_SCALE),
                colorArgb = fg,
                keepFont = false,
                fallbackFontId = defaultFontId(),
                fontName = "OCR patch",
                isOcr = true,
                bounds = obj.bounds.copy(),
                lineCount = 1,
            ),
        )
    }

    fun dismissTextEdit() { state = state.copy(textEdit = null) }
    fun dismissPropEdit() { state = state.copy(propEdit = null) }
    fun dismissRowEdit() { state = state.copy(rowEdit = null) }
    fun dismissAddText() { state = state.copy(addText = null) }
    fun dismissShapeRowEdit() { state = state.copy(shapeRowEdit = null) }

    fun dismissAddImage() {
        pendingImage = null
        state = state.copy(addImage = null)
    }

    // Opens the circle / ellipse row sheet for a vector shape leaf. Only real
    // circle/ellipse paths recognised by the content-stream reader qualify;
    // other shapes keep the normal text/properties behaviour.
    private fun openShapeRowFor(obj: SemanticObject): Boolean {
        if (obj.kind != SemanticKind.PATH || obj.shape == null) return false
        val leafId = obj.leafId ?: return false
        val parsedPage = parsed ?: return false
        val lay = ShapeRowEditor.layout(parsedPage, leafId) ?: return false
        val row = lay.row
        state = state.copy(
            selectedObjectIds = listOf(obj.id),
            shapeRowEdit = DirectShapeRowEdit(
                leafId = leafId,
                rowIndex = lay.rowIndex,
                rowCount = lay.rows.size,
                shapesInRow = row.leaves.size,
                kindLabel = if (obj.shape == PathShape.CIRCLE) "Circles" else "Ellipses",
                rowBounds = row.bounds.copy(),
                gapAbove = lay.gapAbove,
                gapBelow = lay.gapBelow,
                hasAbove = lay.hasAbove,
                hasBelow = lay.hasBelow,
            ),
        )
        return true
    }

    private fun defaultFontId(): String? {
        val cat = fontCatalog ?: return null
        val opts = cat.options()
        return opts.firstOrNull { it.id == "bundled:LiberationSans-Regular" }?.id
            ?: opts.firstOrNull { it.source == FontSource.BUNDLED }?.id
            ?: opts.firstOrNull()?.id
    }

    private fun resolveDefaultFont(doc: PDDocument): PDFont? {
        val cat = fontCatalog ?: return null
        val id = defaultFontId() ?: return null
        return cat.resolve(doc, id)
    }

    private fun resolveFont(doc: PDDocument, id: String?): PDFont? {
        val cat = fontCatalog ?: return null
        val real = id?.takeIf { it.isNotBlank() && it != AUTO_FONT_ID } ?: defaultFontId() ?: return null
        return cat.resolve(doc, real)
    }

    // Background colour of a scanned word: brightest sample around the box.
    private fun sampleRegionBackground(b: Bounds): Int {
        val bmp = pageBitmap ?: return Color.WHITE
        val t = state.pageTransform ?: return Color.WHITE
        val r = t.toRect(b)
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return Color.WHITE
        fun px(x: Float, y: Float): Int? {
            val xi = x.roundToInt().coerceIn(0, w - 1)
            val yi = y.roundToInt().coerceIn(0, h - 1)
            val c = bmp.getPixel(xi, yi)
            return if ((c ushr 24) == 0) null else (c or (0xFF shl 24))
        }
        val d = 2f
        val samples = ArrayList<Int>(8)
        px(r.left - d, r.top - d)?.let { samples.add(it) }
        px(r.right + d, r.top - d)?.let { samples.add(it) }
        px(r.left - d, r.bottom + d)?.let { samples.add(it) }
        px(r.right + d, r.bottom + d)?.let { samples.add(it) }
        px(r.left - d, r.center.y)?.let { samples.add(it) }
        px(r.right + d, r.center.y)?.let { samples.add(it) }
        px(r.center.x, r.top - d)?.let { samples.add(it) }
        px(r.center.x, r.bottom + d)?.let { samples.add(it) }
        if (samples.isEmpty()) return Color.WHITE
        return samples.maxByOrNull { luminance(it) } ?: Color.WHITE
    }

    private fun luminance(c: Int): Float =
        0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)

    // Most contrasting pixel inside the box: the rendered glyph colour. Falls
    // back to null when nothing stands out from the background.
    private fun sampleTextColor(b: Bounds, bg: Int): Int? {
        val bmp = pageBitmap ?: return null
        val t = state.pageTransform ?: return null
        val r = t.toRect(b)
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return null
        val left = r.left.roundToInt().coerceIn(0, w - 1)
        val right = r.right.roundToInt().coerceIn(0, w - 1)
        val top = r.top.roundToInt().coerceIn(0, h - 1)
        val bottom = r.bottom.roundToInt().coerceIn(0, h - 1)
        val stepX = max(1, (right - left) / 16)
        val stepY = max(1, (bottom - top) / 12)
        var best: Int? = null
        var bestScore = 0
        val br = Color.red(bg)
        val bgc = Color.green(bg)
        val bb = Color.blue(bg)
        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                val c = bmp.getPixel(x, y)
                if ((c ushr 24) != 0) {
                    val d = abs(Color.red(c) - br) + abs(Color.green(c) - bgc) + abs(Color.blue(c) - bb)
                    if (d > bestScore) {
                        bestScore = d
                        best = c or (0xFF shl 24)
                    }
                }
                x += stepX
            }
            y += stepY
        }
        return if (bestScore >= 60) best else null
    }

    private fun ocrClipWords(objs: List<SemanticObject>): List<OcrWordBox> {
        val sorted = objs.sortedWith(
            compareByDescending<SemanticObject> { it.bounds.centerY }.thenBy { it.bounds.minX },
        )
        val out = ArrayList<OcrWordBox>()
        var line = -1
        var lastY = Float.NaN
        var lineH = 0f
        for (o in sorted) {
            if (lastY.isNaN() || abs(o.bounds.centerY - lastY) > max(1f, lineH * 0.5f)) {
                line++
                lastY = o.bounds.centerY
                lineH = o.bounds.height
            }
            out.add(OcrWordBox(o.text, o.bounds.copy(), 0, line))
        }
        return out
    }

    private fun removeOcrObjects(pageIndex: Int, objects: List<SemanticObject>) {
        val cur = ocrByPage[pageIndex] ?: return
        ocrByPage[pageIndex] = cur.filterNot { w -> objects.any { o -> sameOcr(w, o) } }
    }

    private fun sameOcr(w: OcrWordBox, o: SemanticObject): Boolean =
        w.text == o.text &&
            abs(w.bounds.minX - o.bounds.minX) < 0.25f && abs(w.bounds.minY - o.bounds.minY) < 0.25f &&
            abs(w.bounds.maxX - o.bounds.maxX) < 0.25f && abs(w.bounds.maxY - o.bounds.maxY) < 0.25f

    private fun restoreOcr(pageIndex: Int, words: List<OcrWordBox>?) {
        if (words == null) ocrByPage.remove(pageIndex) else ocrByPage[pageIndex] = words
    }

    private fun setSystemClipboard(text: String) {
        val ctx = appContext ?: return
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PDF text", text))
        }
    }

    /* -------- edit runner: snapshot, run on IO, undo, resync, render -------- */

    private suspend fun finishDirect(
        result: DirectResult,
        before: ByteArray?,
        pageIndex: Int,
        ocrBefore: List<OcrWordBox>?,
    ) {
        when (result) {
            is DirectResult.Applied -> {
                if (before != null) pushUndo(pageIndex, before, ocrBefore)
                state = state.copy(busy = "Applying edits")
                resyncCacheAndReopen()
                renderPage(pageIndex, keepSelection = true)
                pendingImage = null
                state = state.copy(
                    busy = null, dirty = true, canUndo = true, canRedo = false,
                    textEdit = null, propEdit = null, rowEdit = null, addText = null,
                    shapeRowEdit = null, addImage = null,
                    toolMode = DirectToolMode.NONE, placingText = false, placingImage = false,
                )
            }
            is DirectResult.Failed -> {
                // Several direct operations run multiple engine steps in one
                // launch; roll the page back so a failure half way never leaves
                // a partially edited in-memory page behind.
                if (before != null) {
                    runCatching {
                        val d = document
                        if (d != null) {
                            ElementEditor.restore(d, d.getPage(pageIndex), before)
                            resyncCacheAndReopen()
                        }
                    }.onFailure { Log.w(TAG, "rollback failed", it) }
                }
                pendingSelectBounds = null
                pendingSelectPage = -1
                state = state.copy(busy = null)
                toast(result.message, long = true)
            }
            DirectResult.NoChange -> state = state.copy(busy = null)
        }
    }

    private fun launchDirect(
        busyLabel: String,
        keepSheetsOnFailure: Boolean = false,
        op: (PDDocument, PDPage, Int, ParsedPage) -> DirectResult,
    ) {
        if (state.busy != null) return
        val doc = document ?: return
        val parsedPage = parsed ?: return
        val pageIndex = state.pageIndex
        if (!keepSheetsOnFailure) pendingImage = null
        state = state.copy(
            busy = busyLabel, toolMode = DirectToolMode.NONE, placingText = false, placingImage = false,
            textEdit = if (keepSheetsOnFailure) state.textEdit else null,
            propEdit = if (keepSheetsOnFailure) state.propEdit else null,
            rowEdit = if (keepSheetsOnFailure) state.rowEdit else null,
            addText = if (keepSheetsOnFailure) state.addText else null,
            addImage = if (keepSheetsOnFailure) state.addImage else null,
            shapeRowEdit = if (keepSheetsOnFailure) state.shapeRowEdit else null,
        )
        viewModelScope.launch {
            val ocrBefore = ocrByPage[pageIndex]
            val (result, before) = withContext(Dispatchers.IO) {
                try {
                    val page = doc.getPage(pageIndex)
                    val bytes = ElementEditor.snapshot(page) ?: ByteArray(0)
                    val r = op(doc, page, pageIndex, parsedPage)
                    r to bytes
                } catch (t: Throwable) {
                    Log.e(TAG, "direct edit failed", t)
                    DirectResult.Failed(t.message ?: "Edit failed") to null
                }
            }
            finishDirect(result, before, pageIndex, ocrBefore)
        }
    }

    /* --------------------------- transforms --------------------------- */

    private sealed class TransformSpec {
        data class Move(val dx: Float, val dy: Float) : TransformSpec()
        data class Resize(val sx: Float, val sy: Float, val ax: Float, val ay: Float) : TransformSpec()
        data class Rotate(val deg: Float, val cx: Float, val cy: Float) : TransformSpec()
        data class SetBounds(val x: Float, val y: Float, val w: Float, val h: Float) : TransformSpec()

        fun affine(old: Bounds): Affine = when (this) {
            is Move -> Affine.translate(dx, dy)
            is Resize -> Affine.scaleAbout(sx, sy, ax, ay)
            is Rotate -> Affine.rotateAbout(deg, cx, cy)
            is SetBounds -> {
                val sxf = if (old.width > 0.01f) w / old.width else 1f
                val syf = if (old.height > 0.01f) h / old.height else 1f
                Affine.translate(x - old.minX, y - old.minY).then(Affine.scaleAbout(sxf, syf, x, y))
            }
        }
    }

    private fun isNoOp(spec: TransformSpec, old: Bounds): Boolean = when (spec) {
        is TransformSpec.Move -> abs(spec.dx) < 0.01f && abs(spec.dy) < 0.01f
        is TransformSpec.Resize -> abs(spec.sx - 1f) < 0.0005f && abs(spec.sy - 1f) < 0.0005f
        is TransformSpec.Rotate -> abs(spec.deg) < 0.01f
        is TransformSpec.SetBounds ->
            abs(spec.x - old.minX) < 0.005f && abs(spec.y - old.minY) < 0.005f &&
                abs(spec.w - old.width) < 0.005f && abs(spec.h - old.height) < 0.005f
    }

    fun moveSelection(dx: Float, dy: Float) = runTransform(TransformSpec.Move(dx, dy), "Moving")

    fun nudgeSelection(dx: Float, dy: Float) = runTransform(TransformSpec.Move(dx, dy), "Nudging")

    fun resizeSelection(sx: Float, sy: Float, ax: Float, ay: Float) =
        runTransform(TransformSpec.Resize(sx, sy, ax, ay), "Resizing")

    fun rotateSelection(deg: Float, cx: Float, cy: Float) =
        runTransform(TransformSpec.Rotate(deg, cx, cy), "Rotating")

    fun rotateSelected(deg: Float) {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Nothing editable is selected"); return }
        val b = payload.bounds ?: return
        runTransform(TransformSpec.Rotate(deg, b.centerX, b.centerY), "Rotating", keepSheets = true)
    }

    fun applyBounds(x: Float, y: Float, w: Float, h: Float) {
        if (w < 1f || h < 1f) {
            toast("Width and height must be at least 1 pt")
            return
        }
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Nothing editable is selected"); return }
        val old = payload.bounds ?: return
        val spec = TransformSpec.SetBounds(x, y, w, h)
        if (isNoOp(spec, old)) {
            state = state.copy(propEdit = null)
            return
        }
        runTransform(spec, "Applying size", keepSheets = true)
    }

    // Properties sheet: geometry (X/Y/W/H) and/or colour in one undoable edit.
    // Only non-null arguments are applied; the sheet passes a colour only when
    // it actually changed.
    fun applyProperties(x: Float, y: Float, w: Float, h: Float, colorArgb: Int?) {
        if (state.busy != null) return
        if (w < 1f || h < 1f) {
            toast("Width and height must be at least 1 pt")
            return
        }
        val payload = buildPayload() ?: run { toast("Nothing editable is selected"); return }
        val old = payload.bounds ?: return
        val spec = TransformSpec.SetBounds(x, y, w, h)
        val geom = !isNoOp(spec, old)
        val canColor = payload.slices.isNotEmpty() || payload.leafNodes.any { it.kind == NodeKind.PATH }
        val color = colorArgb?.takeIf { canColor }
        if (!geom) {
            if (color == null) {
                state = state.copy(propEdit = null)
                return
            }
            recolorSelected(color)
            return
        }
        runTransform(spec, "Applying properties", keepSheets = true, recolor = color)
    }

    private fun runTransform(
        spec: TransformSpec,
        label: String,
        keepSheets: Boolean = false,
        recolor: Int? = null,
    ) {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Nothing editable is selected"); return }
        if (payload.slices.isEmpty() && payload.leafNodes.isEmpty() && payload.ocrObjects.isEmpty()) return
        val oldBounds = payload.bounds ?: return
        if (isNoOp(spec, oldBounds)) return
        val badLeaf = payload.leafNodes.any { it.kind != NodeKind.PATH && it.kind != NodeKind.IMAGE }
        if (badLeaf) {
            toast("Form XObjects cannot be transformed directly", long = true)
            return
        }
        val parsedPage = parsed ?: return
        val doc = document ?: return
        val pageIndex = state.pageIndex
        val affine = spec.affine(oldBounds)
        pendingImage = null
        state = state.copy(
            busy = label, toolMode = DirectToolMode.NONE, placingText = false, placingImage = false,
            textEdit = if (keepSheets) state.textEdit else null,
            propEdit = if (keepSheets) state.propEdit else null,
            rowEdit = if (keepSheets) state.rowEdit else null,
            addText = if (keepSheets) state.addText else null,
            addImage = if (keepSheets) state.addImage else null,
            shapeRowEdit = if (keepSheets) state.shapeRowEdit else null,
        )
        viewModelScope.launch {
            val ocrBefore = ocrByPage[pageIndex]
            val (result, before) = withContext(Dispatchers.IO) {
                try {
                    val page = doc.getPage(pageIndex)
                    val bytes = ElementEditor.snapshot(page) ?: ByteArray(0)
                    var curParsed = parsedPage
                    var last: DirectResult = DirectResult.NoChange
                    if (payload.slices.isNotEmpty() || payload.leafNodes.isNotEmpty()) {
                        val r = DirectEditEngine.transformSelection(
                            doc, page, curParsed, payload.slices, payload.leafNodes, affine,
                        )
                        if (r is DirectResult.Failed) return@withContext r to null
                        if (r is DirectResult.Applied) {
                            last = r
                            curParsed = ContentStreamEngine.parse(page)
                        }
                    }
                    if (payload.ocrObjects.isNotEmpty()) {
                        var font: PDFont? = null
                        if (payload.ocrObjects.any { it.text.isNotBlank() }) {
                            font = resolveDefaultFont(doc)
                                ?: return@withContext DirectResult.Failed("No font is available to place the OCR text") to null
                            for (o in payload.ocrObjects) {
                                if (o.text.isBlank()) continue
                                val miss = DirectEditEngine.missingChars(font, o.text)
                                if (miss.isNotEmpty()) {
                                    return@withContext DirectResult.Failed("The default font lacks: $miss") to null
                                }
                            }
                        }
                        var usedFont = false
                        var ocrChanged = false
                        for (o in payload.ocrObjects) {
                            val b = o.bounds
                            val nb = affine.mapBounds(b)
                            val bg = sampleRegionBackground(b)
                            val fg = sampleTextColor(b, bg) ?: 0xFF000000.toInt()
                            val erase = DirectEditEngine.patchOcrWord(doc, page, curParsed, b, bg, null, null, fg)
                            if (erase is DirectResult.Failed) return@withContext erase to null
                            if (erase is DirectResult.Applied) {
                                last = erase
                                ocrChanged = true
                                curParsed = ContentStreamEngine.parse(page)
                            }
                            if (o.text.isNotBlank() && nb.width > 0.1f && nb.height > 0.1f && font != null) {
                                usedFont = true
                                val size = max(6f, nb.height * OCR_FONT_SCALE)
                                val x: Float
                                val y: Float
                                val rot: Float
                                if (spec is TransformSpec.Rotate) {
                                    val m = Affine.rotateAbout(spec.deg, spec.cx, spec.cy)
                                    x = m.mapX(b.minX, b.minY + b.height * OCR_BASELINE)
                                    y = m.mapY(b.minX, b.minY + b.height * OCR_BASELINE)
                                    rot = spec.deg
                                } else {
                                    x = nb.minX
                                    y = nb.minY + nb.height * OCR_BASELINE
                                    rot = 0f
                                }
                                val ins = DirectEditEngine.insertText(
                                    doc, page, curParsed, o.text, font, size, fg, x, y, rot,
                                )
                                if (ins is DirectResult.Failed) return@withContext ins to null
                                if (ins is DirectResult.Applied) {
                                    last = ins
                                    ocrChanged = true
                                    curParsed = ContentStreamEngine.parse(page)
                                }
                            }
                        }
                        if (ocrChanged) removeOcrObjects(pageIndex, payload.ocrObjects)
                        if (usedFont) embeddedFonts = true
                    }
                    if (recolor != null && last is DirectResult.Applied) {
                        // The moved slices were re-emitted as new runs, so pick
                        // the fresh objects inside the transformed bounds.
                        val semNow = TextStructureAnalyzer.analyze(curParsed, emptyList())
                        val region = affine.mapBounds(oldBounds).inflated(2f)
                        val inside = semNow.objects.filter { o ->
                            o.kind != SemanticKind.TABLE && o.kind != SemanticKind.TABLE_ROW &&
                                o.kind != SemanticKind.TABLE_CELL && o.kind != SemanticKind.OCR_WORD &&
                                o.bounds.minX >= region.minX && o.bounds.maxX <= region.maxX &&
                                o.bounds.minY >= region.minY && o.bounds.maxY <= region.maxY
                        }
                        val slicesNow = TextEditPlanner.dedupeSlices(inside.flatMap { it.slices })
                        val leafNow = inside.mapNotNull { it.leafId }
                        val r2 = DirectEditEngine.recolorSelection(doc, page, curParsed, slicesNow, leafNow, recolor)
                        if (r2 is DirectResult.Failed) return@withContext r2 to null
                        if (r2 is DirectResult.Applied) last = r2
                    }
                    last to bytes
                } catch (t: Throwable) {
                    Log.e(TAG, "transform failed", t)
                    DirectResult.Failed(t.message ?: "Transform failed") to null
                }
            }
            finishDirect(result, before, pageIndex, ocrBefore)
        }
    }

    /* --------------------------- clipboard --------------------------- */

    private fun copyToClipboardInternal(): Boolean {
        if (state.busy != null) return false
        val payload = buildPayload() ?: run { toast("Nothing selected to copy"); return false }
        val parsedPage = parsed ?: return false
        val pageIndex = state.pageIndex
        val ocrOnly = payload.ocrObjects.isNotEmpty() && payload.slices.isEmpty() && payload.leafNodes.isEmpty()
        if (ocrOnly) {
            ocrClip = ocrClipWords(payload.ocrObjects)
            clipboard = null
            clipboardPasteCount = 0
            state = state.copy(hasClipboard = true)
            setSystemClipboard(ocrClip.joinToString(" ") { it.text })
            return true
        }
        val page = runCatching { document?.getPage(pageIndex) }.getOrNull()
        val clip = try {
            DirectEditEngine.copyToClipboard(parsedPage, pageIndex, page, payload.slices, payload.leafObjects)
        } catch (t: Throwable) {
            Log.e(TAG, "copy failed", t)
            null
        }
        if (clip == null || clip.isEmpty) {
            toast(if (payload.ocrObjects.isNotEmpty()) "Select one kind of object to copy" else "Nothing copyable in the selection")
            return false
        }
        clipboard = clip
        ocrClip = emptyList()
        clipboardPasteCount = 0
        state = state.copy(hasClipboard = true)
        if (clip.text.isNotBlank()) setSystemClipboard(clip.text)
        return true
    }

    fun copySelected() {
        if (!copyToClipboardInternal()) return
        toast(if (ocrClip.isNotEmpty()) "Copied OCR text" else "Copied")
    }

    fun cutSelected() {
        if (!copyToClipboardInternal()) return
        deleteSelection()
    }

    private fun clipBounds(clip: ClipboardContent): Bounds {
        val all = ArrayList<Bounds>()
        clip.pieces.forEach { all.add(it.bounds) }
        clip.leaves.forEach { all.add(it.bounds) }
        return if (all.isEmpty()) Bounds(0f, 0f, clip.width, clip.height) else Bounds.unionOf(all)
    }

    // Keeps a pasted/duplicated box on the page (8 pt margin) while preserving
    // the cascade offset as far as possible.
    private fun fitOffset(b: Bounds, dx: Float, dy: Float, page: Bounds): Pair<Float, Float> {
        val margin = 8f
        val bw = b.width
        val bh = b.height
        var x = b.minX + dx
        var y = b.minY + dy
        val minX = page.minX + margin
        val minY = page.minY + margin
        val maxX = page.maxX - margin - bw
        val maxY = page.maxY - margin - bh
        x = if (maxX >= minX) x.coerceIn(minX, maxX) else (page.minX + page.maxX - bw) * 0.5f
        y = if (maxY >= minY) y.coerceIn(minY, maxY) else (page.minY + page.maxY - bh) * 0.5f
        return (x - b.minX) to (y - b.minY)
    }

    private fun pageBoundsNow(): Bounds {
        state.pageTransform?.cropBounds()?.let { return it }
        val p = runCatching { document?.getPage(state.pageIndex)?.cropBox }.getOrNull()
        return Bounds(0f, 0f, p?.width ?: 612f, p?.height ?: 792f)
    }

    fun pasteClipboard() {
        if (state.busy != null) return
        val clip = clipboard
        val ocr = ocrClip
        if ((clip == null || clip.isEmpty) && ocr.isEmpty()) {
            toast("Clipboard is empty")
            return
        }
        val doc = document ?: return
        val parsedPage = parsed ?: return
        val pageIndex = state.pageIndex
        val page = pageBoundsNow()
        val step = 12f + 4f * (clipboardPasteCount % 8)
        if (clip != null && !clip.isEmpty) {
            val off = fitOffset(clipBounds(clip), step, -step, page)
            launchDirect("Pasting") { d, p, _, pNow ->
                val r = DirectEditEngine.pasteClipboard(d, p, pNow, clip, off.first, off.second)
                if (r is DirectResult.Applied) clipboardPasteCount++
                r
            }
            return
        }
        val lines = ocr.groupBy { it.lineIndex }.toSortedMap().values
            .map { ws -> ws.sortedBy { it.bounds.minX } }
        val union = Bounds.unionOf(ocr.map { it.bounds })
        val off = fitOffset(union, step, -step, page)
        state = state.copy(busy = "Pasting text", toolMode = DirectToolMode.NONE, placingText = false, propEdit = null)
        viewModelScope.launch {
            val ocrBefore = ocrByPage[pageIndex]
            val (result, before) = withContext(Dispatchers.IO) {
                try {
                    val p = doc.getPage(pageIndex)
                    val bytes = ElementEditor.snapshot(p) ?: ByteArray(0)
                    val font = resolveDefaultFont(doc)
                        ?: return@withContext DirectResult.Failed("No font is available to paste OCR text") to null
                    val firstH = lines.firstOrNull()?.map { it.bounds.height }?.sorted()?.let { it[it.size / 2] } ?: 12f
                    val size = max(6f, firstH * OCR_FONT_SCALE)
                    var cur = parsedPage
                    var last: DirectResult = DirectResult.NoChange
                    var used = false
                    var baseline = union.maxY + off.second - size * 0.82f
                    val pitch = size * 1.35f
                    for (line in lines) {
                        val text = line.joinToString(" ") { it.text }.trim()
                        if (text.isEmpty()) continue
                        val miss = DirectEditEngine.missingChars(font, text)
                        if (miss.isNotEmpty()) return@withContext DirectResult.Failed("The default font lacks: $miss") to null
                        val r = DirectEditEngine.insertText(
                            doc, p, cur, text, font, size, 0xFF000000.toInt(),
                            union.minX + off.first, baseline, 0f,
                        )
                        if (r is DirectResult.Failed) return@withContext r to null
                        if (r is DirectResult.Applied) {
                            last = r
                            cur = ContentStreamEngine.parse(p)
                            used = true
                        }
                        baseline -= pitch
                    }
                    if (used) embeddedFonts = true
                    last to bytes
                } catch (t: Throwable) {
                    Log.e(TAG, "OCR paste failed", t)
                    DirectResult.Failed(t.message ?: "Paste failed") to null
                }
            }
            if (result is DirectResult.Applied) clipboardPasteCount++
            finishDirect(result, before, pageIndex, ocrBefore)
        }
    }

    fun duplicateSelection() {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Nothing selected to duplicate"); return }
        val parsedPage = parsed ?: return
        val doc = document ?: return
        val pageIndex = state.pageIndex
        val page = pageBoundsNow()
        val ocrOnly = payload.ocrObjects.isNotEmpty() && payload.slices.isEmpty() && payload.leafNodes.isEmpty()
        if (ocrOnly) {
            val union = Bounds.unionOf(payload.ocrObjects.map { it.bounds })
            val off = fitOffset(union, 12f, -12f, page)
            launchDirect("Duplicating") { d, p, idx, pNow ->
                val font = resolveDefaultFont(d)
                    ?: return@launchDirect DirectResult.Failed("No font is available to duplicate OCR text")
                for (o in payload.ocrObjects) {
                    if (o.text.isBlank()) continue
                    val miss = DirectEditEngine.missingChars(font, o.text)
                    if (miss.isNotEmpty()) return@launchDirect DirectResult.Failed("The default font lacks: $miss")
                }
                var cur = pNow
                var last: DirectResult = DirectResult.NoChange
                for (o in payload.ocrObjects) {
                    if (o.text.isBlank()) continue
                    val b = o.bounds
                    val bg = sampleRegionBackground(b)
                    val fg = sampleTextColor(b, bg) ?: 0xFF000000.toInt()
                    val size = max(6f, b.height * OCR_FONT_SCALE)
                    val r = DirectEditEngine.insertText(
                        d, p, cur, o.text, font, size, fg,
                        b.minX + off.first, b.minY + off.second + b.height * OCR_BASELINE, 0f,
                    )
                    if (r is DirectResult.Failed) return@launchDirect r
                    if (r is DirectResult.Applied) {
                        last = r
                        cur = ContentStreamEngine.parse(p)
                    }
                }
                if (last is DirectResult.Applied) embeddedFonts = true
                last
            }
            return
        }
        val pageObj = runCatching { doc.getPage(pageIndex) }.getOrNull()
        val clip = try {
            DirectEditEngine.copyToClipboard(parsedPage, pageIndex, pageObj, payload.slices, payload.leafObjects)
        } catch (t: Throwable) {
            Log.e(TAG, "duplicate copy failed", t)
            null
        }
        if (clip == null || clip.isEmpty) {
            toast("Nothing duplicable in the selection")
            return
        }
        val off = fitOffset(clipBounds(clip), 12f, -12f, page)
        launchDirect("Duplicating") { d, p, _, pNow ->
            DirectEditEngine.pasteClipboard(d, p, pNow, clip, off.first, off.second)
        }
    }

    /* --------------------------- delete / color / order --------------------------- */

    fun deleteSelection() {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Nothing selected to delete"); return }
        val leafIds = payload.leafNodes.filter { it.kind == NodeKind.PATH || it.kind == NodeKind.IMAGE }.map { it.id }
        val badLeaf = payload.leafNodes.any { it.kind != NodeKind.PATH && it.kind != NodeKind.IMAGE }
        if (payload.slices.isEmpty() && leafIds.isEmpty() && payload.ocrObjects.isEmpty()) {
            toast(if (badLeaf) "Form XObjects cannot be deleted directly" else "Nothing deletable is selected", badLeaf)
            return
        }
        if (badLeaf) {
            toast("Form XObjects cannot be deleted directly", long = true)
            return
        }
        launchDirect("Deleting") { doc, page, pageIndex, parsedNow ->
            var last: DirectResult = DirectResult.NoChange
            var cur = parsedNow
            if (payload.slices.isNotEmpty() || leafIds.isNotEmpty()) {
                val r = DirectEditEngine.deleteSelection(doc, page, cur, payload.slices, leafIds)
                if (r is DirectResult.Failed) return@launchDirect r
                if (r is DirectResult.Applied) {
                    last = r
                    cur = ContentStreamEngine.parse(page)
                }
            }
            for (o in payload.ocrObjects) {
                val bg = sampleRegionBackground(o.bounds)
                val r = DirectEditEngine.patchOcrWord(doc, page, cur, o.bounds, bg, null, null)
                if (r is DirectResult.Failed) return@launchDirect r
                if (r is DirectResult.Applied) {
                    last = r
                    cur = ContentStreamEngine.parse(page)
                }
            }
            if (payload.ocrObjects.isNotEmpty()) removeOcrObjects(pageIndex, payload.ocrObjects)
            last
        }
    }

    fun recolorSelected(argb: Int) {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Nothing selected"); return }
        val leafIds = payload.leafNodes.filter { it.kind == NodeKind.PATH }.map { it.id }
        if (payload.slices.isEmpty() && leafIds.isEmpty()) {
            toast(
                if (payload.ocrObjects.isNotEmpty()) "OCR words are scanned pixels; edit the text instead of recoloring it"
                else "Raster images keep their pixels and cannot be recolored",
                long = true,
            )
            return
        }
        launchDirect("Recoloring", keepSheetsOnFailure = true) { doc, page, _, parsedNow ->
            DirectEditEngine.recolorSelection(doc, page, parsedNow, payload.slices, leafIds, argb)
        }
    }

    fun zOrderSelected(mode: ZOrder) {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Nothing selected"); return }
        val leafIds = payload.leafNodes.filter { it.kind == NodeKind.PATH || it.kind == NodeKind.IMAGE }.map { it.id }
        if (payload.slices.isEmpty() && leafIds.isEmpty()) {
            toast("This object cannot be reordered", long = true)
            return
        }
        val label = when (mode) {
            ZOrder.FRONT -> "Bringing to front"
            ZOrder.BACK -> "Sending to back"
            ZOrder.FORWARD -> "Bringing forward"
            ZOrder.BACKWARD -> "Sending backward"
        }
        launchDirect(label) { doc, page, _, parsedNow ->
            if (payload.slices.isNotEmpty()) {
                DirectEditEngine.reorderSlices(doc, page, parsedNow, payload.slices, mode)
            } else {
                DirectEditEngine.reorderLeaves(doc, page, parsedNow, leafIds, mode)
            }
        }
    }

    /* --------------------------- lock / group --------------------------- */

    fun toggleLockSelection() {
        if (state.selectedObjectIds.isEmpty()) {
            toast("Select an object first")
            return
        }
        val ids = expandGroups(state.selectedObjectIds.toSet(), state.groups)
        val allLocked = ids.all { it in state.lockedIds }
        state = state.copy(
            lockedIds = if (allLocked) state.lockedIds - ids else state.lockedIds + ids,
            toolMode = DirectToolMode.NONE,
        )
        toast(if (allLocked) "Unlocked" else "Locked: ${ids.size} object(s) cannot be edited")
    }

    fun groupSelected() {
        val ids = expandGroups(state.selectedObjectIds.toSet(), state.groups) - state.lockedIds
        if (ids.size < 2) {
            toast("Select two or more unlocked objects to group (long-press or multi-select)")
            return
        }
        val merged = LinkedHashSet<String>(ids)
        val keep = ArrayList<Set<String>>()
        for (g in state.groups) {
            if (g.any { it in merged }) merged.addAll(g) else keep.add(g)
        }
        keep.add(merged)
        state = state.copy(groups = keep)
        toast("Grouped ${merged.size} objects")
    }

    fun ungroupSelected() {
        val raw = state.selectedObjectIds.toSet()
        if (raw.isEmpty()) {
            toast("Select a grouped object first")
            return
        }
        val keep = ArrayList<Set<String>>()
        var removed = 0
        for (g in state.groups) {
            if (g.any { it in raw }) removed++ else keep.add(g)
        }
        if (removed == 0) {
            toast("The selection is not grouped")
            return
        }
        state = state.copy(groups = keep)
        toast("Ungrouped")
    }

    /* --------------------------- text edit --------------------------- */

    fun editSelected() {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Select a text object to edit"); return }
        val sem = state.semantic ?: return
        if (payload.textObjects.size == 1 && payload.leafNodes.isEmpty() && payload.ocrObjects.isEmpty()) {
            val obj = payload.textObjects[0]
            if (obj.kind == SemanticKind.TABLE_ROW) {
                state = state.copy(selectedObjectIds = listOf(obj.id))
                openRowFor(obj, sem)
            } else {
                state = state.copy(selectedObjectIds = listOf(obj.id))
                openTextEdit(obj)
            }
            return
        }
        if (payload.ocrObjects.size == 1 && payload.textObjects.isEmpty() && payload.leafNodes.isEmpty()) {
            val obj = payload.ocrObjects[0]
            state = state.copy(selectedObjectIds = listOf(obj.id))
            openTextEditForOcr(obj)
            return
        }
        if (payload.leafObjects.size == 1 && payload.textObjects.isEmpty() && payload.ocrObjects.isEmpty()) {
            if (openShapeRowFor(payload.leafObjects[0])) return
        }
        if (payload.textObjects.isNotEmpty() || payload.ocrObjects.isNotEmpty()) {
            toast("Select a single text object to edit")
            return
        }
        toast("The selection has no editable text")
    }

    fun applyTextEdit(
        newText: String,
        fontSize: Float,
        colorArgb: Int,
        keepOriginalFont: Boolean,
        fallbackFontId: String?,
    ) {
        if (state.busy != null) return
        val edit = state.textEdit ?: return
        val sem = state.semantic ?: return
        val parsedPage = parsed ?: return
        val doc = document ?: return
        val obj = sem.byId(edit.objectId)
        if (obj == null) {
            state = state.copy(textEdit = null)
            toast("That text is no longer on the page")
            return
        }
        if (fontSize <= 0f) {
            toast("Font size must be positive")
            return
        }
        val pageIndex = state.pageIndex
        if (edit.isOcr || obj.kind == SemanticKind.OCR_WORD) {
            val target = newText.trim()
            val size = fontSize
            state = state.copy(busy = "Updating text", toolMode = DirectToolMode.NONE, placingText = false)
            viewModelScope.launch {
                val ocrBefore = ocrByPage[pageIndex]
                val (result, before) = withContext(Dispatchers.IO) {
                    try {
                        val page = doc.getPage(pageIndex)
                        val bytes = ElementEditor.snapshot(page) ?: ByteArray(0)
                        val bg = sampleRegionBackground(obj.bounds)
                        var font: PDFont? = null
                        var usedFont = false
                        if (target.isNotEmpty()) {
                            font = resolveFont(doc, fallbackFontId)
                            if (font == null) {
                                return@withContext DirectResult.Failed("No font is available to typeset this OCR text") to null
                            }
                            val miss = DirectEditEngine.missingChars(font, target)
                            if (miss.isNotEmpty()) {
                                return@withContext DirectResult.Failed("This font lacks: $miss") to null
                            }
                            usedFont = true
                        }
                        val r = DirectEditEngine.patchOcrWord(
                            doc, page, parsedPage, obj.bounds, bg,
                            target.ifEmpty { null }, font, colorArgb, size,
                        )
                        if (r is DirectResult.Applied) {
                            removeOcrObjects(pageIndex, listOf(obj))
                            if (usedFont) embeddedFonts = true
                        }
                        r to bytes
                    } catch (t: Throwable) {
                        Log.e(TAG, "OCR text edit failed", t)
                        DirectResult.Failed(t.message ?: "Edit failed") to null
                    }
                }
                finishDirect(result, before, pageIndex, ocrBefore)
            }
            return
        }

        val plan = TextEditPlanner.plan(sem, obj, parsedPage, newText)
        val cat = fontCatalog
        state = state.copy(busy = "Updating text", toolMode = DirectToolMode.NONE, placingText = false)
        viewModelScope.launch {
            val ocrBefore = ocrByPage[pageIndex]
            val (result, before) = withContext(Dispatchers.IO) {
                try {
                    val page = doc.getPage(pageIndex)
                    val bytes = ElementEditor.snapshot(page) ?: ByteArray(0)
                    val replacements = ArrayList<TextReplacement>()
                    var usedCatalogFont = false
                    var failMsg: String? = null
                    for (i in plan.lines.indices) {
                        val line = plan.lines[i]
                        val oldText = line.text
                        val target = plan.texts[i]
                        val origSize = line.style?.fontSize?.takeIf { it > 0f }
                            ?: line.slices.firstNotNullOfOrNull { s -> findNode(parsedPage.root, s.runId)?.fontSize?.takeIf { f -> f > 0f } }
                            ?: obj.style?.fontSize?.takeIf { it > 0f }
                            ?: 11f
                        val origFont = line.slices.firstNotNullOfOrNull { s -> findNode(parsedPage.root, s.runId)?.font }
                            ?: obj.slices.firstNotNullOfOrNull { s -> findNode(parsedPage.root, s.runId)?.font }
                        val origColor = line.slices.firstNotNullOfOrNull { s -> findNode(parsedPage.root, s.runId)?.colorArgb }
                            ?: line.colorArgb ?: line.style?.colorArgb ?: colorArgb
                        val newSize = fontSize
                        val sizeChanged = abs(newSize - origSize) > 0.01f
                        val colorChanged = (origColor and 0xFFFFFF) != (colorArgb and 0xFFFFFF)
                        val textChanged = target != oldText
                        if (!textChanged && !sizeChanged && !colorChanged && keepOriginalFont) continue
                        if (line.slices.isEmpty()) continue
                        var emitFont: PDFont? = null
                        var scale = if (origSize > 0.01f) newSize / origSize else 1f
                        val clearingOnly = target.isEmpty() && !sizeChanged && !colorChanged && keepOriginalFont
                        if (!clearingOnly && !keepOriginalFont) {
                            val chosenId = fallbackFontId?.takeIf { it.isNotBlank() && it != AUTO_FONT_ID }
                                ?: cat?.autoMatchId(origFont)
                                ?: defaultFontId()
                            val f = if (cat != null && chosenId != null) cat.resolve(doc, chosenId) else null
                            if (f == null || cat == null || chosenId == null) {
                                failMsg = "No substitute font is available"
                                break
                            }
                            emitFont = f
                            usedCatalogFont = true
                            scale *= cat.widthScale(origFont, chosenId)
                        }
                        replacements.add(
                            TextReplacement(
                                slices = TextEditPlanner.dedupeSlices(line.slices),
                                newText = target.ifEmpty { null },
                                font = emitFont,
                                fontScale = scale,
                                colorArgb = colorArgb,
                            ),
                        )
                    }
                    if (failMsg != null) {
                        DirectResult.Failed(failMsg) to null
                    } else if (replacements.isEmpty()) {
                        DirectResult.NoChange to bytes
                    } else {
                        val r = DirectEditEngine.replaceTexts(doc, page, parsedPage, replacements)
                        if (r is DirectResult.Applied && usedCatalogFont) embeddedFonts = true
                        r to bytes
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "text edit failed", t)
                    DirectResult.Failed(t.message ?: "Edit failed") to null
                }
            }
            finishDirect(result, before, pageIndex, ocrBefore)
        }
    }

    /* --------------------------- table rows --------------------------- */

    fun applyRowEdit(
        newCells: List<String>,
        delete: Boolean = false,
        duplicate: Boolean = false,
        insertAbove: Boolean? = null,
    ) {
        if (state.busy != null) return
        val edit = state.rowEdit ?: return
        val sem = state.semantic ?: return
        val parsedPage = parsed ?: return
        val doc = document ?: return
        val table = sem.tables.firstOrNull { it.id == edit.tableId }
        if (table == null) {
            state = state.copy(rowEdit = null)
            toast("This table is no longer on the page")
            return
        }
        val row = table.rows.getOrNull(edit.rowIndex)
        if (row == null) {
            state = state.copy(rowEdit = null)
            toast("This table row is no longer on the page")
            return
        }
        if (delete && table.rows.size <= 1) {
            toast("A table needs at least one row")
            return
        }
        val cellsArg = newCells.toList()
        if (insertAbove != null && cellsArg.none { it.isNotBlank() }) {
            toast("Enter at least one cell value for the new row")
            return
        }
        if (!delete && !duplicate && insertAbove == null) {
            val cur = MutableList(edit.cells.size) { "" }
            for (c in row.cells) if (c.colIndex in cur.indices) cur[c.colIndex] = c.text
            if (cur == cellsArg) {
                state = state.copy(rowEdit = null)
                return
            }
        }
        val tableId = edit.tableId
        val rowIndex = edit.rowIndex
        val pageIndex = state.pageIndex
        val label = when {
            delete -> "Deleting row"
            duplicate -> "Duplicating row"
            insertAbove != null -> "Adding row"
            else -> "Updating row"
        }
        val origFont = row.cells.firstNotNullOfOrNull { c -> c.slices.firstNotNullOfOrNull { s -> findNode(parsedPage.root, s.runId)?.font } }
        val origSize = row.cells.firstNotNullOfOrNull { c -> c.style?.fontSize?.takeIf { it > 0f } }
            ?: row.cells.firstNotNullOfOrNull { c -> c.slices.firstNotNullOfOrNull { s -> findNode(parsedPage.root, s.runId)?.fontSize?.takeIf { f -> f > 0f } } }
            ?: 11f
        pendingImage = null
        state = state.copy(busy = label, toolMode = DirectToolMode.NONE, placingText = false, placingImage = false)
        viewModelScope.launch {
            val ocrBefore = ocrByPage[pageIndex]
            val (result, before) = withContext(Dispatchers.IO) {
                try {
                    val page = doc.getPage(pageIndex)
                    val bytes = ElementEditor.snapshot(page) ?: ByteArray(0)
                    val r: DirectResult = when {
                        delete -> TableRowEditor.deleteRow(doc, page, parsedPage, sem, tableId, rowIndex)
                        duplicate -> TableRowEditor.duplicateRowBelow(doc, page, pageIndex, parsedPage, sem, tableId, rowIndex)
                        insertAbove != null -> {
                            val cat = fontCatalog
                            val fallbackId = cat?.autoMatchId(origFont) ?: defaultFontId()
                            val fallbackFont = if (cat != null && fallbackId != null) cat.resolve(doc, fallbackId) else null
                            val defFont = fallbackFont ?: resolveDefaultFont(doc)
                            val res = TableRowEditor.insertRow(
                                doc, page, parsedPage, sem, tableId, rowIndex, insertAbove, cellsArg,
                                fallbackFont = fallbackFont,
                                defaultFont = defFont,
                                defaultFontSize = origSize,
                            )
                            if (res is DirectResult.Applied && fallbackFont != null) embeddedFonts = true
                            res
                        }
                        else -> {
                            val cat = fontCatalog
                            val fallbackId = cat?.autoMatchId(origFont) ?: defaultFontId()
                            val fallbackFont = if (cat != null && fallbackId != null) cat.resolve(doc, fallbackId) else null
                            val fallbackScale = if (cat != null && fallbackId != null) cat.widthScale(origFont, fallbackId) else 1f
                            val defFont = fallbackFont ?: resolveDefaultFont(doc)
                            val res = TableRowEditor.editRow(
                                doc, page, parsedPage, sem, tableId, rowIndex, cellsArg,
                                fallbackFont = fallbackFont,
                                fallbackScale = fallbackScale,
                                defaultFont = defFont,
                                defaultFontSize = origSize,
                            )
                            if (res is DirectResult.Applied && fallbackFont != null) embeddedFonts = true
                            res
                        }
                    }
                    r to bytes
                } catch (t: Throwable) {
                    Log.e(TAG, "row edit failed", t)
                    DirectResult.Failed(t.message ?: "Row edit failed") to null
                }
            }
            finishDirect(result, before, pageIndex, ocrBefore)
        }
    }

    /* --------------------------- add text --------------------------- */

    fun startAddText() {
        if (state.busy != null) return
        pendingImage = null
        state = state.copy(
            placingText = true, placingImage = false, toolMode = DirectToolMode.NONE,
            textEdit = null, propEdit = null, rowEdit = null, addText = null,
            addImage = null, shapeRowEdit = null,
        )
        toast("Tap on the page where the text should start")
    }

    fun applyAddText(text: String, fontSize: Float, colorArgb: Int, fontId: String?, rotationDeg: Float) {
        if (state.busy != null) return
        val add = state.addText ?: return
        val parsedPage = parsed ?: return
        val doc = document ?: return
        val clean = text.trimEnd()
        if (clean.isBlank()) {
            toast("Enter some text")
            return
        }
        if (fontSize <= 0f) {
            toast("Font size must be positive")
            return
        }
        val pageIndex = state.pageIndex
        state = state.copy(busy = "Adding text", toolMode = DirectToolMode.NONE, placingText = false, placingImage = false)
        viewModelScope.launch {
            val ocrBefore = ocrByPage[pageIndex]
            val (result, before) = withContext(Dispatchers.IO) {
                try {
                    val page = doc.getPage(pageIndex)
                    val bytes = ElementEditor.snapshot(page) ?: ByteArray(0)
                    val font = resolveFont(doc, fontId)
                        ?: return@withContext DirectResult.Failed("No font is available for the new text") to null
                    val r = DirectEditEngine.insertText(
                        doc, page, parsedPage, clean, font, fontSize, colorArgb,
                        add.x, add.y, rotationDeg,
                    )
                    if (r is DirectResult.Applied) embeddedFonts = true
                    r to bytes
                } catch (t: Throwable) {
                    Log.e(TAG, "add text failed", t)
                    DirectResult.Failed(t.message ?: "Could not add the text") to null
                }
            }
            finishDirect(result, before, pageIndex, ocrBefore)
        }
    }

    /* --------------------------- add image --------------------------- */

    // Called with the URI returned by the system image picker. The image is
    // decoded (EXIF-aware, capped at 2400 px on the long side) and kept in
    // memory until the user taps the page and confirms placement.
    fun prepareAddImage(context: Context, uri: Uri) {
        if (state.busy != null) return
        pendingImage = null
        pendingSelectBounds = null
        pendingSelectPage = -1
        val token = docToken
        state = state.copy(
            busy = "Loading image", placingText = false, placingImage = false,
            toolMode = DirectToolMode.NONE, textEdit = null, propEdit = null, rowEdit = null,
            shapeRowEdit = null, addText = null, addImage = null,
        )
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext null
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val mime = opts.outMimeType ?: ""
                    val bmp = AndroidPdf.decodeImage(bytes, 2400) ?: return@withContext null
                    LoadedImage(bmp, mime.equals("image/jpeg", ignoreCase = true))
                } catch (t: Throwable) {
                    Log.e(TAG, "image load failed", t)
                    null
                }
            }
            if (token != docToken || document == null) return@launch
            if (loaded == null) {
                state = state.copy(busy = null)
                toast("Could not load that image (try PNG, JPG or WebP)", long = true)
                return@launch
            }
            pendingImage = loaded
            state = state.copy(busy = null, placingImage = true, placingText = false, toolMode = DirectToolMode.NONE)
            toast("Tap on the page where the image should go")
        }
    }

    // Embeds the pending image as a real image XObject painted at the chosen
    // box, as one undoable edit. The new image leaf is selected afterwards.
    fun applyAddImage(x: Float, y: Float, w: Float, h: Float) {
        if (state.busy != null) return
        if (state.addImage == null) return
        if (!ImagePlacement.validBounds(x, y, w, h)) {
            toast("Enter X, Y and a width/height between 1 and 5000 pt", long = true)
            return
        }
        if (pendingImage == null) {
            state = state.copy(addImage = null)
            toast("Pick the image again")
            return
        }
        val pageIndex = state.pageIndex
        pendingSelectBounds = Bounds(x, y, x + w, y + h)
        pendingSelectPage = pageIndex
        launchDirect("Adding image", keepSheetsOnFailure = true) { doc, page, _, parsedNow ->
            val img = pendingImage ?: return@launchDirect DirectResult.Failed("Pick the image again")
            val xobj: PDImageXObject = try {
                if (img.jpeg) JPEGFactory.createFromImage(doc, img.bitmap, 0.9f, 144)
                else LosslessFactory.createFromImage(doc, img.bitmap)
            } catch (t: Throwable) {
                Log.e(TAG, "image encode failed", t)
                return@launchDirect DirectResult.Failed(
                    "Could not embed that image: ${t.message ?: "unsupported format"}",
                )
            }
            val r = DirectEditEngine.insertImage(doc, page, parsedNow, xobj, x, y, w, h)
            if (r is DirectResult.Applied) {
                embeddedImages = true
                pendingImage = null
                pendingSelectBounds = Bounds(x, y, x + w, y + h)
                pendingSelectPage = pageIndex
            } else {
                pendingSelectBounds = null
                pendingSelectPage = -1
            }
            r
        }
    }

    /* --------------------------- shape rows --------------------------- */

    // Adds a copy of the selected circle/ellipse row above or below itself, or
    // deletes that row, shifting the remaining shape rows. Only vector
    // circles/ellipses take part; other page content stays in place.
    fun applyShapeRowEdit(delete: Boolean, above: Boolean = false) {
        if (state.busy != null) return
        val edit = state.shapeRowEdit ?: return
        val sem = state.semantic ?: return
        val obj = sem.leaves.firstOrNull { it.leafId == edit.leafId && it.shape != null }
        if (obj == null) {
            state = state.copy(shapeRowEdit = null)
            toast("This circle row is no longer on the page")
            return
        }
        val leafId = edit.leafId
        val semNow = sem
        launchDirect(if (delete) "Deleting circle row" else "Copying circle row", keepSheetsOnFailure = true) { doc, page, idx, parsedNow ->
            if (delete) {
                ShapeRowEditor.deleteRow(doc, page, parsedNow, leafId)
            } else {
                ShapeRowEditor.duplicateRow(doc, page, idx, parsedNow, semNow, leafId, above)
            }
        }
    }

    /* --------------------------- properties --------------------------- */

    fun openProperties() {
        if (state.busy != null) return
        val payload = buildPayload() ?: run { toast("Select an editable object first"); return }
        val sem = state.semantic ?: return
        val b = payload.bounds ?: return
        val single = if (payload.ids.size == 1) sem.byId(payload.ids.first()) else null
        val kindLabel = if (single != null && single.kind == SemanticKind.PATH && single.shape != null) {
            if (single.shape == PathShape.CIRCLE) "Circle" else "Ellipse"
        } else {
            single?.kind?.title
        }
        val title = when {
            single != null -> "$kindLabel: ${single.text.take(32).ifBlank { single.text }}"
            else -> "${payload.ids.size} objects selected"
        }
        val root = parsed?.root
        val textObj = single?.takeIf { it.slices.isNotEmpty() }
        val color = textObj?.let { o ->
            o.slices.firstNotNullOfOrNull { s -> root?.let { r -> findNode(r, s.runId)?.colorArgb } }
                ?: o.colorArgb ?: o.style?.colorArgb
        }
        val pathLeaf = payload.leafNodes.firstOrNull { it.kind == NodeKind.PATH }
        val fill = pathLeaf?.let { n -> state.swatchColors[n.id] ?: n.colorArgb }
        val stroke = pathLeaf?.let { n -> n.strokeColorArgb ?: n.colorArgb }
        state = state.copy(
            propEdit = DirectPropEdit(
                title = title,
                x = b.minX, y = b.minY, w = b.width, h = b.height,
                hasText = payload.slices.isNotEmpty(),
                hasPath = payload.leafNodes.any { it.kind == NodeKind.PATH },
                hasImage = payload.leafNodes.any { it.kind == NodeKind.IMAGE },
                hasOcr = payload.ocrObjects.isNotEmpty(),
                colorEnabled = payload.slices.isNotEmpty() || payload.leafNodes.any { it.kind == NodeKind.PATH },
                fillArgb = fill,
                strokeArgb = stroke,
                textColorArgb = color,
                count = payload.ids.size,
            ),
        )
    }

    /* --------------------------- OCR scan --------------------------- */

    fun runOcr() {
        if (state.busy != null || state.ocrBusy) return
        val bmp = pageBitmap ?: run { toast("Nothing to scan on this page"); return }
        val transform = state.pageTransform ?: return
        val ctx = appContext ?: return
        val pageIndex = state.pageIndex
        if (ocrDonePages().contains(pageIndex)) {
            toast("This page has already been scanned")
            return
        }
        val existing = state.semantic?.words?.map { it.bounds } ?: emptyList()
        state = state.copy(ocrBusy = true, busy = "Scanning page (OCR)", toolMode = DirectToolMode.NONE, placingText = false)
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.Default) { OcrEngine.run(ctx, bmp, transform) }
            }
            result.onSuccess { found ->
                val kept = if (existing.isEmpty()) found else found.filter { w -> overlapsExisting(w.bounds, existing) < 0.5f }
                ocrByPage[pageIndex] = kept
                if (pageIndex == state.pageIndex) {
                    val parsedPage = parsed
                    if (parsedPage != null) {
                        val oldSem = state.semantic
                        val newSem = TextStructureAnalyzer.analyze(parsedPage, kept)
                        val rec = SemanticReconciler(oldSem, newSem)
                        state = state.copy(
                            semantic = newSem,
                            ocrWords = kept,
                            selectedObjectIds = rec.mapAll(state.selectedObjectIds).filter { newSem.byId(it) != null },
                            lockedIds = rec.mapAll(state.lockedIds).filter { newSem.byId(it) != null }.toSet(),
                            groups = state.groups
                                .map { g -> rec.mapAll(g).filter { newSem.byId(it) != null }.toSet() }
                                .filter { it.size >= 2 },
                        )
                    }
                }
                state = state.copy(
                    ocrBusy = false, busy = null,
                    ocrDonePages = state.ocrDonePages + pageIndex,
                )
                toast(
                    if (kept.isEmpty()) "No new text recognized on this page"
                    else "OCR found ${kept.size} word${if (kept.size == 1) "" else "s"}",
                )
            }.onFailure { t ->
                Log.e(TAG, "OCR failed", t)
                state = state.copy(ocrBusy = false, busy = null)
                toast("OCR failed: ${t.message ?: "unknown error"}", long = true)
            }
        }
    }

    private fun ocrDonePages(): Set<Int> = state.ocrDonePages

    private fun overlapsExisting(w: Bounds, existing: List<Bounds>): Float {
        val area = w.area
        if (area <= 0f) return 0f
        var best = 0f
        for (e in existing) {
            val iw = min(w.maxX, e.maxX) - max(w.minX, e.minX)
            val ih = min(w.maxY, e.maxY) - max(w.minY, e.minY)
            if (iw > 0f && ih > 0f) {
                val ratio = (iw * ih) / area
                if (ratio > best) best = ratio
            }
        }
        return best
    }

    fun deleteSelected() = changeObject(state.selectedId, null)

    fun beginEdit(id: Int) {
        if (item(id) != null) state = state.copy(editingId = id, selectedId = id)
    }
    fun cancelEdit() { state = state.copy(editingId = null) }

    fun editTarget(): EditTarget? {
        val target = item(state.editingId) ?: return null
        val enabled = ElementEditor.capabilities(parsed?.tokens ?: return null, target)
        val box = target.bounds ?: Bounds.of(0f, 0f, 0f, 0f)
        val fill = state.swatchColors[target.id] ?: target.colorArgb
        return EditTarget(target, enabled, box.minX, box.minY, box.width, box.height,
            fill.takeIf { enabled.canFill }, (target.strokeColorArgb ?: target.colorArgb).takeIf { enabled.canStroke },
            target.text.takeIf { enabled.canText }, target.colorSpace,
            if (enabled.canText) fontOptions() else emptyList())
    }

    fun applyEdit(context: Context, request: EditRequest) = changeObject(state.editingId, request)

    fun applyInlineText(context: Context, id: Int, newText: String) {
        val span = item(id) ?: return
        if (span.kind == NodeKind.TEXT && span.text.orEmpty() != newText)
            changeObject(id, EditRequest(fontEntryId = AUTO_FONT_ID, newText = newText))
    }

    fun fontOptions() = fontCatalog?.options().orEmpty()
    fun fontDecisionFor(id: Int) = item(id)?.takeIf { it.kind == NodeKind.TEXT }?.let {
        fontCatalog?.explainMatch(it.font)
    }
    fun inlineFontFace(id: Int) = fontDecisionFor(id)?.match?.let { fontCatalog?.faceFor(it) }
    fun inlineFontScale(id: Int) = fontDecisionFor(id)?.match?.let {
        fontCatalog?.widthScale(item(id)?.font, it)
    } ?: 1f

    private fun changeObject(id: Int?, patch: EditRequest?) {
        if (state.busy != null || state.loading) return
        val pdf = document ?: return
        val target = item(id) ?: return
        val source = parsed?.tokens ?: return
        val index = state.pageIndex
        val catalog = fontCatalog
        state = state.copy(busy = if (patch == null) "Deleting object" else "Editing object")
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val sheet = pdf.getPage(index)
                    val snapshot = ElementEditor.snapshot(sheet) ?: byteArrayOf()
                    val outcome = if (patch == null) {
                        EditResult.Applied(ElementEditor.deleteRange(pdf, sheet, source, target.startIndex, target.endIndex))
                    } else {
                        val key = when {
                            patch.newText == null -> null
                            patch.fontEntryId == AUTO_FONT_ID -> catalog?.autoMatchId(target.font)
                            else -> patch.fontEntryId
                        }
                        val font = key?.let { catalog?.resolve(pdf, it) }
                        val scale = key?.let { catalog?.widthScale(target.font, it) } ?: 1f
                        ElementEditor.editElement(pdf, sheet, source, target, patch, font, scale).also {
                            if (font != null && it is EditResult.Applied) embeddedFonts = true
                        }
                    }
                    if (outcome is EditResult.Applied) pushUndo(index, snapshot, ocrByPage[index])
                    outcome
                }
                when (result) {
                    EditResult.Degenerate -> toast("This object has no usable transform")
                    EditResult.NoChange -> cancelEdit()
                    is EditResult.TextEncodeFailed -> toast("Unsupported characters. Try another font. " + result.chars.orEmpty(), true)
                    is EditResult.Applied -> {
                        state = state.copy(dirty = true, editingId = null, canUndo = true, canRedo = false)
                        resyncCacheAndReopen()
                        renderPage(index, keepSelection = patch != null)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(e.message ?: "Could not update this object", true)
            } finally { state = state.copy(busy = null) }
        }
    }

    fun importFont(context: Context, uri: Uri) {
        val catalog = fontCatalog ?: return toast("Open a PDF to import fonts")
        viewModelScope.launch {
            val imported = withContext(Dispatchers.IO) { catalog.importFont(uri) }
            if (imported && catalog === fontCatalog) state = state.copy(fontCatalogTick = state.fontCatalogTick + 1)
            toast(if (imported) "Font imported" else "Select a valid TrueType font or collection")
        }
    }

    fun undo() = stepHistory(undoStack, redoStack)

    fun redo() = stepHistory(redoStack, undoStack)

    private fun stepHistory(from: ArrayDeque<EditSnapshot>, to: ArrayDeque<EditSnapshot>) {
        val doc = document ?: return
        if (from.isEmpty()) return
        viewModelScope.launch {
            state = state.copy(busy = "Working")
            val entry = from.removeLast()
            historyBytes -= entry.content.size
            val pageIndex = entry.pageIndex
            withContext(Dispatchers.IO) {
                val page = doc.getPage(pageIndex)
                val current = ElementEditor.snapshot(page) ?: ByteArray(0)
                to.addLast(EditSnapshot(pageIndex, current, ocrByPage[pageIndex]))
                historyBytes += current.size
                ElementEditor.restore(doc, page, entry.content)
                restoreOcr(pageIndex, entry.ocrWords)
            }
            val samePage = pageIndex == state.pageIndex
            resyncCacheAndReopen()
            // Only carry selection/locks/groups over when undo stays on the
            // same page; jumping to another page starts with a clean selection.
            renderPage(pageIndex, keepSelection = samePage)
            state = state.copy(
                busy = null,
                pageIndex = pageIndex,
                selectedObjectIds = if (samePage) state.selectedObjectIds else emptyList(),
                toolMode = if (samePage) state.toolMode else DirectToolMode.NONE,
                placingText = false,
                placingImage = false,
                addImage = null,
                shapeRowEdit = null,
                dirty = true,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
    }

    private fun pushUndo(pageIndex: Int, content: ByteArray, ocrWords: List<OcrWordBox>?) {
        redoStack.clear()
        undoStack.addLast(EditSnapshot(pageIndex, content, ocrWords))
        historyBytes = undoStack.sumOf { it.content.size.toLong() }
        while (undoStack.size > 1 && (historyBytes > MAX_HISTORY_BYTES || undoStack.size > MAX_HISTORY))
            historyBytes -= undoStack.removeFirst().content.size
    }

    private fun clearHistory() {
        historyBytes = 0L
        listOf(undoStack, redoStack).forEach { it.clear() }
    }

    fun saveCopy(context: Context, uri: Uri) {
        val pdf = document ?: return
        state = state.copy(busy = "Writing PDF")
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    renderMutex.withLock {
                        val output = requireNotNull(context.contentResolver.openOutputStream(uri, "w")) {
                            "Destination unavailable"
                        }
                        output.use { pdf.save(it) }
                    }
                }
                state = state.copy(dirty = false)
                toast("PDF saved")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(e.message ?: "Could not write this PDF", true)
            } finally { state = state.copy(busy = null) }
        }
    }

    // Save / Save As entry point: inspects signatures, encryption and forms
    // first so the user is warned before an edited copy is written.
    fun requestSave(context: Context, uri: Uri, saveAs: Boolean = false) {
        val doc = document ?: return
        val security = try {
            DocumentSecurityCheck.inspect(doc)
        } catch (t: Throwable) {
            Log.w(TAG, "security inspection failed", t)
            DocumentSecurity(encrypted = runCatching { doc.isEncrypted }.getOrDefault(false))
        }
        if (security.needsWarning) {
            state = state.copy(
                pendingSave = PendingSave(
                    uri = uri,
                    title = if (saveAs) "Save as new PDF?" else "Save edited copy?",
                    lines = security.warningLines(),
                ),
            )
        } else {
            saveCopy(context, uri)
        }
    }

    fun confirmPendingSave(context: Context) {
        val pending = state.pendingSave ?: return
        state = state.copy(pendingSave = null)
        saveCopy(context, pending.uri)
    }

    fun cancelPendingSave() {
        state = state.copy(pendingSave = null)
    }

    private fun releaseSession() {
        closeRenderer()
        val previous = document
        document = null
        runCatching { previous?.close() }
        cacheFile?.delete()
        cacheFile = null
        clearHistory()
        resetDirectRuntime()
        parsed = null
        fontCatalog = null
        embeddedImages = false
        embeddedFonts = false
    }

    fun closeDocument() {
        releaseSession()
        state = PdfUiState()
    }

    private class RenderBundle(
        val bitmap: Bitmap,
        val parsed: ParsedPage,
        val transform: PageTransform,
        val semantic: SemanticPage,
        val ocr: List<OcrWordBox>,
    )

    private suspend fun renderPage(index: Int, keepSelection: Boolean = false) {
        val doc = document ?: return
        val prevSem = if (keepSelection) state.semantic else null
        val prevSel = if (keepSelection) state.selectedObjectIds else emptyList()
        val prevLocked = if (keepSelection) state.lockedIds else emptySet()
        val prevGroups = if (keepSelection) state.groups else emptyList()
        dragSession = null
        try {
            val result = withContext(Dispatchers.IO) {
                val page = doc.getPage(index)
                val box = page.cropBox
                val density = RENDER_DPI / 72f
                val coordinates = PageTransform(box.lowerLeftX, box.lowerLeftY, box.width, box.height, page.rotation, density)
                val extent = coordinates.toRect(coordinates.cropBounds())
                val bmp = renderPageBitmap(index, Math.round(extent.width).coerceAtLeast(1),
                    Math.round(extent.height).coerceAtLeast(1))
                val parsedPage = ContentStreamEngine.parse(page)
                val transform = coordinates
                val ocr = ocrByPage[index].orEmpty()
                val semantic = TextStructureAnalyzer.analyze(parsedPage, ocr)
                RenderBundle(bmp, parsedPage, transform, semantic, ocr)
            }
            parsed = result.parsed
            val newSem = result.semantic
            val rec = SemanticReconciler(prevSem, newSem)
            val mappedSel = rec.mapAll(prevSel).filter { newSem.byId(it) != null }
            // A freshly inserted image (or similar new leaf) can't be matched by
            // the reconciler, so select it by its expected bounds instead.
            val wanted = if (pendingSelectPage == index) pendingSelectBounds else null
            val extraSel = wanted?.let { pb ->
                newSem.leaves.firstOrNull { o ->
                    (o.kind == SemanticKind.IMAGE || o.kind == SemanticKind.PATH) &&
                        abs(o.bounds.minX - pb.minX) <= 1.5f && abs(o.bounds.minY - pb.minY) <= 1.5f &&
                        abs(o.bounds.maxX - pb.maxX) <= 1.5f && abs(o.bounds.maxY - pb.maxY) <= 1.5f
                }?.id
            }
            if (pendingSelectPage == index) {
                pendingSelectBounds = null
                pendingSelectPage = -1
            }
            val newSel = if (extraSel != null) listOf(extraSel) else mappedSel
            val newLocked = rec.mapAll(prevLocked).filter { newSem.byId(it) != null }.toSet()
            val newGroups = prevGroups
                .map { g -> rec.mapAll(g).filter { newSem.byId(it) != null }.toSet() }
                .filter { it.size >= 2 }
            pageBitmap = result.bitmap
            state = state.copy(
                bitmap = result.bitmap.asImageBitmap(),
                elementCount = result.parsed.leaves.size,
                page = result.parsed,
                pageTransform = result.transform,
                semantic = newSem,
                ocrWords = result.ocr,
                ocrDonePages = if (ocrByPage.containsKey(index)) state.ocrDonePages + index else state.ocrDonePages,
                swatchColors = sampleLeafColors(result.bitmap, result.parsed.leaves, result.transform),
                selectedId = null,
                expanded = collectGroupIds(result.parsed.root),
                selectedObjectIds = newSel,
                lockedIds = newLocked,
                groups = newGroups,
                drag = null,
                error = null,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "render failed page=$index", t)
            state = state.copy(error = t.message ?: "Failed to render page")
        }
    }

    private fun sampleLeafColors(bmp: Bitmap, leaves: List<DrawNode>, t: PageTransform): Map<Int, Int> =
        buildMap {
            leaves.forEach { obj ->
                if (obj.kind !in setOf(NodeKind.PATH, NodeKind.IMAGE)) return@forEach
                val center = obj.bounds?.let { t.toRect(it).center } ?: return@forEach
                val pixel = bmp.getPixel(center.x.toInt().coerceIn(0, bmp.width - 1),
                    center.y.toInt().coerceIn(0, bmp.height - 1))
                if (Color.alpha(pixel) > 0) put(obj.id, pixel or Color.BLACK)
            }
        }

    private fun raster(index: Int, width: Int, height: Int, mapping: Matrix?): Bitmap {
        val engine = checkNotNull(pdfRenderer)
        return engine.openPage(index).use { page ->
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { output ->
                output.eraseColor(Color.WHITE)
                page.render(output, null, mapping, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    private suspend fun renderPageBitmap(index: Int, pxW: Int, pxH: Int) = renderMutex.withLock {
        try { raster(index, pxW, pxH, null) }
        catch (e: Exception) {
            Log.w(TAG, "Using PDFBox for page " + index, e)
            PDFRenderer(checkNotNull(document)).renderImageWithDPI(index, RENDER_DPI)
        }
    }

    suspend fun renderRegion(pageIndex: Int, left: Float, top: Float, right: Float, bottom: Float,
                             outW: Int, outH: Int): Bitmap? {
        if (right - left < 1 || bottom - top < 1) return null
        val width = outW.coerceIn(1, MAX_TILE_PX)
        val height = outH.coerceIn(1, MAX_TILE_PX)
        val x = width / (right - left)
        val y = height / (bottom - top)
        val factor = RENDER_DPI / 72f
        return withContext(Dispatchers.IO) {
            renderMutex.withLock {
                val source = document ?: return@withLock null
                if (pdfRenderer == null || pageIndex !in 0 until source.numberOfPages) return@withLock null
                if (source.getPage(pageIndex).rotation % 360 != 0) return@withLock null
                val matrix = Matrix().apply {
                    setValues(floatArrayOf(factor*x, 0f, -left*x, 0f, factor*y, -top*y, 0f, 0f, 1f))
                }
                runCatching { raster(pageIndex, width, height, matrix) }.getOrNull()
            }
        }
    }

    private fun openRenderer(file: File) {
        pdfRenderer = runCatching {
            val handle = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try { PdfRenderer(handle) } catch (e: Exception) { handle.close(); throw e }
        }.getOrNull()
    }

    private fun closeRenderer() {
        val engine = pdfRenderer
        pdfRenderer = null
        runCatching { engine?.close() }
    }

    private suspend fun resyncCacheAndReopen() = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            val pdf = document ?: return@withLock
            val prior = cacheFile ?: return@withLock
            val fresh = File.createTempFile("edited-", ".pdf", prior.parentFile)
            try {
                val increment = !embeddedImages && !embeddedFonts &&
                    runCatching { fresh.outputStream().use { pdf.saveIncremental(it) } }.isSuccess
                if (!increment) fresh.outputStream().use { pdf.save(it) }
                closeRenderer()
                openRenderer(fresh)
                cacheFile = fresh
                prior.delete()
            } finally {
                if (cacheFile !== fresh) fresh.delete()
            }
            Unit
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        val field = OpenableColumns.DISPLAY_NAME
        return runCatching {
            context.contentResolver.query(uri, arrayOf(field), null, null, null)?.use {
                if (it.moveToNext()) it.getString(it.getColumnIndexOrThrow(field)) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "FreePdfTool.pdf"
    }

    override fun onCleared() {
        releaseSession()
        super.onCleared()
    }

    companion object {
        const val RENDER_DPI = 144f
        private const val TAG = "FreePdfTool"
        private const val MAX_HISTORY_BYTES = 16777216L
        private const val MAX_HISTORY = 50
        private const val MAX_TILE_PX = 4096
    }
}

private class EditSnapshot(
    val pageIndex: Int,
    val content: ByteArray,
    val ocrWords: List<OcrWordBox>? = null,
)

class EditTarget(
    val node: DrawNode,
    val caps: EditCaps,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val fillArgb: Int?,
    val strokeArgb: Int?,
    val text: String?,
    val colorSpace: String?,
    val fontOptions: List<FontOption> = emptyList(),
)

data class PdfUiState(
    val loading: Boolean = false,
    val busy: String? = null,
    val hasDocument: Boolean = false,
    val bitmap: ImageBitmap? = null,
    val pageIndex: Int = 0,
    val pageCount: Int = 0,
    val elementCount: Int = 0,
    val fileName: String = "",
    val page: ParsedPage? = null,
    val pageTransform: PageTransform? = null,
    val selectedId: Int? = null,
    val editingId: Int? = null,
    val swatchColors: Map<Int, Int> = emptyMap(),
    val revealTick: Int = 0,
    val expanded: Set<Int> = emptySet(),
    val showRaw: Boolean = false,
    val dirty: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val documentToken: Int = 0,
    val fontCatalogTick: Int = 0,
    val error: String? = null,
    // Direct edit mode
    val directMode: Boolean = false,
    val granularity: Granularity = Granularity.BLOCK,
    val semantic: SemanticPage? = null,
    val selectedObjectIds: List<String> = emptyList(),
    val lockedIds: Set<String> = emptySet(),
    val groups: List<Set<String>> = emptyList(),
    val hasClipboard: Boolean = false,
    val snapGrid: Boolean = false,
    val multiSelect: Boolean = false,
    val toolMode: DirectToolMode = DirectToolMode.NONE,
    val placingText: Boolean = false,
    val placingImage: Boolean = false,
    val ocrWords: List<OcrWordBox> = emptyList(),
    val ocrDonePages: Set<Int> = emptySet(),
    val ocrBusy: Boolean = false,
    val textEdit: DirectTextEdit? = null,
    val propEdit: DirectPropEdit? = null,
    val rowEdit: DirectRowEdit? = null,
    val shapeRowEdit: DirectShapeRowEdit? = null,
    val addText: DirectAddText? = null,
    val addImage: DirectAddImage? = null,
    val pendingSave: PendingSave? = null,
    val drag: DragPreview? = null,
)

// Armed direct-manipulation tool from the context toolbar. NONE is the normal
// select/drag behavior; the other modes make a one-finger drag anywhere on the
// canvas act on the current selection.
enum class DirectToolMode { NONE, MOVE, RESIZE, ROTATE }

// Bounds returned by the VM when a drag starts on an unselected object.
data class DragTarget(val bounds: Bounds, val others: List<Bounds>)

// A point in PDF user space (y grows up) used by previews and selection hulls.
data class Pt(val x: Float, val y: Float)

// Blue selection box handed to the canvas. The outline is the 4 PDF-space
// corners (BL, BR, TR, TL); parts are the boxes of the individual objects.
data class SelectionFrame(
    val outline: List<Pt>,
    val bounds: Bounds,
    val parts: List<List<Pt>>,
    val locked: Boolean,
    val editable: Boolean,
)

// Live preview of an in-progress finger drag, in PDF user space. The canvas
// maps every point through the page transform, so rotated pages and zoom work.
data class DragPreview(
    val label: String,
    val outline: List<Pt>,
    val parts: List<List<Pt>> = emptyList(),
    // x coordinates of vertical alignment guides, y coordinates of horizontal ones.
    val guidesX: List<Float> = emptyList(),
    val guidesY: List<Float> = emptyList(),
    val rotationDeg: Float? = null,
)

private enum class DragKind { MOVE, RESIZE, ROTATE }

private class DragSession(
    val kind: DragKind,
    val handle: HandleId,
    val start: Bounds,
    val parts: List<Bounds>,
    val others: List<Bounds>,
    val page: Bounds,
    val centerX: Float,
    val centerY: Float,
    val pressX: Float,
    val pressY: Float,
) {
    var moved = false
    var dx = 0f
    var dy = 0f
    var sx = 1f
    var sy = 1f
    var ax = 0f
    var ay = 0f
    var deg = 0f
}

data class DirectTextEdit(
    val objectId: String,
    val text: String,
    val fontSize: Float,
    val colorArgb: Int,
    val keepFont: Boolean = true,
    val fallbackFontId: String? = null,
    val fontName: String? = null,
    val isOcr: Boolean = false,
    val bounds: Bounds? = null,
    val lineCount: Int = 1,
)

data class DirectPropEdit(
    val title: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val hasText: Boolean = false,
    val hasPath: Boolean = false,
    val hasImage: Boolean = false,
    val hasOcr: Boolean = false,
    val colorEnabled: Boolean = false,
    val fillArgb: Int? = null,
    val strokeArgb: Int? = null,
    val textColorArgb: Int? = null,
    val count: Int = 1,
)

data class DirectRowEdit(
    val tableId: String,
    val rowIndex: Int,
    val cells: List<String>,
    val columnBounds: List<Bounds> = emptyList(),
    val rowBounds: Bounds? = null,
    val tableRowCount: Int = 0,
)

data class DirectAddText(
    val x: Float,
    val y: Float,
    val pageW: Float = 612f,
    val pageH: Float = 792f,
)

// Placement sheet state for a picked image. x/y is the bottom-left corner of
// the image in PDF user space; w/h is its printed size in PDF points.
data class DirectAddImage(
    val preview: ImageBitmap? = null,
    val pxW: Int,
    val pxH: Int,
    val pageMinX: Float,
    val pageMinY: Float,
    val pageW: Float,
    val pageH: Float,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
) {
    val aspect: Float get() = if (pxH > 0 && pxW > 0) pxW.toFloat() / pxH.toFloat() else 1f
}

// Sheet state for adding/deleting rows of vector circles/ellipses.
data class DirectShapeRowEdit(
    val leafId: Int,
    val rowIndex: Int,
    val rowCount: Int,
    val shapesInRow: Int,
    val kindLabel: String,
    val rowBounds: Bounds,
    val gapAbove: Float,
    val gapBelow: Float,
    val hasAbove: Boolean,
    val hasBelow: Boolean,
)

data class PendingSave(
    val uri: Uri,
    val title: String,
    val lines: List<String>,
)

// OCR text is typeset at ~1.05x the detected word height (ink height is about
// 0.7 em) with the baseline slightly above the bottom of the box.
private const val OCR_FONT_SCALE = 1.05f
private const val OCR_BASELINE = 0.18f
