package com.gabi.gabnote.model

import kotlin.math.max
import kotlin.math.min

/** Tamaño "virtual" de una página (proporción A4). Los trazos se guardan en estas unidades,
 *  así se ven igual sin importar el tamaño de la pantalla. */
const val PAGE_W = 1000f
const val PAGE_H = 1414f

enum class Tool { PEN, HIGHLIGHTER, ERASER }

enum class Template(val label: String) {
    BLANK("En blanco"),
    LINED("Rayada"),
    GRID("Cuadrícula"),
    DOTS("Puntos"),
}

/**
 * Un trazo. xs/ys en unidades de página, ps = presión (0..1).
 * Es una clase normal (no data class) a propósito: se compara por identidad,
 * lo que le permite al lienzo saber rápido qué trazos ya dibujó.
 */
class Stroke(
    val tool: Tool,
    val color: Int,
    val width: Float,
    val xs: FloatArray,
    val ys: FloatArray,
    val ps: FloatArray,
) {
    val size: Int get() = xs.size

    private val minX: Float
    private val minY: Float
    private val maxX: Float
    private val maxY: Float

    init {
        var a = Float.MAX_VALUE
        var b = Float.MAX_VALUE
        var c = -Float.MAX_VALUE
        var d = -Float.MAX_VALUE
        for (i in xs.indices) {
            a = min(a, xs[i]); b = min(b, ys[i])
            c = max(c, xs[i]); d = max(d, ys[i])
        }
        minX = a; minY = b; maxX = c; maxY = d
    }

    /** ¿El borrador (círculo en x,y con radio r) toca este trazo? */
    fun hits(x: Float, y: Float, radius: Float): Boolean {
        if (xs.isEmpty()) return false
        val r = radius + width / 2f
        if (x < minX - r || x > maxX + r || y < minY - r || y > maxY + r) return false
        val r2 = r * r
        if (xs.size == 1) return dist2(x, y, xs[0], ys[0]) <= r2
        for (i in 1 until xs.size) {
            if (segDist2(x, y, xs[i - 1], ys[i - 1], xs[i], ys[i]) <= r2) return true
        }
        return false
    }

    private fun dist2(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return dx * dx + dy * dy
    }

    private fun segDist2(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax
        val vy = by - ay
        val len2 = vx * vx + vy * vy
        if (len2 == 0f) return dist2(px, py, ax, ay)
        val t = (((px - ax) * vx + (py - ay) * vy) / len2).coerceIn(0f, 1f)
        return dist2(px, py, ax + t * vx, ay + t * vy)
    }
}

data class Page(
    val id: String,
    val template: Template,
    val strokes: List<Stroke>,
)

data class Notebook(
    val id: String,
    val title: String,
    val color: Int,
    val template: Template,
    val pageIds: List<String>,
    val createdAt: Long,
    val updatedAt: Long,
)
