package com.gabi.gabnote.tools

import android.content.Context
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.gabi.gabnote.R

/**
 * Fuentes manuscritas de licencia libre (SIL Open Font License 1.1), incluidas en la app.
 * Las licencias están en assets/licenses. El índice es lo que se guarda en la base: no cambiarlo.
 */
object TextFonts {
    class Font(val label: String, val res: Int)

    val fonts = listOf(
        Font("Caveat", R.font.caveat),
        Font("Patrick Hand", R.font.patrick_hand),
    )

    private val cache = HashMap<Int, Typeface>()

    fun typeface(context: Context, index: Int): Typeface = cache.getOrPut(index) {
        val f = fonts[index.coerceIn(0, fonts.lastIndex)]
        ResourcesCompat.getFont(context, f.res) ?: Typeface.DEFAULT
    }

    class Fit(val size: Float, val width: Float, val height: Float)

    /**
     * Tamaño de letra para que [text] ocupe más o menos lo mismo que la escritura a mano dentro
     * de [box] (coordenadas de la hoja): manda el ancho, sin pasarse del alto.
     */
    fun fit(context: Context, index: Int, text: String, box: RectF): Fit {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(context, index)
            textSize = 100f
        }
        val w100 = paint.measureText(text).coerceAtLeast(1f)
        val m = paint.fontMetrics
        val h100 = (m.descent - m.ascent).coerceAtLeast(1f)
        val byWidth = box.width() / w100 * 100f
        val byHeight = box.height() * 1.15f / h100 * 100f
        val size = minOf(byWidth, byHeight).coerceIn(14f, 400f)
        return Fit(size, w100 * size / 100f, h100 * size / 100f)
    }
}
