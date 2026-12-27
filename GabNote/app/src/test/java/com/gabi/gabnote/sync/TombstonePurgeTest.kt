package com.gabi.gabnote.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa 44: cada cuánto se limpian las lápidas y desde cuándo. */
class TombstonePurgeTest {

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun atMostOncePerDay() {
        val now = 1_000 * day
        assertTrue(TombstonePurge.due(now, 0))
        assertFalse(TombstonePurge.due(now, now - day + 1))
        assertTrue(TombstonePurge.due(now, now - day))
        // Si el reloj de la tablet saltó hacia atrás, no se queda esperando meses.
        assertTrue(TombstonePurge.due(now, now + 5 * day))
    }

    @Test
    fun keepsTheLastSixtyDays() {
        val now = 1_000 * day
        assertEquals(now - 60 * day, TombstonePurge.cutoff(now))
    }
}
