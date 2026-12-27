package com.gabi.gabnote.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa 45: el tamaño del toque en mm y cuándo cuenta como palma. */
class PalmSizeTest {

    @Test
    fun convierteMmYPixeles() {
        // 254 dpi: 1 mm = 10 px.
        assertEquals(200f, InputRouter.mmToPx(20f, 254f), 0.001f)
        assertEquals(20f, InputRouter.pxToMm(200f, 254f), 0.001f)
    }

    @Test
    fun umbralDeLaPalma() {
        val umbral = InputRouter.mmToPx(InputRouter.PALM_TOUCH_MAJOR_MM, 254f)
        assertFalse(InputRouter.isPalmSize(90f, umbral)) // yema, 9 mm
        assertTrue(InputRouter.isPalmSize(umbral, umbral))
        assertTrue(InputRouter.isPalmSize(300f, umbral)) // canto de la mano, 30 mm
    }

    @Test
    fun sinTamanoNoEsPalma() {
        // Pantallas que no informan el tamaño (0) o valores rotos.
        assertFalse(InputRouter.isPalmSize(0f, 200f))
        assertFalse(InputRouter.isPalmSize(Float.NaN, 200f))
        assertFalse(InputRouter.isPalmSize(Float.POSITIVE_INFINITY, 200f))
        assertFalse(InputRouter.isPalmSize(500f, Float.POSITIVE_INFINITY))
    }
}
