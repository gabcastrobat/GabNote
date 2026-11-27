package com.gabi.gabnote.canvas

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Regla en coordenadas de la hoja: centro, ángulo y medidas.
 * Se mueve y rota con dos dedos; el ángulo se ajusta a múltiplos de 45° cuando pasa cerca.
 * Un trazo que empieza junto a uno de sus bordes largos se proyecta sobre ese borde.
 */
class Ruler {
    var visible = false
    var cx = 600f
    var cy = 600f
    var angleDeg = 0f
        private set

    val length = 1100f
    val width = 110f

    /** Distancia al borde (fuera de la regla) dentro de la cual el trazo se endereza. */
    private val snapReach = 36f

    fun setAngle(raw: Float) {
        var a = ((raw % 360f) + 360f) % 360f
        // Imán a 0°, 45°, 90°… (±3°).
        val nearest = (a / 45f).roundToInt() * 45f
        if (abs(a - nearest) < 3f) a = nearest % 360f
        angleDeg = a
    }

    /** Ángulo para mostrar: de 0° a 180° (la regla no tiene sentido de ida o vuelta). */
    val displayAngle: Int get() = (angleDeg.roundToInt() % 180)

    private val ux get() = cos(Math.toRadians(angleDeg.toDouble())).toFloat()
    private val uy get() = sin(Math.toRadians(angleDeg.toDouble())).toFloat()

    /** Coordenadas locales de un punto: a lo largo (u) y a lo ancho (v), desde el centro. */
    private fun local(x: Float, y: Float): Pair<Float, Float> {
        val dx = x - cx
        val dy = y - cy
        return (dx * ux + dy * uy) to (-dx * uy + dy * ux)
    }

    /**
     * Si (x, y) está sobre la regla o junto a un borde largo, devuelve qué borde usar
     * (+1 = inferior, −1 = superior en la regla sin rotar); si no, 0.
     */
    fun edgeNear(x: Float, y: Float): Int {
        if (!visible) return 0
        val (u, v) = local(x, y)
        if (abs(u) > length / 2 + snapReach) return 0
        if (abs(v) > width / 2 + snapReach) return 0
        return if (v >= 0) 1 else -1
    }

    /** Proyecta (x, y) sobre el borde [edge] y devuelve el punto resultante. */
    fun project(x: Float, y: Float, edge: Int, out: FloatArray) {
        val (u, _) = local(x, y)
        val v = edge * width / 2
        out[0] = cx + u * ux - v * uy
        out[1] = cy + u * uy + v * ux
    }

    fun contains(x: Float, y: Float): Boolean {
        val (u, v) = local(x, y)
        return abs(u) <= length / 2 && abs(v) <= width / 2
    }

    // ---- Dibujo ------------------------------------------------------------------------------

    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCE8ECF3.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7D8799.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7D8799.toInt(); strokeWidth = 1.5f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1F2330.toInt(); textSize = 30f; textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }

    fun draw(canvas: Canvas, pageToScreen: Matrix) {
        if (!visible) return
        canvas.save()
        canvas.concat(pageToScreen)
        canvas.translate(cx, cy)
        canvas.rotate(angleDeg)
        val l = -length / 2
        val t = -width / 2
        canvas.drawRoundRect(l, t, -l, -t, 10f, 10f, body)
        canvas.drawRoundRect(l, t, -l, -t, 10f, 10f, edge)
        // Marcas en ambos bordes: cada 10 unidades, más largas cada 50.
        var u = l + 10f
        var i = 1
        while (u < -l) {
            val h = if (i % 5 == 0) 18f else 9f
            canvas.drawLine(u, t, u, t + h, tick)
            canvas.drawLine(u, -t, u, -t - h, tick)
            u += 10f
            i++
        }
        // Ángulo en el centro (siempre legible: se endereza si la regla está "al revés").
        val upside = angleDeg > 90f && angleDeg < 270f
        if (upside) canvas.rotate(180f)
        canvas.drawText("${displayAngle}°", 0f, 11f, label)
        canvas.restore()
    }
}
