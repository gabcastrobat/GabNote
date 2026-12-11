package com.gabi.gabnote.ai

import org.junit.Assert.assertEquals
import org.junit.Test

/** Etapa 33: el resumen queda como texto simple aunque el modelo use Markdown. */
class GeminiSummarizerTest {

    @Test
    fun quita_markdown() {
        val raw = "## Clase de física\n\n**Puntos clave:**\n* Energía cinética\n- Trabajo\n  * Potencia\n"
        assertEquals(
            "Clase de física\n\nPuntos clave:\n• Energía cinética\n• Trabajo\n  • Potencia",
            GeminiSummarizer.cleanUp(raw),
        )
    }

    @Test
    fun deja_igual_el_texto_simple() {
        val text = "Reunión\nPuntos clave:\n• Uno\nPendientes:\n• Entregar el 5"
        assertEquals(text, GeminiSummarizer.cleanUp(text))
    }
}
