package com.gabi.gabnote.ui.editor

import android.content.Context
import java.util.Locale

/**
 * Etapa 37: dónde me quedé en cada cuaderno (y en cada material al lado). Se guarda solo en este
 * dispositivo, en SharedPreferences: no se sincroniza ni cambia la "última edición" del cuaderno.
 */
class ReadingPositions(context: Context) {

    /**
     * La hoja ([pageId], y su lugar [index] por si se borró) y lo que se veía de ella: el zoom
     * relativo al de ajuste y el punto de la hoja en la esquina de arriba a la izquierda. Sin
     * [zoom] (null), la hoja se abre en el zoom de ajuste, arriba.
     */
    data class Position(
        val pageId: Long,
        val index: Int,
        val zoom: Float? = null,
        val left: Float = 0f,
        val top: Float = 0f,
    )

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun notebook(id: Long): Position? = decode(prefs.getString(notebookKey(id), null))

    fun saveNotebook(id: Long, position: Position) {
        prefs.edit().putString(notebookKey(id), encode(position)).apply()
    }

    fun forgetNotebook(id: Long) {
        prefs.edit().remove(notebookKey(id)).apply()
    }

    /** Material al lado (Etapa 32): la página (0, 1, …) de un PDF o de otro cuaderno. */
    fun sidePage(key: String): Int = prefs.getInt(SIDE_PREFIX + key, 0)

    fun saveSidePage(key: String, page: Int) {
        prefs.edit().putInt(SIDE_PREFIX + key, page).apply()
    }

    companion object {
        private const val PREFS = "reading_positions"
        private const val SIDE_PREFIX = "side:"

        private fun notebookKey(id: Long) = "nb:$id"

        /** "pageId;index;zoom;left;top" (zoom vacío = zoom de ajuste). */
        fun encode(p: Position): String = listOf(
            p.pageId.toString(),
            p.index.toString(),
            p.zoom?.let { String.format(Locale.US, "%.4f", it) }.orEmpty(),
            String.format(Locale.US, "%.1f", p.left),
            String.format(Locale.US, "%.1f", p.top),
        ).joinToString(";")

        fun decode(text: String?): Position? {
            val parts = text?.split(';') ?: return null
            if (parts.size != 5) return null
            val pageId = parts[0].toLongOrNull() ?: return null
            val index = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val zoom = parts[2].takeIf { it.isNotEmpty() }?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }
            val left = parts[3].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
            val top = parts[4].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
            return Position(pageId, index, zoom, left, top)
        }
    }
}
