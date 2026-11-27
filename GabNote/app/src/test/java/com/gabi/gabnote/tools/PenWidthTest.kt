package com.gabi.gabnote.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PenWidthTest {
    /** Tab M11: ~207 ppp → 8.15 px por mm. */
    private val pxPerMm = 207f / 25.4f

    @Test fun snapsToTenthsInsideRange() {
        assertEquals(0.7f, PenWidth.snap(0.68f), 1e-4f)
        assertEquals(0.1f, PenWidth.snap(0.01f), 1e-4f)
        assertEquals(2.0f, PenWidth.snap(3.4f), 1e-4f)
    }

    @Test fun tenthOfMillimetreStaysVisible() {
        assertTrue(PenWidth.screenPx(0.1f, pxPerMm) >= PenWidth.MIN_VISIBLE_PX)
        assertTrue(PenWidth.screenPx(0.2f, pxPerMm) > PenWidth.screenPx(0.1f, pxPerMm))
    }

    @Test fun sizesInScreenMillimetresAtFitZoom() {
        for (mm in listOf(0.5f, 1.0f, 2.0f)) {
            for (fit in listOf(1f, 0.625f)) { // horizontal y vertical
                val page = Tool.Pen(PenType.BALLPOINT, mm).pageSize(pxPerMm, fit)
                assertEquals(mm * pxPerMm, page * fit, 1e-3f) // en pantalla mide mm reales
            }
        }
    }

    @Test fun highlighterKeepsItsTips() {
        assertEquals(14f, Tool.Pen(PenType.HIGHLIGHTER, 0f, 0).pageSize(pxPerMm, 1f), 0f)
        assertEquals(30f, Tool.Pen(PenType.HIGHLIGHTER, 0f, 1).pageSize(pxPerMm, 0.5f), 0f)
    }
}
