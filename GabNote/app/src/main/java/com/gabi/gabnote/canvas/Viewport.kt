package com.gabi.gabnote.canvas

import android.graphics.Matrix
import android.graphics.RectF

/**
 * Tamaño lógico de la hoja (unidades de la hoja). El ancho coincide con la pantalla de la tablet
 * en horizontal, así que todo lo escrito antes del zoom queda igual en el zoom de ajuste.
 * Alto: proporción A4.
 */
object PageSize {
    const val WIDTH = 1920f
    const val HEIGHT = 2715f
    val rect = RectF(0f, 0f, WIDTH, HEIGHT)
}

/**
 * Relación entre la pantalla y la hoja: escala y desplazamiento.
 * Los trazos se guardan en coordenadas de la hoja, así que el zoom no los altera.
 */
class Viewport {
    /** Hoja → pantalla. */
    val pageToScreen = Matrix()

    /** Pantalla → hoja (la inversa). Es la que recibe androidx.ink al empezar un trazo. */
    val screenToPage = Matrix()

    var scale = 1f
        private set
    var tx = 0f
        private set
    var ty = 0f
        private set

    fun set(scale: Float, tx: Float, ty: Float) {
        this.scale = scale
        this.tx = tx
        this.ty = ty
        pageToScreen.setScale(scale, scale)
        pageToScreen.postTranslate(tx, ty)
        pageToScreen.invert(screenToPage)
    }
}
