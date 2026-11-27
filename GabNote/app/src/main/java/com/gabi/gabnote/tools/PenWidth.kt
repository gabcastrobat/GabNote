package com.gabi.gabnote.tools

import android.util.DisplayMetrics
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Grosor de las plumas en milímetros reales de la pantalla. */
object PenWidth {
    const val MIN_MM = 0.1f
    const val MAX_MM = 2.0f
    const val STEP_MM = 0.1f

    /**
     * Mínimo visible en píxeles de pantalla. 0.1 mm en la Tab M11 (~207 ppp) da ~0.8 px, que
     * con antialiasing casi desaparece; por debajo de esto se dibuja con este ancho.
     */
    const val MIN_VISIBLE_PX = 1.2f

    /** Accesos rápidos iniciales. */
    val DEFAULT_SLOTS = listOf(0.3f, 0.5f, 1.0f, 2.0f)

    /**
     * Píxeles por milímetro según DisplayMetrics.xdpi. Si el equipo informa un valor absurdo
     * (algunos lo hacen), se usa densityDpi.
     */
    fun pxPerMm(metrics: DisplayMetrics): Float {
        val dpi = metrics.xdpi.takeIf { it in 100f..800f } ?: metrics.densityDpi.toFloat()
        return dpi / 25.4f
    }

    /** Redondea al paso de 0.1 mm dentro del rango. */
    fun snap(mm: Float): Float = ((mm / STEP_MM).roundToInt() * STEP_MM).coerceIn(MIN_MM, MAX_MM)

    /** Ancho en píxeles de pantalla (con el mínimo visible). */
    fun screenPx(mm: Float, pxPerMm: Float): Float = max(mm * pxPerMm, MIN_VISIBLE_PX)

    /** "0.7 mm". */
    fun label(mm: Float): String = String.format(Locale.US, "%.1f mm", mm)

    fun same(a: Float, b: Float): Boolean = (a * 10).roundToInt() == (b * 10).roundToInt()
}
