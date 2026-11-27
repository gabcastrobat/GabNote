package com.gabi.gabnote.canvas

import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.gabi.gabnote.tools.ShapeKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometría de las formas, en coordenadas de la hoja. Cada forma es una polilínea (pares x,y)
 * que se convierte en un trazo de la pluma actual: así se borra, se selecciona y se deshace
 * como cualquier otro trazo.
 */
object Shapes {

    /** Polilínea de [kind] arrastrada de (x0,y0) a (x1,y1). */
    fun outline(kind: ShapeKind, x0: Float, y0: Float, x1: Float, y1: Float): FloatArray {
        // Cuadrado y círculo: lado igual al mayor, en la dirección del arrastre.
        var ex = x1
        var ey = y1
        if (kind == ShapeKind.SQUARE || kind == ShapeKind.CIRCLE) {
            val side = max(abs(x1 - x0), abs(y1 - y0))
            ex = x0 + side * (if (x1 >= x0) 1f else -1f)
            ey = y0 + side * (if (y1 >= y0) 1f else -1f)
        }
        val l = min(x0, ex)
        val t = min(y0, ey)
        val r = max(x0, ex)
        val b = max(y0, ey)
        val cx = (l + r) / 2
        val cy = (t + b) / 2
        val rx = (r - l) / 2
        val ry = (b - t) / 2
        return when (kind) {
            ShapeKind.LINE -> floatArrayOf(x0, y0, x1, y1)
            ShapeKind.ARROW -> arrow(x0, y0, x1, y1)
            ShapeKind.RECT, ShapeKind.SQUARE -> closed(l, t, r, t, r, b, l, b)
            ShapeKind.ELLIPSE, ShapeKind.CIRCLE -> radial(cx, cy, rx, ry, 72) { 1f }
            ShapeKind.TRIANGLE -> closed(cx, t, r, b, l, b)
            ShapeKind.RHOMBUS -> closed(cx, t, r, cy, cx, b, l, cy)
            ShapeKind.POLYGON -> regular(cx, cy, rx, ry, 6, 1f)
            ShapeKind.STAR -> regular(cx, cy, rx, ry, 5, 0.42f)
            // Nube: elipse con 9 lóbulos (|sen| deja la muesca entre lóbulo y lóbulo).
            ShapeKind.CLOUD -> radial(cx, cy, rx, ry, 180) { a -> 0.84f + 0.16f * abs(sin(4.5f * a)) }
            ShapeKind.BUBBLE -> bubble(l, t, r, b)
        }
    }

    /**
     * Convierte una polilínea en trazo: puntos cada ~3 unidades, presión constante y tiempo
     * parejo, como si se hubiera dibujado con pulso perfecto.
     */
    fun toStroke(points: FloatArray, brush: Brush, pressure: Float = 0.6f): Stroke {
        val dense = densify(points, 3f)
        val batch = MutableStrokeInputBatch()
        val input = StrokeInput()
        for (i in 0 until dense.size / 2) {
            input.update(
                x = dense[2 * i],
                y = dense[2 * i + 1],
                elapsedTimeMillis = i * 4L,
                toolType = InputToolType.STYLUS,
                pressure = pressure.coerceIn(0.05f, 1f),
            )
            batch.add(input)
        }
        return Stroke(brush, batch)
    }

    // ---- Formas ------------------------------------------------------------------------------

    private fun closed(vararg xy: Float): FloatArray = xy + floatArrayOf(xy[0], xy[1])

    private inline fun radial(cx: Float, cy: Float, rx: Float, ry: Float, steps: Int, scale: (Float) -> Float): FloatArray {
        val out = FloatArray((steps + 1) * 2)
        for (i in 0..steps) {
            val a = (2 * PI * i / steps - PI / 2).toFloat()
            val k = scale(a + (PI / 2).toFloat())
            out[2 * i] = cx + rx * k * cos(a)
            out[2 * i + 1] = cy + ry * k * sin(a)
        }
        return out
    }

    /** Polígono regular (inner = 1) o estrella (inner < 1: radio de los vértices interiores). */
    private fun regular(cx: Float, cy: Float, rx: Float, ry: Float, points: Int, inner: Float): FloatArray {
        val n = if (inner < 1f) points * 2 else points
        val out = FloatArray((n + 1) * 2)
        for (i in 0..n) {
            val a = (2 * PI * (i % n) / n - PI / 2).toFloat()
            val k = if (inner < 1f && i % 2 == 1) inner else 1f
            out[2 * i] = cx + rx * k * cos(a)
            out[2 * i + 1] = cy + ry * k * sin(a)
        }
        return out
    }

    /** Flecha de un solo trazo: cuerpo, un lado de la punta, vuelve a la punta y el otro lado. */
    private fun arrow(x0: Float, y0: Float, x1: Float, y1: Float): FloatArray {
        val len = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
        val head = max(16f, min(60f, len * 0.18f))
        val a = atan2(y1 - y0, x1 - x0)
        val spread = (PI / 7).toFloat()
        val hx1 = x1 - head * cos(a - spread)
        val hy1 = y1 - head * sin(a - spread)
        val hx2 = x1 - head * cos(a + spread)
        val hy2 = y1 - head * sin(a + spread)
        return floatArrayOf(x0, y0, x1, y1, hx1, hy1, x1, y1, hx2, hy2)
    }

    /** Globo de diálogo: rectángulo redondeado con la cola abajo a la izquierda. */
    private fun bubble(l: Float, t: Float, r: Float, b: Float): FloatArray {
        val w = r - l
        val bodyB = t + (b - t) * 0.78f
        val rad = min(w, bodyB - t) * 0.18f
        val pts = ArrayList<Float>()
        fun arc(cx: Float, cy: Float, from: Double) {
            for (i in 0..6) {
                val a = from + PI / 2 * i / 6
                pts += cx + rad * cos(a).toFloat()
                pts += cy + rad * sin(a).toFloat()
            }
        }
        arc(l + rad, t + rad, PI)              // arriba izquierda
        arc(r - rad, t + rad, -PI / 2)         // arriba derecha
        arc(r - rad, bodyB - rad, 0.0)         // abajo derecha
        // borde inferior con la cola
        pts += l + w * 0.38f; pts += bodyB
        pts += l + w * 0.16f; pts += b
        pts += l + w * 0.24f; pts += bodyB
        arc(l + rad, bodyB - rad, PI / 2)      // abajo izquierda
        pts += pts[0]; pts += pts[1]
        return pts.toFloatArray()
    }

    private fun densify(points: FloatArray, step: Float): FloatArray {
        val out = ArrayList<Float>()
        out += points[0]; out += points[1]
        for (i in 1 until points.size / 2) {
            val ax = points[2 * i - 2]; val ay = points[2 * i - 1]
            val bx = points[2 * i]; val by = points[2 * i + 1]
            val n = max(1, (hypot(bx - ax, by - ay) / step).toInt())
            for (k in 1..n) {
                out += ax + (bx - ax) * k / n
                out += ay + (by - ay) * k / n
            }
        }
        return out.toFloatArray()
    }
}
