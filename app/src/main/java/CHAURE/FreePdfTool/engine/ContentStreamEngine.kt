// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.engine

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColorSpace
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import kotlin.math.*

object ContentStreamEngine {
    fun parse(page: PDPage): ParsedPage {
        val stream = PDFStreamParser(page).apply { parse() }
        val input = stream.tokens.toList()
        return PageReader(page.resources, input).read()
    }

    private data class Ink(val space: String = "DeviceGray", val argb: Int? = null) {
        val label get() = when (space) {
            "DeviceGray", "G" -> "Gray"
            "DeviceRGB" -> "RGB"
            "DeviceCMYK" -> "CMYK"
            else -> space
        }
    }
    private data class State(
        var transform: Affine = Affine.IDENTITY, var thickness: Float = 1f,
        var interior: Ink = Ink(), var outline: Ink = Ink(),
        var face: PDFont? = null, var key: String? = null, var size: Float = 0f,
        var horizontal: Float = 1f, var baseline: Float = 0f, var mode: Int = 0,
        var tracking: Float = 0f, var spaces: Float = 0f, var leading: Float = 0f,
    )
    private class Layer(val index: Int, val saved: State) {
        val objects = mutableListOf<DrawNode>()
    }
    private class Outline(val first: Int) {
        val box = Bounds.empty()
        val curves = mutableListOf<FloatArray>()
        var simple = true
        var closed = false
        var moves = 0
        var x = 0f
        var y = 0f
    }

    private class PageReader(val resources: PDResources?, val input: List<Any>) {
        private var state = State()
        private val layers = ArrayDeque<Layer>().apply { addLast(Layer(0, state)) }
        private val elements = mutableListOf<DrawNode>()
        private var serial = 1
        private var path: Outline? = null
        private var block = -1
        private val spans = mutableListOf<DrawNode>()
        private var line = Affine.IDENTITY
        private var pen = line

        fun read(): ParsedPage {
            var base = 0
            input.forEachIndexed { end, token ->
                if (token is Operator) {
                    dispatch(token.name, base, end)
                    base = end + 1
                }
            }
            if (block >= 0) finishText(input.lastIndex)
            while (layers.size > 1) pop(input.lastIndex)
            val children = layers.first().objects
            val root = DrawNode(0, NodeKind.GROUP, "Page", "", 0, input.lastIndex,
                union(children), null, "", children)
            return ParsedPage(input, root, elements)
        }

        private fun union(nodes: List<DrawNode>) = Bounds.unionOf(nodes.mapNotNull { it.bounds }).takeIf { it.isValid }
        private fun emit(node: DrawNode) {
            elements.add(node)
            layers.last().objects.add(node)
        }
        private fun pop(end: Int) {
            if (layers.size == 1) return
            val layer = layers.removeLast()
            state = layer.saved
            if (layer.objects.isEmpty()) return
            layers.last().objects.add(DrawNode(serial++, NodeKind.GROUP, "Group",
                layer.objects.size.toString() + " objects", layer.index, end, union(layer.objects),
                null, "q … Q", layer.objects))
        }
        private fun syntax(start: Int, end: Int): String =
            input.subList(start, end + 1).joinToString(" ", limit = 70) { value ->
                when (value) {
                    is Operator -> value.name
                    is COSName -> "/" + value.name
                    is COSString -> "(" + value.string.take(96) + ")"
                    is COSNumber -> value.floatValue().toString()
                    is COSArray -> "[" + value.size() + " entries]"
                    else -> value.toString().take(80)
                }
            }

