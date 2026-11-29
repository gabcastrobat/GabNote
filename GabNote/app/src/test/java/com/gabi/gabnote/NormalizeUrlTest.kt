package com.gabi.gabnote

import com.gabi.gabnote.ui.editor.normalizeUrl
import org.junit.Assert.assertEquals
import org.junit.Test

/** Etapa 28: las direcciones sin "https://" se completan; las demás quedan igual. */
class NormalizeUrlTest {
    @Test
    fun completa_la_direccion() {
        assertEquals("https://wikipedia.org", normalizeUrl(" wikipedia.org "))
        assertEquals("http://intranet.local/x", normalizeUrl("http://intranet.local/x"))
        assertEquals("https://es.wikipedia.org/wiki/Ohm", normalizeUrl("https://es.wikipedia.org/wiki/Ohm"))
    }
}
