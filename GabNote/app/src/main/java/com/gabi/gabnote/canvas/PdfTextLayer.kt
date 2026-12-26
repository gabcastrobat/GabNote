package com.gabi.gabnote.canvas

import kotlin.math.max
import kotlin.math.min

/**
 * Etapa 43a: capa de texto del PDF exportado, con lo reconocido de la letra a mano.
 *
 * Cada línea reconocida (page_text.segments, Etapa 25b) se escribe en la página del PDF en el
 * lugar y del tamaño de lo escrito, DEBAJO de la imagen de la hoja: no se ve ni se imprime (la
 * imagen es opaca), pero el visor la encuentra con Ctrl+F y se puede seleccionar y copiar.
 * (Un texto transparente encima no sirve: Android no dibuja lo que tiene transparencia total.)
 *
 * Aquí está lo que no necesita Android (y se prueba en la JVM): qué líneas van en cada página y
 * de qué tamaño.
 */
object PdfTextLayer {

    /** Una línea reconocida y su caja, en coordenadas de la hoja. */
    data class Line(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width get() = right - left
        val height get() = bottom - top
    }

    /** Fracción del alto de la caja que ocupa la letra (el resto: lo que sobresale arriba y abajo). */
    const val SIZE_OF_BOX = 0.8f

    /**
     * Las líneas que van en la página que muestra [region] (l, t, r, b en la hoja):
     * - Las que tienen su centro en esa parte de la hoja (en la hoja continua, cada tramo lo suyo).
     * - Sin las que son cuadros de texto de GabNote ([textBoxes]): esos ya van como texto.
     * - Sin las que tocan tinta que no sale en el PDF ([hiddenInk], cajas l, t, r, b de los trazos
     *   de capas ocultas): lo escondido no se cuela como texto.
     */
    fun linesIn(
        lines: List<Line>,
        region: FloatArray,
        textBoxes: List<Line>,
        hiddenInk: List<FloatArray>,
    ): List<Line> = lines.filter { line ->
        if (line.text.isBlank() || line.width <= 0f || line.height <= 0f) return@filter false
        val cx = (line.left + line.right) / 2
        val cy = (line.top + line.bottom) / 2
        if (cx < region[0] || cx >= region[2] || cy < region[1] || cy >= region[3]) return@filter false
        if (textBoxes.any { it.text.trim() == line.text.trim() && sameBox(it, line) }) return@filter false
        hiddenInk.none { b -> b[2] >= line.left && b[0] <= line.right && b[3] >= line.top && b[1] <= line.bottom }
    }

    private fun sameBox(a: Line, b: Line): Boolean =
        kotlin.math.abs(a.left - b.left) <= 2f && kotlin.math.abs(a.top - b.top) <= 2f &&
            kotlin.math.abs(a.right - b.right) <= 2f && kotlin.math.abs(a.bottom - b.bottom) <= 2f

    /**
     * Tamaño de letra y estiramiento horizontal para que el texto ocupe la caja ([boxW]×[boxH],
     * en puntos del PDF). [widthAtSize1]: ancho del texto con letra de tamaño 1. Así, al buscar,
     * el visor marca justo donde está lo escrito a mano.
     */
    fun fit(widthAtSize1: Float, boxW: Float, boxH: Float): Pair<Float, Float> {
        val size = max(boxH * SIZE_OF_BOX, 1f)
        val natural = widthAtSize1 * size
        val scaleX = if (natural > 0f) (boxW / natural) else 1f
        return size to min(max(scaleX, 0.2f), 5f)
    }
}
