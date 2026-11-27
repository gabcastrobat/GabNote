package com.gabi.gabnote.canvas

import com.gabi.gabnote.tools.ShapeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Figuras "chuecas" sintéticas (con temblor) para comprobar el detector de autoforma. */
class AutoShapeTest {

    private var rnd = Random(42)

    /** Recorre una polilínea con puntos cada 3 unidades y le suma temblor de ±[jitter]. */
    private fun wobbly(vararg xy: Float, jitter: Float = 4f): FloatArray {
        val out = ArrayList<Float>()
        for (i in 1 until xy.size / 2) {
            val ax = xy[2 * i - 2]; val ay = xy[2 * i - 1]; val bx = xy[2 * i]; val by = xy[2 * i + 1]
            val n = maxOf(1, (hypot(bx - ax, by - ay) / 3).toInt())
            for (k in 0 until n) {
                out += ax + (bx - ax) * k / n + (rnd.nextFloat() - 0.5f) * 2 * jitter
                out += ay + (by - ay) * k / n + (rnd.nextFloat() - 0.5f) * 2 * jitter
            }
        }
        out += xy[xy.size - 2]; out += xy[xy.size - 1]
        return out.toFloatArray()
    }

    private fun wobblyCircle(cx: Float, cy: Float, rx: Float, ry: Float, gapDeg: Int = 20): FloatArray {
        val pts = ArrayList<Float>()
        for (deg in 0..(360 - gapDeg) step 3) {
            val a = deg * PI / 180
            val wob = 1f + 0.06f * sin(3 * a).toFloat() + (rnd.nextFloat() - 0.5f) * 0.04f
            pts += cx + rx * wob * cos(a).toFloat()
            pts += cy + ry * wob * sin(a).toFloat()
        }
        return pts.toFloatArray()
    }

    @Test fun crookedCircleBecomesCircle() {
        val r = AutoShape.recognize(wobblyCircle(500f, 500f, 200f, 185f))
        assertTrue(r is AutoShape.Closed)
        // El círculo perfecto: todos los puntos a la misma distancia de su centro.
        val c = r as AutoShape.Closed
        val o = c.outline
        val d0 = hypot(o[0] - c.cx, o[1] - c.cy)
        for (i in 0 until o.size / 2) assertEquals(d0, hypot(o[2 * i] - c.cx, o[2 * i + 1] - c.cy), 0.5f)
    }

    @Test fun ellipse() {
        val r = AutoShape.recognize(wobblyCircle(500f, 500f, 300f, 150f))
        assertTrue(r is AutoShape.Closed)
    }

    @Test fun crookedTriangle() {
        val r = AutoShape.recognize(wobbly(500f, 200f, 750f, 600f, 250f, 610f, 495f, 215f))
        assertTrue(r is AutoShape.Closed)
        assertEquals(4, r!!.outline.size / 2) // 3 vértices + cierre
    }

    @Test fun arrowOneStroke() {
        // Cuerpo de izquierda a derecha, rayita de arriba, vuelta a la punta, rayita de abajo.
        val r = AutoShape.recognize(wobbly(100f, 400f, 600f, 410f, 520f, 350f, 600f, 410f, 515f, 470f, jitter = 2f))
        assertTrue(r is AutoShape.Open)
        assertEquals(ShapeKind.ARROW, (r as AutoShape.Open).kind)
    }

    @Test fun straightLine() {
        val r = AutoShape.recognize(wobbly(100f, 100f, 700f, 300f, jitter = 3f))
        assertTrue(r is AutoShape.Open)
        assertEquals(ShapeKind.LINE, (r as AutoShape.Open).kind)
    }

    @Test fun squareAndRectangle() {
        val sq = AutoShape.recognize(wobbly(200f, 200f, 500f, 205f, 498f, 510f, 195f, 500f, 202f, 215f))
        assertNotNull(sq)
        val o = sq!!.outline
        assertEquals(hypot(o[2] - o[0], o[3] - o[1]), hypot(o[4] - o[2], o[5] - o[3]), 0.5f) // lados iguales
        val rect = AutoShape.recognize(wobbly(200f, 200f, 700f, 205f, 698f, 420f, 195f, 415f, 202f, 215f))
        assertNotNull(rect)
    }

