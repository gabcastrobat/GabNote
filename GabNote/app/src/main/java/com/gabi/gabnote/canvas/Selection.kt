package com.gabi.gabnote.canvas

import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.ImmutableBox
import androidx.ink.geometry.ImmutableVec
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.geometry.MutableVec
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.gabi.gabnote.tools.LassoMode
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Selección con el lazo y transformaciones de lo seleccionado. Todo en coordenadas de la hoja.
 *
 * Un trazo se evalúa con sus puntos de entrada y los vértices de su contorno (el borde real de
 * la tinta): "toca" si alguno cae dentro de la zona, "100 % dentro" si caen todos.
 */
object Selection {

    /**
     * Elementos que toma el lazo. [polygon] son pares x,y (el rectángulo también llega como polígono).
     * [rect] solo se usa en modo rectangular, para detectar también trazos que lo cruzan sin dejar
     * puntos dentro.
     */
    fun select(items: List<PageItem>, polygon: FloatArray, mode: LassoMode, rect: RectF?): List<PageItem> {
        if (polygon.size < 6) return emptyList()
        val area = polygonBounds(polygon)
        val box = rect?.let { ImmutableBox.fromTwoPoints(ImmutableVec(it.left, it.top), ImmutableVec(it.right, it.bottom)) }
        return items.filter { item ->
            val b = item.boundsRect() ?: return@filter false
            if (b.right < area.left || b.left > area.right || b.bottom < area.top || b.top > area.bottom) {
                return@filter false
            }
            when (item) {
                is InkItem -> when (mode) {
                    LassoMode.PRECISE -> allPoints(item) { x, y -> inside(polygon, x, y) }
                    LassoMode.RECT -> box != null && item.stroke.shape.intersects(box, AffineTransform.IDENTITY)
                    LassoMode.FREE -> anyPoint(item) { x, y -> inside(polygon, x, y) }
                }
                // Fotos, stickers y cintas: por sus esquinas (y si la zona cae dentro de ellos).
                else -> {
                    val corners = item.hitPoints()
                    val n = corners.size / 2
                    var inCount = 0
                    for (i in 0 until n) if (inside(polygon, corners[2 * i], corners[2 * i + 1])) inCount++
                    when (mode) {
                        LassoMode.PRECISE -> inCount == n
                        else -> inCount > 0 || inside(corners, polygon[0], polygon[1])
                    }
                }
            }
        }
    }

    /** Caja que contiene a todos los elementos (coordenadas de la hoja). */
    fun bounds(items: List<PageItem>): RectF? {
        var out: RectF? = null
        for (item in items) {
            val r = item.boundsRect() ?: continue
            if (out == null) out = r else out.union(r)
        }
        return out
    }

    /**
     * Aplica [transform] a los trazos de verdad: mueve cada punto y, si cambia el tamaño, ajusta
     * el grosor del pincel. Conserva id y capa para que deshacer los devuelva tal cual.
     */
    fun bake(items: List<PageItem>, transform: Matrix): List<PageItem> {
        val v = FloatArray(9).also { transform.getValues(it) }
        val scale = sqrt(abs(v[Matrix.MSCALE_X] * v[Matrix.MSCALE_Y] - v[Matrix.MSKEW_X] * v[Matrix.MSKEW_Y]))
        return items.map { item ->
            if (item is InkItem) rebuild(item, item.id, item.z, transform, scale) else item.transformed(transform)
        }
    }

    /** Copias desplazadas, con ids y capas nuevas (quedan encima de todo). */
    fun duplicate(items: List<PageItem>, dx: Float, dy: Float, newId: () -> Long, firstZ: Int): List<PageItem> {
        val shift = Matrix().apply { setTranslate(dx, dy) }
        return items.mapIndexed { i, item ->
            when (item) {
                is InkItem -> rebuild(item, newId(), firstZ + i, shift, 1f)
                // La copia de una foto comparte el archivo: es el mismo contenido.
                is ImageItem -> (item.transformed(shift) as ImageItem).copy(id = newId(), z = firstZ + i)
                is TextItem -> (item.transformed(shift) as TextItem).copy(id = newId(), z = firstZ + i)
                is TapeItem -> (item.transformed(shift) as TapeItem).let {
                    TapeItem(newId(), firstZ + i, it.x0, it.y0, it.x1, it.y1, it.width, it.design)
                }
            }
        }
    }

    private fun rebuild(item: InkItem, id: Long, z: Int, transform: Matrix, scale: Float): InkItem {
        val inputs = item.stroke.inputs
        val batch = MutableStrokeInputBatch()
        val input = StrokeInput()
        val pt = FloatArray(2)
        for (i in 0 until inputs.size) {
            inputs.populate(i, input)
            pt[0] = input.x
            pt[1] = input.y
            transform.mapPoints(pt)
            input.update(
                x = pt[0],
                y = pt[1],
                elapsedTimeMillis = input.elapsedTimeMillis,
                toolType = input.toolType,
                strokeUnitLengthCm = input.strokeUnitLengthCm,
                pressure = input.pressure,
                tiltRadians = input.tiltRadians,
                orientationRadians = input.orientationRadians,
            )
            batch.add(input)
        }
        val brush = item.stroke.brush
        val newBrush = if (abs(scale - 1f) < 0.001f) brush else brush.copy(size = (brush.size * scale).coerceIn(0.5f, 400f))
        return InkItem(id, z, item.pen, Stroke(newBrush, batch), item.shape)
    }

    // ---- Geometría ---------------------------------------------------------------------------

    private inline fun anyPoint(item: InkItem, test: (Float, Float) -> Boolean): Boolean {
        var found = false
        forEachPoint(item) { x, y -> if (!found && test(x, y)) found = true }
        return found
    }

    private inline fun allPoints(item: InkItem, test: (Float, Float) -> Boolean): Boolean {
        var ok = true
        forEachPoint(item) { x, y -> if (ok && !test(x, y)) ok = false }
        return ok
    }

    /** Recorre los puntos de entrada y el contorno de la tinta. */
    private inline fun forEachPoint(item: InkItem, action: (Float, Float) -> Unit) {
        val inputs = item.stroke.inputs
        val input = StrokeInput()
        for (i in 0 until inputs.size) {
            inputs.populate(i, input)
            action(input.x, input.y)
        }
        val shape = item.stroke.shape
        val vec = MutableVec()
        for (g in 0 until shape.getRenderGroupCount()) {
            for (o in 0 until shape.getOutlineCount(g)) {
                for (k in 0 until shape.getOutlineVertexCount(g, o)) {
                    shape.populateOutlinePosition(g, o, k, vec)
                    action(vec.x, vec.y)
                }
            }
        }
    }

    /** Punto dentro de polígono (regla par-impar). */
    fun inside(polygon: FloatArray, x: Float, y: Float): Boolean {
        var result = false
        val n = polygon.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val xi = polygon[2 * i]
            val yi = polygon[2 * i + 1]
            val xj = polygon[2 * j]
            val yj = polygon[2 * j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) result = !result
            j = i
        }
        return result
    }

    private fun polygonBounds(polygon: FloatArray): RectF {
        val r = RectF(polygon[0], polygon[1], polygon[0], polygon[1])
        for (i in 0 until polygon.size / 2) r.union(polygon[2 * i], polygon[2 * i + 1])
        return r
    }
}