        private fun dispatch(op: String, start: Int, end: Int) {
            val args = input.subList(start, end)
            fun n(i: Int) = (args.getOrNull(i) as? COSNumber)?.floatValue() ?: 0f
            fun matrix() = Affine(n(0), n(1), n(2), n(3), n(4), n(5))
            val name = args.firstOrNull() as? COSName
            when (op) {
                "q" -> layers.addLast(Layer(start, state.copy()))
                "Q" -> pop(end)
                "cm" -> state.transform = matrix().then(state.transform)
                "w" -> state.thickness = n(0)
                "cs" -> if (name != null) state.interior = Ink(name.name)
                "CS" -> if (name != null) state.outline = Ink(name.name)
                "g","G","k","K","rg","RG","sc","scn","SC","SCN" -> {
                    val fill = op[0].isLowerCase()
                    val model = when (op.lowercase()) {
                        "g" -> "DeviceGray"
                        "rg" -> "DeviceRGB"
                        "k" -> "DeviceCMYK"
                        else -> (if (fill) state.interior else state.outline).space
                    }
                    val ink = runCatching { color(model, FloatArray(args.size) { n(it) }) }.getOrDefault(Ink(model))
                    if (fill) state.interior = ink else state.outline = ink
                }
                "BT" -> {
                    block = start
                    spans.clear()
                    line = Affine.IDENTITY
                    pen = line
                }
                "ET" -> finishText(end)
                "Tf" -> {
                    state.key = name?.name
                    state.face = runCatching { name?.let { resources?.getFont(it) } }.getOrNull()
                    state.size = n(1)
                }
                "Tm" -> { line = matrix(); pen = line }
                "Td", "TD" -> {
                    if (op == "TD") state.leading = -n(1)
                    shift(n(0), n(1))
                }
                "T*" -> shift(0f, -state.leading)
                "Tz" -> state.horizontal = n(0) / 100f
                "Tr" -> state.mode = n(0).toInt()
                "TL" -> state.leading = n(0)
                "Tw" -> state.spaces = n(0)
                "Tc" -> state.tracking = n(0)
                "Ts" -> state.baseline = n(0)
                "Tj","TJ","'","\"" -> if (block >= 0) {
                    if (op == "\"") { state.spaces = n(0); state.tracking = n(1) }
                    if (op.length == 1) shift(0f, -state.leading)
                    span(start, end, args.lastOrNull())
                }
                "Do", "BI" -> image(name, start, end)
                "m","l","c","v","y","re","h" -> {
                    val contour = path ?: Outline(start).also { path = it }
                    fun point(x: Float, y: Float) {
                        contour.x = x
                        contour.y = y
                        val transform = state.transform
                        contour.box.include(transform.mapX(x,y), transform.mapY(x,y))
                    }
                    when (op) {
                        "m" -> { contour.moves++; point(n(0), n(1)) }
                        "h" -> contour.closed = true
                        "re" -> {
                            contour.simple = false
                            for (x in listOf(n(0), n(0)+n(2))) for (y in listOf(n(1), n(1)+n(3))) point(x,y)
                        }
                        else -> {
                            if (op == "c" && args.size == 6)
                                contour.curves.add(floatArrayOf(contour.x, contour.y, n(0), n(1), n(2), n(3), n(4), n(5)))
                            else contour.simple = false
                            for (i in 0 until args.size - 1 step 2) point(n(i), n(i+1))
                        }
                    }
                }
                "n" -> path = null
                "f","f*","F","S","s","b","b*","B","B*" -> {
                    path?.let { draw(it, op, end) }
                    path = null
                }
            }
        }

        private fun color(space: String, v: FloatArray): Ink {
            fun component(i: Int) = v.getOrElse(i) { 0f }.coerceIn(0f, 1f)
            val rgb = when (space) {
                "DeviceGray","G" -> FloatArray(3) { component(0) }
                "DeviceRGB","RGB" -> FloatArray(3) { component(it) }
                "DeviceCMYK","CMYK" -> FloatArray(3) { 1f - min(1f, component(it) + component(3)) }
                else -> runCatching {
                    PDColorSpace.create(COSName.getPDFName(space), resources).toRGB(v)
                }.getOrNull() ?: return Ink(space)
            }
            var packed = 255
            for (channel in rgb.take(3)) packed = (packed shl 8) or (channel.coerceIn(0f,1f) * 255).roundToInt()
            return Ink(space, packed)
        }

