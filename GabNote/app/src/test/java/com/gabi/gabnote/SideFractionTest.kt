package com.gabi.gabnote

import com.gabi.gabnote.ui.editor.SideMaterial
import org.junit.Assert.assertEquals
import org.junit.Test

/** Etapa 32: el panel de material al lado nunca deja la hoja más angosta que un celular. */
class SideFractionTest {
    @Test
    fun la_hoja_conserva_400_dp() {
        // Tablet vertical (800 dp): el panel llega a 48 %; horizontal (1280 dp), a 67.5 %.
        assertEquals(0.48f, SideMaterial.maxFraction(800f), 0.001f)
        assertEquals(0.675f, SideMaterial.maxFraction(1280f), 0.001f)
        // Ventana angosta (pantalla dividida): el mínimo del panel.
        assertEquals(SideMaterial.MIN_FRACTION, SideMaterial.maxFraction(400f), 0.001f)
        // Pantalla muy ancha: el tope de siempre.
        assertEquals(SideMaterial.MAX_FRACTION, SideMaterial.maxFraction(3000f), 0.001f)
    }
}
