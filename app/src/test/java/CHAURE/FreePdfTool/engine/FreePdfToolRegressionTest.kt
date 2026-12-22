// Copyright (c) 2026 Roshan Chaure
package CHAURE.FreePdfTool.engine

import org.junit.Assert.*
import org.junit.Test

class FreePdfToolRegressionTest {
    @Test fun rejectedEditLeavesTheOriginalPageUntouched() {
        PdfTestKit.load(listOf("10 10 20 25 re f")).use { doc ->
            val page = doc.getPage(0)
            val parsed = ContentStreamEngine.parse(page)
            val before = ElementEditor.snapshot(page)
            val result = ElementEditor.editElement(doc, page, parsed.tokens, parsed.leaves.single(),
                EditRequest(dx = Float.NaN))
            assertSame(EditResult.Degenerate, result)
            assertArrayEquals(before, ElementEditor.snapshot(page))
        }
    }

    @Test fun nestedPaintRestoresParentColor() {
        PdfTestKit.load(listOf("1 0 0 rg q 0 1 0 rg 5 10 10 10 re f Q 30 10 10 10 re f")).use { doc ->
            val items = ContentStreamEngine.parse(doc.getPage(0)).leaves
            assertEquals(listOf(0xff00ff00.toInt(), 0xffff0000.toInt()), items.map { it.colorArgb })
        }
    }

    @Test fun textRiseAndArrayOffsetsSurviveParsing() {
        PdfTestKit.load(listOf("BT /F1 12 Tf 20 30 Td 5 Ts [(AB) -100 (CD)] TJ ET")).use { doc ->
            val text = PdfTestKit.runs(ContentStreamEngine.parse(doc.getPage(0))).single()
            assertEquals("ABCD", text.text)
            assertEquals(35f, text.glyphs.first().y0, .001f)
            assertEquals(listOf(0,1,2,3), text.glyphs.map { it.byteStart })
            assertEquals(3, text.showAtoms.size)
        }
    }
}
