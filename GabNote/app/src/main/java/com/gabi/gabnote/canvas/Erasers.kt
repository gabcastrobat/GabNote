package com.gabi.gabnote.canvas

import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.Box
import androidx.ink.geometry.ImmutableParallelogram
import androidx.ink.geometry.ImmutableSegment
import androidx.ink.geometry.ImmutableVec
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import kotlin.math.hypot
import kotlin.math.max

/**
 * Lógica de los dos borradores. Trabaja en coordenadas de la hoja.
 * Cada movimiento del lápiz es un segmento [x0,y0]→[x1,y1] "engordado" con el radio del borrador.
 */
object Erasers {

    /** Trazos completos que toca el segmento. */
    fun strokesHit(items: List<InkItem>, x0: Float, y0: Float, x1: Float, y1: Float, radius: Float): List<InkItem> {
        val area = sweep(x0, y0, x1, y1, radius)
        return items.filter { item ->
            val b = item.bounds ?: return@filter false
            overlaps(b, x0, y0, x1, y1, radius) &&
                item.stroke.shape.intersects(area, AffineTransform.IDENTITY)
        }
    }

    /**
     * Borrado por área: corta los trazos tocados. Devuelve qué trazos se quitan y qué pedazos
     * los reemplazan. Un punto del trazo se elimina si su tinta llega a la zona del borrador
     * (distancia < radio del borrador + medio grosor del trazo).
     */
    fun cut(
        items: List<InkItem>,
        x0: Float, y0: Float, x1: Float, y1: Float,
        radius: Float,
        newId: () -> Long,
    ): Pair<List<InkItem>, List<InkItem>> {
        val removed = ArrayList<InkItem>()
        val added = ArrayList<InkItem>()
        val area = sweep(x0, y0, x1, y1, radius)
        val input = StrokeInput()

        for (item in strokesInBox(items, x0, y0, x1, y1, radius)) {
            if (!item.stroke.shape.intersects(area, AffineTransform.IDENTITY)) continue
            val inputs = item.stroke.inputs
            // Margen generoso: las plumas pueden ensanchar el trazo (presión, inclinación).
            val reach = radius + item.stroke.brush.size * 0.75f

            val runs = ArrayList<IntRange>()
            var runStart = -1
            for (i in 0 until inputs.size) {
                inputs.populate(i, input)
                val erased = distanceToSegment(input.x, input.y, x0, y0, x1, y1) < reach
                if (!erased && runStart < 0) runStart = i
                if (erased && runStart >= 0) {
                    runs += runStart until i
                    runStart = -1
                }
            }
            if (runStart >= 0) runs += runStart until inputs.size

            // Si ningún punto cae dentro, la tinta solo roza el borde: se deja igual.
            if (runs.size == 1 && runs[0].first == 0 && runs[0].last == inputs.size - 1) continue

            removed += item
            for (run in runs) {
                if (run.last - run.first < 1) continue // un punto suelto no vale la pena
                val piece = MutableStrokeInputBatch()
                inputs.populate(run.first, input)
                val t0 = input.elapsedTimeMillis
                for (i in run) {
                    inputs.populate(i, input)
                    input.update(
                        x = input.x,
                        y = input.y,
                        elapsedTimeMillis = input.elapsedTimeMillis - t0,
                        toolType = input.toolType,
                        strokeUnitLengthCm = input.strokeUnitLengthCm,
                        pressure = input.pressure,
                        tiltRadians = input.tiltRadians,
                        orientationRadians = input.orientationRadians,
                    )
                    piece.add(input)
                }
                added += InkItem(newId(), item.z, item.pen, Stroke(item.stroke.brush, piece), item.shape)
            }
        }
        return removed to added
    }

    private fun strokesInBox(items: List<InkItem>, x0: Float, y0: Float, x1: Float, y1: Float, r: Float) =
        items.filter { item -> item.bounds?.let { overlaps(it, x0, y0, x1, y1, r + item.stroke.brush.size) } == true }

    private fun sweep(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float): ImmutableParallelogram =
        ImmutableParallelogram.fromSegmentAndPadding(
            ImmutableSegment(ImmutableVec(x0, y0), ImmutableVec(x1, y1)),
            radius,
        )

    /** Prueba barata con la caja antes de la geométrica. */
    private fun overlaps(b: Box, x0: Float, y0: Float, x1: Float, y1: Float, r: Float): Boolean =
        minOf(x0, x1) - r <= b.xMax && max(x0, x1) + r >= b.xMin &&
            minOf(y0, y1) - r <= b.yMax && max(y0, y1) + r >= b.yMin

    private fun distanceToSegment(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0
        val dy = y1 - y0
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - x0) * dx + (py - y0) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (x0 + t * dx), py - (y0 + t * dy))
    }
}
