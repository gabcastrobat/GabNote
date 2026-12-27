package com.gabi.gabnote.canvas

import org.junit.Assert.assertEquals
import org.junit.Test

/** Etapa 43a: qué líneas reconocidas van en cada página del PDF y de qué tamaño. */
class PdfTextLayerTest {

    private fun line(text: String, l: Float, t: Float, r: Float, b: Float) = PdfTextLayer.Line(text, l, t, r, b)
    private val wholePage = floatArrayOf(0f, 0f, PageSize.WIDTH, PageSize.HEIGHT)

    @Test
    fun eachPartOfAContinuousPageGetsItsOwnLines() {
        val top = line("arriba", 100f, 100f, 500f, 150f)
        val bottom = line("abajo", 100f, 3000f, 500f, 3050f)
        val lines = listOf(top, bottom)
        val first = floatArrayOf(0f, 0f, PageSize.WIDTH, PageSize.HEIGHT)
        val second = floatArrayOf(0f, PageSize.HEIGHT, PageSize.WIDTH, 2 * PageSize.HEIGHT)
        assertEquals(listOf(top), PdfTextLayer.linesIn(lines, first, emptyList(), emptyList()))
        assertEquals(listOf(bottom), PdfTextLayer.linesIn(lines, second, emptyList(), emptyList()))
    }

    @Test
    fun gabnoteTextBoxesAreNotRepeated() {
        val handwritten = line("tarea", 100f, 100f, 400f, 150f)
        val textBox = line("Título del tema", 100f, 300f, 700f, 360f)
        val lines = listOf(handwritten, textBox)
        // El cuadro de texto ya va como texto en el PDF: no se escribe dos veces.
        val boxes = listOf(line("Título del tema", 100.5f, 299.5f, 700.5f, 360.5f))
        assertEquals(listOf(handwritten), PdfTextLayer.linesIn(lines, wholePage, boxes, emptyList()))
    }

    @Test
    fun linesOverHiddenLayersStayOut() {
        val visible = line("se ve", 100f, 100f, 400f, 150f)
        val secret = line("respuesta", 100f, 500f, 400f, 550f)
        val hiddenInk = listOf(floatArrayOf(150f, 510f, 200f, 540f))
        assertEquals(listOf(visible), PdfTextLayer.linesIn(listOf(visible, secret), wholePage, emptyList(), hiddenInk))
    }

    @Test
    fun blankOrEmptyLinesAreSkipped() {
        val lines = listOf(line("  ", 0f, 0f, 100f, 50f), line("x", 10f, 10f, 10f, 50f))
        assertEquals(emptyList<PdfTextLayer.Line>(), PdfTextLayer.linesIn(lines, wholePage, emptyList(), emptyList()))
    }

    @Test
    fun textFillsItsBox() {
        // Texto de 5 unidades de ancho con letra 1; caja de 200 × 50 puntos.
        val (size, scaleX) = PdfTextLayer.fit(5f, 200f, 50f)
        assertEquals(40f, size, 0.001f)
        assertEquals(1f, scaleX, 0.001f) // 5 × 40 = 200: justo
        // Una línea muy estirada no pasa de 5 veces (ni de 0,2 si es muy apretada).
        assertEquals(5f, PdfTextLayer.fit(0.1f, 2000f, 10f).second, 0.001f)
        assertEquals(0.2f, PdfTextLayer.fit(100f, 10f, 10f).second, 0.001f)
    }
}