    @Test fun rhombus() {
        val r = AutoShape.recognize(wobbly(400f, 100f, 600f, 300f, 400f, 500f, 200f, 300f, 405f, 115f))
        assertTrue(r is AutoShape.Closed)
    }

    @Test fun pentagramStar() {
        // Estrella de un trazo: une cada segunda punta de un pentágono.
        val pts = ArrayList<Float>()
        for (i in 0..5) {
            val a = -PI / 2 + i * 4 * PI / 5
            pts += (500 + 250 * cos(a)).toFloat(); pts += (500 + 250 * sin(a)).toFloat()
        }
        val r = AutoShape.recognize(wobbly(*pts.toFloatArray(), jitter = 3f))
        assertTrue(r is AutoShape.Closed)
        assertEquals(11, r!!.outline.size / 2)
    }

    @Test fun outlineStar() {
        val pts = ArrayList<Float>()
        for (i in 0..10) {
            val a = -PI / 2 + i * PI / 5
            val rr = if (i % 2 == 0) 250.0 else 100.0
            pts += (500 + rr * cos(a)).toFloat(); pts += (500 + rr * sin(a)).toFloat()
        }
        val r = AutoShape.recognize(wobbly(*pts.toFloatArray(), jitter = 3f))
        assertTrue(r is AutoShape.Closed)
        assertEquals(11, r!!.outline.size / 2)
    }

    @Test fun scribbleStaysAsIs() {
        val pts = ArrayList<Float>()
        var x = 300f; var y = 300f
        repeat(120) { x += (rnd.nextFloat() - 0.5f) * 60; y += (rnd.nextFloat() - 0.5f) * 60; pts += x; pts += y }
        assertNull(AutoShape.recognize(pts.toFloatArray()))
    }

    @Test fun handwrittenWordStaysAsIs() {
        // Una "palabra" en cursiva: ondas a lo largo de una línea.
        val pts = ArrayList<Float>()
        for (i in 0..200) {
            val t = i / 200f
            pts += 100 + 600 * t
            pts += (400 + 40 * sin(t * 2 * PI * 6) + 15 * sin(t * 2 * PI * 13)).toFloat()
        }
        assertNull(AutoShape.recognize(pts.toFloatArray()))
    }

    @Test fun adjustingScalesFromCenter() {
        val r = AutoShape.recognize(wobblyCircle(500f, 500f, 200f, 200f))!!
        val bigger = AutoShape.adjusted(r, 700f, 500f, 900f, 500f) // el lápiz se aleja al doble
        val c = r as AutoShape.Closed
        assertEquals(2f * hypot(r.outline[0] - c.cx, r.outline[1] - c.cy), hypot(bigger[0] - c.cx, bigger[1] - c.cy), 1f)
    }

    /** Lo que pide la etapa: círculo chueco, triángulo y flecha, con 30 temblores distintos. */
    @Test fun stableAcrossManyHands() {
        var circle = 0; var triangle = 0; var arrow = 0
        for (seed in 1..30) {
            rnd = Random(seed)
            if (AutoShape.recognize(wobblyCircle(500f, 500f, 180f + seed, 170f + seed / 2f)) is AutoShape.Closed) circle++
            if (AutoShape.recognize(wobbly(500f, 200f, 760f, 600f, 240f, 615f, 492f, 218f, jitter = 5f))?.outline?.size == 8) triangle++
            val a = AutoShape.recognize(wobbly(100f, 400f, 600f, 410f, 525f, 352f, 600f, 410f, 518f, 468f, jitter = 3f))
            if ((a as? AutoShape.Open)?.kind == ShapeKind.ARROW) arrow++
        }
        println("AUTOSHAPE circle=$circle/30 triangle=$triangle/30 arrow=$arrow/30")
        assertTrue(circle >= 28 && triangle >= 28 && arrow >= 28)
    }
}
