package com.gabi.gabnote.tools

import androidx.core.graphics.ColorUtils

object Colors {
    /** Paleta base: 12 colores. */
    val palette: List<Int> = listOf(
        0xFF1A1A1A, 0xFF5F6673, 0xFFD32F2F, 0xFFF57C00,
        0xFFFBC02D, 0xFF388E3C, 0xFF00897B, 0xFF1E88E5,
        0xFF283593, 0xFF7B1FA2, 0xFFD81B60, 0xFF6D4C41,
    ).map { it.toInt() }

    const val RECENT_LIMIT = 8

    /**
     * Tono pastel para el resaltador: en HSL baja la saturación y sube la luminosidad,
     * conservando el matiz. Ej.: amarillo intenso → amarillo crema.
     */
    fun pastel(color: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = hsl[1] * 0.6f
        hsl[2] = (hsl[2] + (0.86f - hsl[2]) * 0.65f).coerceIn(0.70f, 0.92f)
        return ColorUtils.HSLToColor(hsl)
    }

    /** Color de un trazo nuevo: el resaltador siempre usa la versión pastel. */
    fun forPen(pen: PenType, color: Int): Int = if (pen == PenType.HIGHLIGHTER) pastel(color) else color
}
