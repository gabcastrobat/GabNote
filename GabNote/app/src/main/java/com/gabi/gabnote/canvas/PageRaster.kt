package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.tools.TextFonts
import com.gabi.gabnote.tools.Textures

/**
 * Dibuja los elementos de una hoja en un Canvas de software, fuera de la pantalla, en el mismo
 * orden de capas que el lienzo. Lo usan el PDF exportado (Etapa 15) y las miniaturas (Etapa 20a).
 *
 * Se llama fuera del hilo principal, siempre desde el mismo hilo para una misma instancia.
 * Las fuentes ([TextFonts]) tienen que estar cargadas antes desde el hilo principal.
 *
 * @param imageMaxSide lado mayor con el que se leen fotos y stickers (chico en las miniaturas).
 */
class PageRaster(private val context: Context, private val imageMaxSide: Int) {

    private val renderer = CanvasStrokeRenderer.create(Textures.store)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val srcRect = Rect()
    private val dstRect = RectF()

    /**
     * Mismo orden que en pantalla: fotos → resaltador → tinta → textos → cintas (tapando lo que
     * cubren). [m] lleva de la hoja al Canvas.
     *
     * @return false si faltó alguna foto o sticker (todavía no bajó a este dispositivo).
     */
    fun drawItems(canvas: Canvas, items: List<PageItem>, m: Matrix, overPdf: Boolean): Boolean {
        var complete = true
        for (item in items) if (item is ImageItem) complete = drawImage(canvas, item, m) && complete
        val highlight = items.filter { it is InkItem && it.pen.isHighlighter }
        if (highlight.isNotEmpty()) {
            if (overPdf) canvas.saveLayer(null, HighlighterBlend.paint)
            for (item in highlight) drawStroke(canvas, item as InkItem, m)
            if (overPdf) canvas.restore()
        }
        for (item in items) if (item is InkItem && !item.pen.isHighlighter) drawStroke(canvas, item, m)
        for (item in items) if (item is TextItem) drawText(canvas, item, m)
        for (item in items) if (item is TapeItem) {
            canvas.save()
            canvas.concat(m)
            Tapes.draw(canvas, item, covered = true)
            canvas.restore()
        }
        return complete
    }

    private fun drawStroke(canvas: Canvas, item: InkItem, m: Matrix) {
        canvas.save()
        canvas.concat(m)
        renderer.draw(canvas, item.stroke, m)
        canvas.restore()
    }

    private fun drawImage(canvas: Canvas, item: ImageItem, m: Matrix): Boolean {
        val bmp = MediaFiles.load(context, item.file, maxSide = imageMaxSide) ?: return false
        canvas.save()
        canvas.concat(m)
        canvas.translate(item.cx, item.cy)
        canvas.rotate(item.rotation)
        dstRect.set(-item.w / 2, -item.h / 2, item.w / 2, item.h / 2)
        srcRect.set(
            (item.crop.left * bmp.width).toInt(),
            (item.crop.top * bmp.height).toInt(),
            (item.crop.right * bmp.width).toInt(),
            (item.crop.bottom * bmp.height).toInt(),
        )
        canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
        canvas.restore()
        bmp.recycle()
        return true
    }

    private fun drawText(canvas: Canvas, item: TextItem, m: Matrix) {
        textPaint.typeface = TextFonts.typeface(context, item.font)
        textPaint.textSize = item.size
        textPaint.color = item.color
        canvas.save()
        canvas.concat(m)
        canvas.translate(item.cx, item.cy)
        canvas.rotate(item.rotation)
        val fm = textPaint.fontMetrics
        canvas.drawText(item.text, -item.w / 2, -item.h / 2 - fm.ascent, textPaint)
        canvas.restore()
    }
}
