package com.gabi.gabnote.ui

import com.gabi.gabnote.ui.editor.ReadingPositions
import com.gabi.gabnote.ui.editor.ReadingPositions.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Etapa 37: lo que se guarda de dónde me quedé se lee igual. */
class ReadingPositionsTest {

    @Test
    fun ida_y_vuelta_con_zoom() {
        val p = Position(pageId = 42, index = 3, zoom = 2.5f, left = 120.5f, top = 3400f)
        assertEquals(p, ReadingPositions.decode(ReadingPositions.encode(p)))
    }

    @Test
    fun sin_zoom_abre_en_ajuste() {
        val p = Position(pageId = 7, index = 0)
        val back = ReadingPositions.decode(ReadingPositions.encode(p))
        assertEquals(p, back)
        assertNull(back!!.zoom)
    }

    @Test
    fun texto_roto_no_se_usa() {
        assertNull(ReadingPositions.decode(null))
        assertNull(ReadingPositions.decode(""))
        assertNull(ReadingPositions.decode("abc;1;;0;0"))
        assertNull(ReadingPositions.decode("1;-2;;0;0"))
        assertNull(ReadingPositions.decode("1;2;3"))
    }

    @Test
    fun zoom_invalido_vuelve_al_ajuste() {
        assertNull(ReadingPositions.decode("1;0;NaN;0;0")!!.zoom)
        assertNull(ReadingPositions.decode("1;0;-1;0;0")!!.zoom)
    }
}
