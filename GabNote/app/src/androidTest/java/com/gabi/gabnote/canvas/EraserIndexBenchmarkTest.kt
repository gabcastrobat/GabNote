package com.gabi.gabnote.canvas

import android.graphics.Matrix
import android.graphics.RenderNode
import android.os.SystemClock
import android.util.Log
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.Pens
import com.gabi.gabnote.tools.Textures
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sin

/**
 * Etapa 42: mide el borrador en una hoja llena (1500 trazos), antes y después del índice por
 * zonas, y cuánto cuesta volver a grabar la hoja entera. No toca los cuadernos: todo en memoria.
 *
 * Los números salen en el log con la etiqueta GabNoteBench. Además revisa que el índice dé
 * exactamente lo mismo que recorrer toda la hoja.
 */
@RunWith(AndroidJUnit4::class)
class EraserIndexBenchmarkTest {

    private var nextId = 1L

    /** 30 renglones de 50 "letras": zigzags de ~24 puntos, como letra a mano. */
    private fun fullPage(): List<PageItem> {
        val brush = Pens.brush(PenType.BALLPOINT, 4f)
        val items = ArrayList<PageItem>()
        for (row in 0 until 30) {
            val baseY = 120f + row * 85f
            for (col in 0 until 50) {
                val x0 = 80f + col * 35f
                val pts = FloatArray(48)
                for (i in 0 until 24) {
                    pts[2 * i] = x0 + i * 1.2f
                    pts[2 * i + 1] = baseY + 20f * sin(i * 0.9f + col)
                }
                items += InkItem(nextId++, items.size, PenType.BALLPOINT, Shapes.toStroke(pts, brush))
            }
        }
        return items
    }

    /** Un borrón: ida y vuelta en zigzag por el medio de la hoja, en pasos de 6 unidades. */
    private fun eraserPath(): List<FloatArray> {
        val path = ArrayList<FloatArray>()
        var x = 200f
        var y = 900f
        var dir = 1f
        repeat(400) {
            val nx = x + 6f * dir
            val ny = y + 1.5f
            path += floatArrayOf(x, y, nx, ny)
            x = nx; y = ny
            if (x > 1700f || x < 200f) dir = -dir
        }
        return path
    }

    private fun ms(nanos: Long) = "%.3f ms".format(nanos / 1_000_000.0)

    @Test
    fun borrador_con_indice_da_lo_mismo_y_mide_cuanto_tarda() {
        val items = fullPage()
        val doc = PageDocument(items, { nextId++ }, {})
        val radius = 20f
        val path = eraserPath()

        // Calentar (JIT) antes de medir.
        repeat(3) {
            for (s in path.take(50)) {
                Erasers.cut(doc.inks.filter(doc.editable), s[0], s[1], s[2], s[3], radius) { 0L }
                near(doc, s, radius)
            }
        }

        var before = 0L
        var after = 0L
        var worstBefore = 0L
        var worstAfter = 0L
        var touched = 0
        for (s in path) {
            // Antes: cada muestra filtraba y revisaba toda la hoja.
            val t0 = SystemClock.elapsedRealtimeNanos()
            val (oldRemoved, _) = Erasers.cut(doc.inks.filter(doc.editable), s[0], s[1], s[2], s[3], radius) { 0L }
            val t1 = SystemClock.elapsedRealtimeNanos()
            // Ahora: solo los trazos de la zona.
            val (newRemoved, _) = Erasers.cut(near(doc, s, radius), s[0], s[1], s[2], s[3], radius) { 0L }
            val t2 = SystemClock.elapsedRealtimeNanos()
            assertEquals(oldRemoved.map { it.id }, newRemoved.map { it.id })
            val strokeOld = Erasers.strokesHit(doc.inks.filter(doc.editable), s[0], s[1], s[2], s[3], radius)
            val strokeNew = Erasers.strokesHit(near(doc, s, radius), s[0], s[1], s[2], s[3], radius)
            assertEquals(strokeOld.map { it.id }, strokeNew.map { it.id })
            if (oldRemoved.isNotEmpty()) touched++
            before += t1 - t0
            after += t2 - t1
            worstBefore = maxOf(worstBefore, t1 - t0)
            worstAfter = maxOf(worstAfter, t2 - t1)
        }
        val n = path.size
        Log.i(TAG, "Hoja con ${items.size} trazos, $n muestras del borrador ($touched tocan tinta)")
        Log.i(TAG, "Antes (toda la hoja): promedio ${ms(before / n)} por muestra, peor ${ms(worstBefore)}")
        Log.i(TAG, "Ahora (por zonas):    promedio ${ms(after / n)} por muestra, peor ${ms(worstAfter)}")
        if (after > 0) Log.i(TAG, "Unas %.1f veces más rápido".format(before.toDouble() / after))
    }

    @Test
    fun nextZ_es_la_mas_alta() {
        val doc = PageDocument(fullPage(), { nextId++ }, {})
        assertEquals(doc.items.maxOf { it.z } + 1, doc.nextZ())
    }

    @Test
    fun mide_cuanto_cuesta_grabar_la_hoja_entera() {
        // Lo que hace CommittedStrokesView cuando algo cambia (p. ej. cada cuadro mientras se borra).
        val items = fullPage().filterIsInstance<InkItem>()
        val renderer = CanvasStrokeRenderer.create(Textures.store)
        val node = RenderNode("bench").apply { setPosition(0, 0, 1920, 1200) }
        val matrix = Matrix()
        fun record(): Long {
            val t0 = SystemClock.elapsedRealtimeNanos()
            val canvas = node.beginRecording(1920, 1200)
            try {
                for (item in items) renderer.draw(canvas, item.stroke, matrix)
            } finally {
                node.endRecording()
            }
            return SystemClock.elapsedRealtimeNanos() - t0
        }
        repeat(5) { record() }
        val runs = List(20) { record() }
        Log.i(TAG, "Grabar ${items.size} trazos: promedio ${ms(runs.average().toLong())}, peor ${ms(runs.max())} (un cuadro a 90 Hz dura 11,1 ms)")
    }

    private fun near(doc: PageDocument, s: FloatArray, radius: Float): List<InkItem> {
        val pad = radius + doc.maxBrushSize + 1f
        return doc.editableInksNear(
            minOf(s[0], s[2]) - pad, minOf(s[1], s[3]) - pad,
            maxOf(s[0], s[2]) + pad, maxOf(s[1], s[3]) + pad,
        )
    }

    private companion object {
        const val TAG = "GabNoteBench"
    }
}
