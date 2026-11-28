package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.gabi.gabnote.tools.TextFonts
import java.util.WeakHashMap
import kotlin.math.ceil

/**
 * Dibuja los textos de la hoja: en pantalla, en las miniaturas y en el PDF (donde sale como texto
 * de verdad, no como imagen). Todo en unidades de la hoja.
 *
 * Los cuadros de texto (Etapa 22) se parten en líneas con StaticLayout, con los mismos ajustes que
 * el EditText con el que se escriben ([configure]), para que se vean igual al editar y al dibujar.
 */
object TextRender {

    /**
     * En el PDF, las fuentes manuscritas sin letras alternativas ni ligaduras: Caveat cambia una
     * letra según sus vecinas y esas variantes no se pueden leer como texto (al seleccionar o
     * buscar en el PDF salían cortadas). Se ven casi iguales.
     */
    private const val PDF_FEATURES = "'calt' 0, 'liga' 0, 'clig' 0"

    /** Paint para escribir o medir un texto con ese estilo. */
    fun paint(context: Context, font: Int, bold: Boolean, size: Float, color: Int, forPdf: Boolean = false): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = TextFonts.typeface(context, font, bold)
            textSize = size
            this.color = color
            if (forPdf) fontFeatureSettings = PDF_FEATURES
        }

    /** Líneas del cuadro: [width] en unidades de la hoja. */
    fun layout(
        context: Context, text: CharSequence, font: Int, bold: Boolean, size: Float, color: Int, width: Float,
        forPdf: Boolean = false,
    ): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint(context, font, bold, size, color, forPdf), ceil(width).toInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()

    /** Mismos ajustes de líneas en el EditText del editor. */
    fun configure(edit: android.widget.TextView) {
        edit.includeFontPadding = false
        edit.breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        edit.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        edit.setLineSpacing(0f, 1f)
        edit.letterSpacing = 0f
        edit.setPadding(0, 0, 0, 0)
    }

    /** Alto del cuadro con ese texto (al menos una línea). */
    fun boxHeight(context: Context, text: CharSequence, font: Int, bold: Boolean, size: Float, width: Float): Float =
        layout(context, text.ifEmpty { " " }, font, bold, size, 0, width).height.toFloat()

    /** Líneas ya armadas de cada cuadro de la pantalla (solo hilo principal; se van solas con el TextItem). */
    private val screenCache = WeakHashMap<TextItem, StaticLayout>()

    /**
     * Dibuja [item] con la matriz [m] (hoja → Canvas). [cached]: reutilizar las líneas armadas
     * (solo desde el hilo principal, en pantalla).
     */
    fun draw(canvas: Canvas, context: Context, item: TextItem, m: Matrix, cached: Boolean, forPdf: Boolean = false) {
        canvas.save()
        canvas.concat(m)
        canvas.translate(item.cx, item.cy)
        canvas.rotate(item.rotation)
        canvas.translate(-item.w / 2, -item.h / 2)
        if (item.isBox) {
            val layout = if (cached) screenCache.getOrPut(item) { layoutOf(context, item) }
            else layout(context, item.text, item.font, item.bold, item.size, item.color, item.boxWidth, forPdf)
            layout.draw(canvas)
        } else {
            // Texto embellecido: una línea; la línea base queda donde corresponde según la fuente.
            val paint = if (cached) screenPaints.getOrPut(item) { paintOf(context, item) }
            else paint(context, item.font, item.bold, item.size, item.color, forPdf)
            canvas.drawText(item.text, 0f, -paint.fontMetrics.ascent, paint)
        }
        canvas.restore()
    }

    private val screenPaints = WeakHashMap<TextItem, TextPaint>()

    private fun paintOf(context: Context, item: TextItem) = paint(context, item.font, item.bold, item.size, item.color)

    private fun layoutOf(context: Context, item: TextItem) =
        layout(context, item.text, item.font, item.bold, item.size, item.color, item.boxWidth)
}
