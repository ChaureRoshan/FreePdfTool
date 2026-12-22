package CHAURE.FreePdfTool.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PageTransformTest {
    @Test fun rotatedCropsAndDragVectors() {
        val points = mapOf(0 to (6 to 26), 90 to (14 to 6), 180 to (14 to 14),
            270 to (26 to 14), -90 to (26 to 14), 450 to (14 to 6))
        for ((degrees, target) in points) {
            val page = PageTransform(-5f, 10f, 10f, 20f, degrees, 2f)
            val pixel = page.toBitmap(-2f, 17f)
            assertEquals(target.first.toFloat(), pixel.x, .001f)
            assertEquals(target.second.toFloat(), pixel.y, .001f)
            val pdf = page.fromBitmap(pixel.x, pixel.y)
            assertEquals(-2f, pdf.x, .001f)
            assertEquals(17f, pdf.y, .001f)
            val drag = page.deltaFromBitmap(3f, -8f)
            val moved = page.toBitmap(pdf.x + drag.x, pdf.y + drag.y)
            assertEquals(pixel.x + 3f, moved.x, .001f)
            assertEquals(pixel.y - 8f, moved.y, .001f)
            val box = page.toRect(page.cropBounds())
            assertEquals(0f, box.left, .001f)
            assertEquals(0f, box.top, .001f)
            assertEquals(800f, box.width * box.height, .001f)
        }
    }
}
