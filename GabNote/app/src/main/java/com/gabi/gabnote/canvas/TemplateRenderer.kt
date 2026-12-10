package com.gabi.gabnote.canvas

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.gabi.gabnote.tools.PageTemplate
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Dibuja el formato de la hoja como fondo (no son trazos: el borrador no los ve).
 * Todo está en unidades de la hoja, así que el patrón no se mueve al girar la tablet.
 */
class TemplateRenderer {

    private companion object {
        const val LINE_GAP = 48f      // rayada y Cornell
        const val GRID_GAP = 40f      // cuadriculada y punteada
        const val TOP = 140f          // dónde empiezan las líneas
        const val CORNELL_CUE_X = 300f
        const val CORNELL_SUMMARY_Y = 1500f
        const val STAFF_LINE_GAP = 14f
        const val STAFF_GAP = 96f     // espacio entre pentagramas
        const val SIDE_MARGIN = 60f
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.2f }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f; strokeCap = Paint.Cap.ROUND }
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f }
    private val staff = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.4f }

    /**
     * Hoja oscura: todas las plantillas (rayada, cuadriculada, punteada, Cornell, pentagrama y las
     * propias) con líneas de contraste suave sobre el papel carbón. Solo de pantalla.
     */
    var dark: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            applyPalette()
        }

    init {
        applyPalette()
    }

    private fun applyPalette() {
        if (dark) {
            line.color = 0xFF3A4658.toInt()
            grid.color = 0xFF2C3440.toInt()
            dot.color = 0xFF56606F.toInt()
            accent.color = 0xFF7A4B52.toInt()
            staff.color = 0xFF4A5567.toInt()
        } else {
            line.color = 0xFFC9D6E8.toInt()
            grid.color = 0xFFDDE4EE.toInt()
            dot.color = 0xFFAEB8C6.toInt()
            accent.color = 0xFFE2A0A0.toInt()
            staff.color = 0xFFA9B4C4.toInt()
        }
    }

    private val visible = RectF()
    private val inverse = Matrix()
    private var dots = FloatArray(0)

    /**
     * [pageHeight]: alto de la hoja (Etapa 27: la hoja continua es más alta; el formato se repite
     * hasta abajo).
     */
    fun draw(
        canvas: Canvas, template: PageTemplate, pageToScreen: Matrix, viewWidth: Int, viewHeight: Int,
        pageHeight: Float = PageSize.HEIGHT,
    ) {
        if (template == PageTemplate.BLANK) return
        // Zona visible en coordenadas de la hoja: solo se dibuja lo que se ve.
        pageToScreen.invert(inverse)
        visible.set(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        inverse.mapRect(visible)
        // Solo dentro de la hoja: fuera de ella (con zoom de alejar) no hay renglones.
        if (!visible.intersect(0f, 0f, PageSize.WIDTH, pageHeight)) return

        canvas.save()
        canvas.concat(pageToScreen)
        when (template) {
            PageTemplate.BLANK -> Unit
            PageTemplate.LINED -> horizontalLines(canvas, TOP, LINE_GAP, line)
            PageTemplate.GRID -> grid(canvas)
            PageTemplate.DOTTED -> dots(canvas)
            PageTemplate.CORNELL -> cornell(canvas)
            PageTemplate.STAFF -> staves(canvas)
        }
        canvas.restore()
    }

    private fun horizontalLines(canvas: Canvas, start: Float, gap: Float, paint: Paint, untilY: Float = visible.bottom) {
        var y = start + ceil(((visible.top - start) / gap).coerceAtLeast(0f)) * gap
        while (y <= untilY) {
            canvas.drawLine(visible.left, y, visible.right, y, paint)
            y += gap
        }
    }

    private fun grid(canvas: Canvas) {
        var x = floor(visible.left / GRID_GAP) * GRID_GAP
        while (x <= visible.right) {
            canvas.drawLine(x, visible.top, x, visible.bottom, grid)
            x += GRID_GAP
        }
        var y = floor(visible.top / GRID_GAP) * GRID_GAP
        while (y <= visible.bottom) {
            canvas.drawLine(visible.left, y, visible.right, y, grid)
            y += GRID_GAP
        }
    }

    private fun dots(canvas: Canvas) {
        val x0 = floor(visible.left / GRID_GAP) * GRID_GAP
        val y0 = floor(visible.top / GRID_GAP) * GRID_GAP
        val cols = ((visible.right - x0) / GRID_GAP).toInt() + 1
        val rows = ((visible.bottom - y0) / GRID_GAP).toInt() + 1
        val needed = cols * rows * 2
        if (dots.size < needed) dots = FloatArray(needed)
        var i = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            dots[i++] = x0 + c * GRID_GAP
            dots[i++] = y0 + r * GRID_GAP
        }
        canvas.drawPoints(dots, 0, i, dot)
    }

    /** Cornell: encabezado arriba, columna de claves a la izquierda y zona de resumen abajo. */
    private fun cornell(canvas: Canvas) {
        val header = TOP + LINE_GAP
        horizontalLines(canvas, header + LINE_GAP, LINE_GAP, line)
        // Etapa 27: en una hoja continua, la estructura (columna y resumen) se repite cada alto de hoja.
        var k = floor(visible.top / PageSize.HEIGHT).toInt().coerceAtLeast(0)
        while (k * PageSize.HEIGHT <= visible.bottom) {
            val dy = k * PageSize.HEIGHT
            canvas.drawLine(visible.left, dy + header, visible.right, dy + header, accent)
            canvas.drawLine(CORNELL_CUE_X, dy + header, CORNELL_CUE_X, dy + CORNELL_SUMMARY_Y, accent)
            canvas.drawLine(visible.left, dy + CORNELL_SUMMARY_Y, visible.right, dy + CORNELL_SUMMARY_Y, accent)
            k++
        }
    }

    /** Pentagramas: grupos de 5 líneas con margen a los lados. */
    private fun staves(canvas: Canvas) {
        val period = STAFF_LINE_GAP * 4 + STAFF_GAP
        val left = visible.left + SIDE_MARGIN
        val right = visible.right - SIDE_MARGIN
        var top = TOP + ceil(((visible.top - TOP - period) / period).coerceAtLeast(0f)) * period
        while (top <= visible.bottom) {
            for (k in 0 until 5) {
                val y = top + k * STAFF_LINE_GAP
                canvas.drawLine(left, y, right, y, staff)
            }
            canvas.drawLine(left, top, left, top + STAFF_LINE_GAP * 4, staff)
            canvas.drawLine(right, top, right, top + STAFF_LINE_GAP * 4, staff)
            top += period
        }
    }

    // ---- Plantillas propias (Etapa 26) ---------------------------------------------------------

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val imageRect = RectF()

    /**
     * Plantilla propia en la hoja oscura: el blanco del papel pasa al carbón de la hoja y las
     * líneas oscuras pasan a gris claro (inversión suave, por canal: blanco → 31, negro → 200).
     */
    private val darkImageFilter = run {
        val k = (200f - 31f) / 255f
        android.graphics.ColorMatrixColorFilter(
            android.graphics.ColorMatrix(
                floatArrayOf(
                    -k, 0f, 0f, 0f, 200f,
                    0f, -k, 0f, 0f, 202f,
                    0f, 0f, -k, 0f, 208f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )
    }

    /**
     * Dibuja la imagen de una plantilla propia ajustada a la hoja sin deformarla (entera, centrada).
     * [m] lleva de la hoja al Canvas.
     */
    fun drawImage(canvas: Canvas, image: android.graphics.Bitmap, m: Matrix, pageHeight: Float = PageSize.HEIGHT) {
        imagePaint.colorFilter = if (dark) darkImageFilter else null
        val s = minOf(PageSize.WIDTH / image.width, PageSize.HEIGHT / image.height)
        val w = image.width * s
        val h = image.height * s
        canvas.save()
        canvas.concat(m)
        // Etapa 27: en una hoja continua la plantilla se repite cada alto de hoja.
        var dy = 0f
        while (dy < pageHeight) {
            imageRect.set((PageSize.WIDTH - w) / 2, dy + (PageSize.HEIGHT - h) / 2, (PageSize.WIDTH + w) / 2, dy + (PageSize.HEIGHT + h) / 2)
            if (canvas.quickReject(imageRect).not()) canvas.drawBitmap(image, null, imageRect, imagePaint)
            dy += PageSize.HEIGHT
        }
        canvas.restore()
    }
}
