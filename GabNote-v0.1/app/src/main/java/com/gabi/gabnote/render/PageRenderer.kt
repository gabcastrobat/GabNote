package com.gabi.gabnote.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.gabi.gabnote.model.PAGE_H
import com.gabi.gabnote.model.PAGE_W
import com.gabi.gabnote.model.Page
import com.gabi.gabnote.model.Stroke
import com.gabi.gabnote.model.Template
import com.gabi.gabnote.model.Tool

/**
 * Dibuja páginas sobre un android.graphics.Canvas.
 * El mismo código sirve para la pantalla, para la caché del lienzo y para exportar a PDF.
 * `scale` = píxeles por unidad de página.
 */
object PageRenderer {

    fun newInkPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** Página completa: fondo + plantilla + trazos. */
    fun drawPage(canvas: Canvas, page: Page, scale: Float) {
        drawBackground(canvas, page.template, scale)
        val paint = newInkPaint()
        val path = Path()
        for (s in page.strokes) drawStroke(canvas, s, scale, paint, path)
    }

    fun drawBackground(canvas: Canvas, template: Template, scale: Float) {
        canvas.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = PAGE_W * scale
        val h = PAGE_H * scale
        when (template) {
            Template.BLANK -> Unit
            Template.LINED -> {
                p.color = 0xFFBFD7EE.toInt()
                p.strokeWidth = 1.6f * scale
                var y = 140f
                while (y < PAGE_H - 40f) {
                    canvas.drawLine(0f, y * scale, w, y * scale, p)
                    y += 46f
                }
                p.color = 0xFFF2B8B5.toInt()
                canvas.drawLine(100f * scale, 0f, 100f * scale, h, p)
            }
            Template.GRID -> {
                p.color = 0xFFDDE3EA.toInt()
                p.strokeWidth = 1.2f * scale
                var x = 40f
                while (x < PAGE_W) {
                    canvas.drawLine(x * scale, 0f, x * scale, h, p); x += 40f
                }
                var y = 40f
                while (y < PAGE_H) {
                    canvas.drawLine(0f, y * scale, w, y * scale, p); y += 40f
                }
            }
            Template.DOTS -> {
                p.color = 0xFFB0B8C4.toInt()
                p.style = Paint.Style.FILL
                val r = 2.2f * scale
                var y = 40f
                while (y < PAGE_H) {
                    var x = 40f
                    while (x < PAGE_W) {
                        canvas.drawCircle(x * scale, y * scale, r, p); x += 40f
                    }
                    y += 40f
                }
            }
        }
    }

    fun drawStroke(canvas: Canvas, s: Stroke, scale: Float, paint: Paint, path: Path) =
        drawStrokeData(canvas, s.tool, s.color, s.width, s.xs, s.ys, s.ps, s.size, scale, paint, path)

    /** Versión "cruda" para dibujar también el trazo en curso sin crear objetos. */
    fun drawStrokeData(
        canvas: Canvas,
        tool: Tool,
        color: Int,
        width: Float,
        xs: FloatArray,
        ys: FloatArray,
        ps: FloatArray,
        n: Int,
        scale: Float,
        paint: Paint,
        path: Path,
    ) {
        if (n <= 0) return
        paint.color = color

        if (tool == Tool.HIGHLIGHTER) {
            // Un solo Path con grosor fijo: así la transparencia queda pareja, sin manchas en los cruces.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = width * scale
            path.reset()
            path.moveTo(xs[0] * scale, ys[0] * scale)
            if (n == 1) path.lineTo(xs[0] * scale + 0.1f, ys[0] * scale)
            for (i in 1 until n) {
                val mx = (xs[i - 1] + xs[i]) / 2f * scale
                val my = (ys[i - 1] + ys[i]) / 2f * scale
                path.quadTo(xs[i - 1] * scale, ys[i - 1] * scale, mx, my)
            }
            path.lineTo(xs[n - 1] * scale, ys[n - 1] * scale)
            canvas.drawPath(path, paint)
            return
        }

        // Pluma: segmentos con grosor según la presión del lápiz.
        if (n == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(xs[0] * scale, ys[0] * scale, width * pressureFactor(ps[0]) * scale / 2f, paint)
            return
        }
        paint.style = Paint.Style.STROKE
        for (i in 1 until n) {
            paint.strokeWidth = width * pressureFactor((ps[i - 1] + ps[i]) / 2f) * scale
            canvas.drawLine(xs[i - 1] * scale, ys[i - 1] * scale, xs[i] * scale, ys[i] * scale, paint)
        }
    }

    private fun pressureFactor(p: Float) = 0.35f + 0.9f * p.coerceIn(0f, 1f)
}
