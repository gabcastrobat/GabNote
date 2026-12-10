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

    // ---- Hoja oscura -----------------------------------------------------------------------------

    /** Papel de la hoja oscura: gris carbón (no negro puro, que cansa la vista y hace halo). */
    const val DARK_PAPER = 0xFF1F2229.toInt()

    /** Fuera de la hoja, con la hoja oscura (al alejar). */
    const val DARK_DESK = 0xFF121418.toInt()

    /**
     * Cómo se VE un color de tinta sobre la hoja oscura. Los colores que casi no se distinguen
     * del papel (negro, gris oscuro, azul marino…) invierten su luminosidad conservando el matiz:
     * la tinta negra se ve blanca. Los demás quedan igual. Es solo de pantalla: lo guardado, el
     * PDF y el PNG exportados no cambian.
     */
    fun onDarkPaper(color: Int): Int {
        val opaque = color or 0xFF000000.toInt()
        if (ColorUtils.calculateContrast(opaque, DARK_PAPER) >= 3.0) return color
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(opaque, hsl)
        hsl[2] = (1f - hsl[2]).coerceAtLeast(0.72f)
        return (ColorUtils.HSLToColor(hsl) and 0x00FFFFFF) or (color and 0xFF000000.toInt())
    }

    /** Colores de acceso rápido de fábrica (junto a las plumas): negro, azul, rojo, verde y naranja. */
    val quickDefaults: List<Int> = listOf(0xFF1A1A1A, 0xFF1E88E5, 0xFFD32F2F, 0xFF388E3C, 0xFFF57C00).map { it.toInt() }

    const val QUICK_COUNT = 5

    /** Color de un trazo nuevo: el resaltador siempre usa la versión pastel. */
    fun forPen(pen: PenType, color: Int): Int = if (pen == PenType.HIGHLIGHTER) pastel(color) else color
}
