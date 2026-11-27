package com.gabi.gabnote.canvas

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Diseños de cinta, dibujados por código. Cada uno es un fondo con un motivo que se repite
 * y bordes dentados en las puntas, como cinta cortada a mano.
 */
object Tapes {

    class Design(val name: String, val base: Int, val motif: Int, val pattern: Int)

    private const val STRIPES = 0
    private const val DOTS = 1
    private const val CHECKS = 2
    private const val PLAIN = 3

    val designs = listOf(
        Design("Rayas", 0xFFF6C9D0.toInt(), 0xFFEFA3B1.toInt(), STRIPES),
        Design("Puntos", 0xFFBFE3E0.toInt(), 0xFFFFFFFF.toInt(), DOTS),
        Design("Cuadros", 0xFFFCE7A8.toInt(), 0xFFF2CF6B.toInt(), CHECKS),
        Design("Kraft", 0xFFD9BC94.toInt(), 0xFFC9A77A.toInt(), PLAIN),
    )

    private val shaders = HashMap<Int, BitmapShader>()

    private fun shader(index: Int): BitmapShader = shaders.getOrPut(index) {
        val d = designs[index]
        val size = 24
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(d.base)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = d.motif }
        when (d.pattern) {
            STRIPES -> {
                p.strokeWidth = 6f
                c.drawLine(-4f, size + 4f, size + 4f, -4f, p)
                c.drawLine(-4f, 2 * size + 4f, 2 * size + 4f, -4f, p)
                c.drawLine(-size - 4f, size + 4f, 4f, -4f, p)
            }
            DOTS -> {
                c.drawCircle(6f, 6f, 3f, p)
                c.drawCircle(18f, 18f, 3f, p)
            }
            CHECKS -> {
                c.drawRect(0f, 0f, 12f, 12f, p)
                c.drawRect(12f, 12f, 24f, 24f, p)
            }
            PLAIN -> {
                // Fibras del papel.
                p.strokeWidth = 1f
                c.drawLine(0f, 5f, 24f, 7f, p)
                c.drawLine(0f, 15f, 24f, 14f, p)
                c.drawLine(3f, 21f, 20f, 22f, p)
            }
        }
        BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val revealed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val path = Path()
    private val local = Matrix()

    /**
     * Dibuja la cinta en coordenadas de la hoja (el canvas ya debe tener aplicada la matriz).
     * Destapada solo se ve un contorno tenue para saber dónde está.
     */
    // Sincronizado: el exportador de PDF dibuja cintas en otro hilo y aquí se reusan el
    // trazado y la pintura.
    @Synchronized
    fun draw(canvas: Canvas, tape: TapeItem, covered: Boolean) {
        val len = hypot(tape.x1 - tape.x0, tape.y1 - tape.y0)
        if (len < 1f) return
        val angle = Math.toDegrees(atan2(tape.y1 - tape.y0, tape.x1 - tape.x0).toDouble()).toFloat()
        canvas.save()
        canvas.translate(tape.x0, tape.y0)
        canvas.rotate(angle)
        buildOutline(len, tape.width)
        val design = designs[tape.design.coerceIn(0, designs.lastIndex)]
        if (covered) {
            val s = shader(tape.design.coerceIn(0, designs.lastIndex))
            local.reset()
            s.setLocalMatrix(local)
            fill.shader = s
            fill.alpha = 245
            canvas.drawPath(path, fill)
        } else {
            revealed.color = design.motif
            revealed.alpha = 170
            canvas.drawPath(path, revealed)
        }
        canvas.restore()
    }

    /** Rectángulo de largo [len] y ancho [w] con las puntas dentadas. */
    private fun buildOutline(len: Float, w: Float) {
        path.reset()
        val half = w / 2
        val teeth = 6
        val depth = (w * 0.08f).coerceIn(2f, 8f)
        path.moveTo(0f, -half)
        path.lineTo(len, -half)
        for (i in 1..teeth) {
            val y = -half + w * i / teeth
            val x = if (i % 2 == 1) len - depth else len
            path.lineTo(x, y)
        }
        path.lineTo(0f, half)
        for (i in 1..teeth) {
            val y = half - w * i / teeth
            val x = if (i % 2 == 1) depth else 0f
            path.lineTo(x, y)
        }
        path.close()
    }
}
