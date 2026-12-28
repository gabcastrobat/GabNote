package com.gabi.gabnote.canvas

import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.Pens
import com.gabi.gabnote.tools.PressureCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Etapa 47: con la misma fuerza, la pluma sale más gruesa con la curva suave y más fina con la
 * firme. Con la normal, igual que antes.
 */
@RunWith(AndroidJUnit4::class)
class PressureCurveInkTest {

    /** Alto del trazo horizontal: es su grosor. */
    private fun thickness(curve: PressureCurve, rawPressure: Float): Float {
        val batch = MutableStrokeInputBatch()
        val input = StrokeInput()
        for (i in 0..60) {
            input.update(
                x = 100f + i * 5f,
                y = 200f,
                elapsedTimeMillis = i * 8L,
                toolType = InputToolType.STYLUS,
                pressure = curve.apply(rawPressure),
            )
            batch.add(input)
        }
        val box = Stroke(Pens.brush(PenType.FOUNTAIN, 20f), batch).shape.computeBoundingBox()!!
        return box.yMax - box.yMin
    }

    @Test
    fun laCurvaCambiaElGrosorConLaMismaFuerza() {
        val soft = thickness(PressureCurve.SOFT, 0.3f)
        val normal = thickness(PressureCurve.NORMAL, 0.3f)
        val firm = thickness(PressureCurve.FIRM, 0.3f)
        assertTrue("suave $soft > normal $normal", soft > normal * 1.05f)
        assertTrue("normal $normal > firme $firm", normal > firm * 1.05f)
    }

    @Test
    fun aFondoTodasIgual() {
        val normal = thickness(PressureCurve.NORMAL, 1f)
        assertEquals(normal, thickness(PressureCurve.SOFT, 1f), 0.01f)
        assertEquals(normal, thickness(PressureCurve.FIRM, 1f), 0.01f)
    }
}
