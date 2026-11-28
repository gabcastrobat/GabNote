package com.gabi.gabnote.data

import com.gabi.gabnote.data.repository.PagePositions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PagePositionsTest {

    @Test
    fun entre_vecinas_al_principio_y_al_final() {
        val p = listOf(0.0, 1.0, 2.0)
        assertEquals(-1.0, PagePositions.between(p, 0)!!, 0.0)
        assertEquals(0.5, PagePositions.between(p, 1)!!, 0.0)
        assertEquals(1.5, PagePositions.between(p, 2)!!, 0.0)
        assertEquals(3.0, PagePositions.between(p, 3)!!, 0.0)
        assertEquals(0.0, PagePositions.between(emptyList(), 0)!!, 0.0)
    }

    @Test
    fun sin_lugar_pide_renumerar() {
        // Empate llegado de dos dispositivos.
        assertNull(PagePositions.between(listOf(1.0, 1.0), 1))
        // Tan cerca que un Double ya no las separa.
        val a = 1.0
        val b = Math.nextUp(a)
        assertNull(PagePositions.between(listOf(a, b), 1))
    }

    @Test
    fun renumerado_deja_el_hueco() {
        assertEquals(listOf(0.0, 2.0, 3.0), PagePositions.renumbered(3, 1))
        assertEquals(listOf(1.0, 2.0), PagePositions.renumbered(2, 0))
        assertEquals(listOf(0.0, 1.0), PagePositions.renumbered(2, 2))
    }

    @Test
    fun muchas_inserciones_en_el_mismo_lugar_terminan_pidiendo_renumerar() {
        // Siempre justo después de la hoja en 1.0 (la de 2.0 se va acercando).
        val prev = 1.0
        var next = 2.0
        var n = 0
        while (true) {
            val p = PagePositions.between(listOf(prev, next), 1) ?: break
            next = p
            n++
        }
        // Unas 50 inserciones seguidas entre las mismas dos hojas antes de tener que renumerar.
        assert(n in 40..60) { "inserciones: $n" }
    }
}
