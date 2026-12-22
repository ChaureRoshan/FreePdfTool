// Copyright (c) 2026 Roshan Chaure. All rights reserved for original contributions.
package CHAURE.FreePdfTool.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// 2D affine transform matching a PDF matrix [a b c d e f]; row-vector convention.
class Affine(
    val a: Float,
    val b: Float,
    val c: Float,
    val d: Float,
    val e: Float,
    val f: Float,
) {
    private fun linearX(x: Float, y: Float) = x * a + y * c
    private fun linearY(x: Float, y: Float) = x * b + y * d

    fun then(o: Affine) = Affine(
        o.linearX(a, b), o.linearY(a, b),
        o.linearX(c, d), o.linearY(c, d),
        o.mapX(e, f), o.mapY(e, f),
    )

    fun mapX(x: Float, y: Float): Float = linearX(x, y) + e
    fun mapY(x: Float, y: Float): Float = linearY(x, y) + f

    fun inverse(): Affine? {
        val determinant = a.toDouble() * d - b.toDouble() * c
        if (!determinant.isFinite() || abs(determinant) < 0.000001) return null
        fun ratio(n: Double) = (n / determinant).toFloat()
        return Affine(ratio(d.toDouble()), ratio(-b.toDouble()),
            ratio(-c.toDouble()), ratio(a.toDouble()),
            ratio(c.toDouble() * f - d.toDouble() * e),
            ratio(b.toDouble() * e - a.toDouble() * f))
    }

    fun mapVector(x: Float, y: Float) = linearX(x, y) to linearY(x, y)
    fun horizontalScale() = hypot(a, b)

    fun mapBounds(b: Bounds): Bounds {
        if (!b.isValid) return Bounds.empty()
        // Project each source interval separately, including reflections and shear.
        val x1 = a * b.minX
        val x2 = a * b.maxX
        val x3 = c * b.minY
        val x4 = c * b.maxY
        val y1 = this.b * b.minX
        val y2 = this.b * b.maxX
        val y3 = d * b.minY
        val y4 = d * b.maxY
        return Bounds(minOf(x1, x2) + minOf(x3, x4) + e, minOf(y1, y2) + minOf(y3, y4) + f,
            maxOf(x1, x2) + maxOf(x3, x4) + e, maxOf(y1, y2) + maxOf(y3, y4) + f)
    }

    private fun around(x: Float, y: Float) =
        Affine(a, b, c, d, x - linearX(x,y), y - linearY(x,y))

    companion object {
        val IDENTITY = scale(1f, 1f)
        fun translate(tx: Float, ty: Float) = Affine(1f,0f,0f,1f,tx,ty)
        fun scale(sx: Float, sy: Float) = Affine(sx,0f,0f,sy,0f,0f)
        fun rotate(degrees: Float): Affine {
            val angle = degrees.toDouble() * (Math.PI / 180.0)
            val cosine = cos(angle).toFloat()
            val sine = sin(angle).toFloat()
            return Affine(cosine,sine,-sine,cosine,0f,0f)
        }
        fun rotateAbout(degrees: Float, cx: Float, cy: Float) = rotate(degrees).around(cx,cy)
        fun scaleAbout(sx: Float, sy: Float, ax: Float, ay: Float) = scale(sx,sy).around(ax,ay)
    }
}

class Bounds(var minX: Float, var minY: Float, var maxX: Float, var maxY: Float) {
    val width get() = maxX - minX
    val height get() = maxY - minY
    val centerX get() = minX / 2f + maxX / 2f
    val centerY get() = minY / 2f + maxY / 2f
    val isValid get() = minX <= maxX && minY <= maxY && minX.isFinite() &&
        minY.isFinite() && maxX.isFinite() && maxY.isFinite()
    val area get() = if (isValid) height * width else 0f

    fun contains(x: Float, y: Float) = x in minX..maxX && y in minY..maxY
    fun containsBounds(o: Bounds) = o.isValid && contains(o.minX,o.minY) && contains(o.maxX,o.maxY)
    fun intersects(o: Bounds) = maxOf(minX,o.minX) <= minOf(maxX,o.maxX) &&
        maxOf(minY,o.minY) <= minOf(maxY,o.maxY)

    fun include(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        minX = minOf(minX,x)
        maxX = maxOf(maxX,x)
        minY = minOf(minY,y)
        maxY = maxOf(maxY,y)
    }
    fun includeBounds(o: Bounds) {
        if (o.isValid) {
            include(o.maxX,o.maxY)
            include(o.minX,o.minY)
        }
    }
    fun inflated(dx: Float, dy: Float = dx) = Bounds(minX-dx,minY-dy,maxX+dx,maxY+dy)
    fun copy() = inflated(0f)
    fun union(o: Bounds) = copy().apply { includeBounds(o) }

    companion object {
        fun of(x: Float, y: Float, w: Float, h: Float) = Bounds(x,y,x+w,y+h)
        fun empty() = Bounds(Float.MAX_VALUE,Float.MAX_VALUE,-Float.MAX_VALUE,-Float.MAX_VALUE)
        fun unionOf(items: Iterable<Bounds>) = empty().apply { items.forEach(::includeBounds) }
    }
}

inline fun forCorners(b: Bounds, f: (Float, Float) -> Unit) {
    for (edge in 0..3) {
        val x = if (edge == 1 || edge == 2) b.maxX else b.minX
        f(x, if (edge < 2) b.minY else b.maxY)
    }
}
