package com.gabi.gabnote.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa 25a: búsqueda sin importar tildes ni mayúsculas. */
class TitleSearchTest {

    @Test
    fun quita_tildes_y_mayusculas() {
        assertEquals("fisica nandu", TitleSearch.normalize("Física Ñandú"))
        assertEquals("pinguino", TitleSearch.normalize("PINGÜINO"))
    }

    @Test
    fun encuentra_sin_tildes_ni_mayusculas() {
        assertTrue(TitleSearch.matches("Física I", TitleSearch.words("fisica")))
        assertTrue(TitleSearch.matches("fisica", TitleSearch.words("FÍSICA")))
        assertTrue(TitleSearch.matches("Álgebra lineal", TitleSearch.words("alg")))
    }

    @Test
    fun varias_palabras_en_cualquier_orden() {
        assertTrue(TitleSearch.matches("Ondas — Física", TitleSearch.words("fisica ondas")))
        assertFalse(TitleSearch.matches("Ondas — Física", TitleSearch.words("fisica química")))
    }

    @Test
    fun sin_busqueda_no_hay_resultados() {
        assertTrue(TitleSearch.words("   ").isEmpty())
        assertFalse(TitleSearch.matches("Cualquiera", TitleSearch.words("")))
    }
}