        private fun shift(x: Float, y: Float) {
            line = Affine.translate(x, y).then(line)
            pen = line
        }
        private fun span(start: Int, end: Int, value: Any?) {
            val glyphs = mutableListOf<GlyphBox>()
            val chunks = mutableListOf<ShowAtom>()
            val initial = pen.then(state.transform)
            var offset = 0
            fun advance(width: Float) { pen = Affine.translate(width, 0f).then(pen) }
            fun decode(string: COSString) {
                val bytes = string.bytes
                chunks.add(ShowAtom.Str(bytes, offset))
                val data = ByteArrayInputStream(bytes)
                val font = state.face
                while (data.available() > 0) {
                    val before = data.available()
                    val code = runCatching { font?.readCode(data) }.getOrNull()
                    val current = if (data.available() == before) data.read() else code ?: 0
                    val char = runCatching { font?.toUnicode(current) }.getOrNull()
                        ?: if (current in 32..126) current.toChar().toString() else ""
                    val gap = current == 32 || (char.isNotEmpty() && char.isBlank())
                    val em = runCatching { font?.getDisplacement(current)?.x }.getOrNull() ?: .5f
                    val extra = if (current == 32 && before - data.available() == 1) state.spaces else 0f
                    val distance = (em * state.size + state.tracking + extra) * state.horizontal
                    val map = pen.then(state.transform)
                    val y = state.baseline
                    val height = abs(state.size)
                    val rect = map.mapBounds(Bounds.of(min(0f,distance), y - .25f * height, abs(distance), height))
                    glyphs.add(GlyphBox(if (gap) " " else char, rect, map.mapX(0f,y), map.mapY(0f,y),
                        map.mapX(distance,y), map.mapY(distance,y), offset + bytes.size - before,
                        offset + bytes.size - data.available(), gap, distance, pen))
                    advance(distance)
                }
                offset += bytes.size
            }
            when (value) {
                is COSString -> decode(value)
                is COSArray -> for (entry in value) when (entry) {
                    is COSString -> decode(entry)
                    is COSNumber -> {
                        val adjustment = entry.floatValue()
                        chunks.add(ShowAtom.Adjust(adjustment))
                        advance(-adjustment * state.horizontal * state.size / 1000f)
                    }
                }
            }
            if (glyphs.isEmpty()) return
            val content = glyphs.joinToString("") { it.text }
            spans.add(DrawNode(serial++, NodeKind.TEXT, "Text " + content.take(48), description(), start, end,
                Bounds.unionOf(glyphs.map { it.bounds }), state.interior.argb, syntax(start,end), emptyList(),
                content, state.transform, state.face, state.key, state.size, state.interior.label, glyphs,
                initial, chunks, state.mode, hScale = state.horizontal, charSpacing = state.tracking,
                wordSpacing = state.spaces, rise = state.baseline, strokeColorArgb = state.outline.argb))
        }
        private fun description() = state.key.orEmpty() + " " + state.size + " pt"
        private fun finishText(end: Int) {
            if (block >= 0 && spans.isNotEmpty()) {
                val content = spans.joinToString("") { it.text.orEmpty() }
                emit(DrawNode(serial++, NodeKind.TEXT, "Text " + content.take(64), description(), block, end,
                    union(spans), state.interior.argb, syntax(block,end), spans.toList(), content, state.transform,
                    state.face, state.key, state.size, state.interior.label, effMatrix = spans.first().effMatrix,
                    textRenderMode = state.mode))
            }
            spans.clear()
            block = -1
        }

