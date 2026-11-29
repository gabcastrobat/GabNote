package com.gabi.gabnote.data.repository

/**
 * Orden de las hojas con índice fraccional (Etapa 15): para poner una hoja entre otras dos basta
 * con darle una posición entre las de ellas, sin tocar las demás (y sin subirlas a la nube).
 */
object PagePositions {

    /**
     * Posición para que una hoja quede en el lugar [index] de [positions] (las posiciones de las
     * otras hojas, en orden). Null si no cabe: dos vecinas con la misma posición (llegadas de dos
     * dispositivos) o tan cerca que un Double ya no las separa. Entonces hay que renumerar.
     */
    fun between(positions: List<Double>, index: Int): Double? {
        require(index in 0..positions.size) { "índice $index fuera de 0..${positions.size}" }
        val prev = positions.getOrNull(index - 1)
        val next = positions.getOrNull(index)
        val p = when {
            prev == null && next == null -> 0.0
            prev == null -> next!! - 1.0
            next == null -> prev + 1.0
            else -> prev + (next - prev) / 2
        }
        return p.takeIf { (prev == null || p > prev) && (next == null || p < next) }
    }

    /** Renumerado: posiciones 0, 1, 2… para las otras hojas, dejando libre el lugar [index]. */
    fun renumbered(count: Int, index: Int): List<Double> =
        List(count) { i -> (if (i < index) i else i + 1).toDouble() }
}
