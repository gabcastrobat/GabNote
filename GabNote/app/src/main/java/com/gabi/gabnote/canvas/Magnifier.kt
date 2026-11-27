package com.gabi.gabnote.canvas

import android.graphics.Matrix
import android.graphics.RectF

/**
 * Lupa: una ventana fija abajo de la pantalla que muestra ampliada (2x–4x) una zona de la hoja.
 * La zona se marca en la hoja con un recuadro y se mueve con el dedo. Lo que se escribe dentro
 * de la ventana queda en la hoja, en su tamaño real.
 */
class Magnifier {
    /** 0 = apagada; si no, el aumento (2, 3 o 4). */
    var zoom = 0f
    val active get() = zoom > 0f

    /** Ventana en pantalla. */
    val window = RectF()

    /** Zona de la hoja que se amplía (esquina superior izquierda; el tamaño sale del aumento). */
    var srcLeft = 0f
    var srcTop = 0f
    private var placed = false

    val pageToWindow = Matrix()
    val windowToPage = Matrix()

    /** Recalcula la ventana para el tamaño de la vista. */
    fun layout(viewWidth: Int, viewHeight: Int, density: Float) {
        val margin = 24f * density
        val h = viewHeight * 0.30f
        val bottom = viewHeight - 76f * density // deja libre el indicador de hoja
        window.set(margin, bottom - h, viewWidth - margin, bottom)
        if (!placed) {
            srcLeft = viewWidth * 0.1f
            srcTop = viewHeight * 0.25f
            placed = true
        }
        update()
    }

    fun source(out: RectF): RectF {
        val z = if (zoom > 0f) zoom else 1f
        out.set(srcLeft, srcTop, srcLeft + window.width() / z, srcTop + window.height() / z)
        return out
    }

    fun moveSource(dx: Float, dy: Float) {
        srcLeft += dx
        srcTop += dy
        update()
    }

    fun update() {
        val z = if (zoom > 0f) zoom else 1f
        pageToWindow.setTranslate(-srcLeft, -srcTop)
        pageToWindow.postScale(z, z)
        pageToWindow.postTranslate(window.left, window.top)
        pageToWindow.invert(windowToPage)
    }
}