        private fun image(name: COSName?, start: Int, end: Int) {
            val source = runCatching { name?.let { resources?.getXObject(it) } }.getOrNull()
            val form = source as? PDFormXObject
            val box = form?.bBox?.let { Bounds.of(it.lowerLeftX, it.lowerLeftY, it.width, it.height) }
                ?: Bounds.of(0f,0f,1f,1f)
            val info = if (source is PDImageXObject) " " + source.width + " × " + source.height else ""
            emit(DrawNode(serial++, NodeKind.IMAGE, if (form == null) "Image" else "Form",
                name?.name.orEmpty() + info, start, end, state.transform.mapBounds(box), null,
                syntax(start,end), emptyList(), ctm = state.transform, strokeWidth = state.thickness))
        }
        private fun draw(outline: Outline, op: String, end: Int) {
            if (!outline.box.isValid) return
            val stroke = op == "S" || op == "s"
            val ink = if (stroke) state.outline else state.interior
            val shape = if (outline.simple && outline.moves == 1 && outline.curves.isNotEmpty())
                classifyEllipsePath(outline.curves, outline.closed) else null
            val title = when {
                stroke -> "Stroke"
                op.startsWith("b", true) -> "Fill and stroke"
                else -> "Fill"
            }
            emit(DrawNode(serial++, NodeKind.PATH, title, outline.box.width.toInt().toString() + " × " +
                outline.box.height.toInt(), outline.first, end, outline.box, ink.argb,
                syntax(outline.first,end), emptyList(), ctm = state.transform, colorSpace = ink.label,
                strokeWidth = state.thickness, pathShape = shape, strokeColorArgb = state.outline.argb))
        }
        private fun classifyEllipsePath(segments: List<FloatArray>, closedFlag: Boolean): PathShape? {
            val n = segments.size
            if (n < 2) return null
            val steps = 64
            val xs = FloatArray(n * (steps + 1))
            val ys = FloatArray(n * (steps + 1))
            var count = 0
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (i in 0 until n) {
                val s = segments[i]
                for (k in 0..steps) {
                    val t = k / steps.toFloat()
                    val mt = 1f - t
                    val b0 = mt * mt * mt
                    val b1 = 3f * mt * mt * t
                    val b2 = 3f * mt * t * t
                    val b3 = t * t * t
                    val x = b0 * s[0] + b1 * s[2] + b2 * s[4] + b3 * s[6]
                    val y = b0 * s[1] + b1 * s[3] + b2 * s[5] + b3 * s[7]
                    xs[count] = x
                    ys[count] = y
                    count++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
            val w = maxX - minX
            val h = maxY - minY
            if (w < 0.5f || h < 0.5f) return null
            val startX = segments.first()[0]
            val startY = segments.first()[1]
            val endX = segments.last()[6]
            val endY = segments.last()[7]
            val closeTol = max(0.08f, 0.02f * max(w, h))
            if (!closedFlag && hypot(endX - startX, endY - startY) > closeTol) return null
            // Verify segment continuity too (a single closed loop).
            for (i in 1 until n) {
                val p = segments[i - 1]
                val s = segments[i]
                if (hypot(s[0] - p[6], s[1] - p[7]) > closeTol) return null
            }
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val rx = w * 0.5f
            val ry = h * 0.5f
            if (rx <= 0.05f || ry <= 0.05f) return null
            var quadrants = 0
            for (i in 0 until count) {
                val nx = (xs[i] - cx) / rx
                val ny = (ys[i] - cy) / ry
                val r = hypot(nx, ny)
                if (r < 0.94f || r > 1.06f) return null
                val ang = atan2(ny, nx)
                val q = (((ang + PI) / (PI / 2f)).toInt()).coerceIn(0, 3)
                quadrants = quadrants or (1 shl q)
            }
            if (quadrants != 0xF) return null

            val twoPi = (2.0 * PI).toFloat()
            var totalSweep = 0f
            var winding = 0
            for (s in segments) {
                val n0x = (s[0] - cx) / rx
                val n0y = (s[1] - cy) / ry
                val n3x = (s[6] - cx) / rx
                val n3y = (s[7] - cy) / ry
                val r0 = hypot(n0x, n0y)
                val r3 = hypot(n3x, n3y)
                if (kotlin.math.abs(r0 - 1f) > 0.06f || kotlin.math.abs(r3 - 1f) > 0.06f) return null
                val c1x = (s[2] - cx) / rx
                val c1y = (s[3] - cy) / ry
                val c2x = (s[4] - cx) / rx
                val c2y = (s[5] - cy) / ry
                val d0x = c1x - n0x
                val d0y = c1y - n0y
                val d3x = n3x - c2x
                val d3y = n3y - c2y
                val l0 = hypot(d0x, d0y)
                val l3 = hypot(d3x, d3y)
                if (l0 < 0.03f || l3 < 0.03f) return null
                // Handle directions must be tangential (perpendicular to the radius).
                if (kotlin.math.abs(n0x * d0x + n0y * d0y) > 0.2f * l0) return null
                if (kotlin.math.abs(n3x * d3x + n3y * d3y) > 0.2f * l3) return null
                val alpha = (l0 + l3) * 0.5f
                if (kotlin.math.abs(l0 - l3) > max(0.06f, 0.2f * alpha)) return null
                val ccw0 = n0x * d0y - n0y * d0x
                val ccw3 = n3x * d3y - n3y * d3x
                if (kotlin.math.abs(ccw0) < 1e-4f || kotlin.math.abs(ccw3) < 1e-4f) return null
                val s0 = if (ccw0 > 0f) 1 else -1
                val s3 = if (ccw3 > 0f) 1 else -1
                if (s0 != s3) return null
                if (winding == 0) winding = s0 else if (winding != s0) return null
                var delta = atan2(n0x * n3y - n0y * n3x, n0x * n3x + n0y * n3y)
                if (s0 > 0) {
                    if (delta <= 1e-4f) delta += twoPi
                } else {
                    if (delta >= -1e-4f) delta -= twoPi
                }
                val sweep = kotlin.math.abs(delta)
                if (sweep > PI * 1.05f) return null
                val expected = (4f / 3f) * kotlin.math.tan(sweep / 4f)
                if (kotlin.math.abs(alpha - expected) > max(0.07f, 0.18f * expected)) return null
                totalSweep += sweep
            }
            if (kotlin.math.abs(totalSweep - twoPi) > 0.06f * twoPi) return null
            val ratio = rx / ry
            return if (ratio in 0.9f..1.1112f) PathShape.CIRCLE else PathShape.ELLIPSE
        }

    }
}
