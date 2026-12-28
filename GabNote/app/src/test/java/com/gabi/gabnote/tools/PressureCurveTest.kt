package com.gabi.gabnote.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa 47: la curva de presión. */
class PressureCurveTest {

    @Test
    fun normalDejaLaPresionIntacta() {
        for (p in listOf(0f, 0.1f, 0.37f, 0.6f, 1f)) assertEquals(p, PressureCurve.NORMAL.apply(p), 0f)
    }

    @Test
    fun suaveEngrosaYFirmeAdelgaza() {
        for (p in listOf(0.1f, 0.3f, 0.6f, 0.9f)) {
            assertTrue(PressureCurve.SOFT.apply(p) > p)
            assertTrue(PressureCurve.FIRM.apply(p) < p)
        }
    }

    @Test
    fun losExtremosNoCambianYNoSeSaleDeRango() {
        for (c in PressureCurve.entries) {
            assertEquals(0f, c.apply(0f), 1e-6f)
            assertEquals(1f, c.apply(1f), 1e-6f)
        }
        // Un lápiz que reporta de más o de menos queda dentro de 0..1.
        assertEquals(1f, PressureCurve.FIRM.apply(1.3f), 1e-6f)
        assertEquals(0f, PressureCurve.SOFT.apply(-0.2f), 1e-6f)
    }

    @Test
    fun cadaCurvaEsCreciente() {
        for (c in PressureCurve.entries) {
            var last = -1f
            for (k in 0..100) {
                val v = c.apply(k / 100f)
                assertTrue("${c.id} en ${k / 100f}", v >= last)
                last = v
            }
        }
    }

    @Test
    fun seLeeLoGuardadoYLoRaroVuelveANormal() {
        assertEquals(PressureCurve.SOFT, PressureCurve.from("soft"))
        assertEquals(PressureCurve.FIRM, PressureCurve.from("firm"))
        assertEquals(PressureCurve.NORMAL, PressureCurve.from(null))
        assertEquals(PressureCurve.NORMAL, PressureCurve.from("otra"))
    }
}
