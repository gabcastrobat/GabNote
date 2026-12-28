package com.gabi.gabnote.tools

import kotlin.math.pow

/**
 * Etapa 47: cómo se traduce la presión del lápiz (0 a 1) en la que reciben los pinceles.
 *
 * - [SOFT]: con poca fuerza ya sale el trazo grueso (mano liviana).
 * - [NORMAL]: la presión tal cual, como siempre.
 * - [FIRM]: hace falta apretar más para engrosar (mano pesada).
 *
 * Es una potencia: salida = presión^[exponent]. Los extremos no cambian (0 → 0, 1 → 1).
 */
enum class PressureCurve(val id: String, val label: String, val exponent: Float) {
    SOFT("soft", "Suave", 0.6f),
    NORMAL("normal", "Normal", 1f),
    FIRM("firm", "Firme", 1.7f);

    /** Presión con la curva aplicada. NORMAL la deja intacta. */
    fun apply(pressure: Float): Float =
        if (this == NORMAL || pressure.isNaN()) pressure else pressure.coerceIn(0f, 1f).pow(exponent)

    companion object {
        fun from(id: String?): PressureCurve = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}
