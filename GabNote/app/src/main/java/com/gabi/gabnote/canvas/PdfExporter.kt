package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.TextFonts
import com.gabi.gabnote.tools.Textures
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt

/** Pintura de la capa del resaltador sobre un PDF: "multiplicar" deja el texto impreso negro. */
object HighlighterBlend {
    val paint = Paint().apply { blendMode = BlendMode.MULTIPLY }
}

/**
 * Arma un PDF nuevo (android.graphics.pdf.PdfDocument) con cada hoja: su página original de
 * fondo, si tiene, y encima todas las anotaciones, en el mismo orden de capas que en pantalla.
 *
 * Cada hoja se compone en una imagen de [DPI] puntos por pulgada y esa imagen va a la página.
 * PdfDocument solo sabe dibujar con Canvas: no puede copiar páginas de otro PDF, así que el texto
 * original sale como imagen (se ve y se imprime nítido, pero ya no se puede seleccionar).
 *
 * Se llama fuera del hilo principal. No toca el PDF original: solo lo lee.
 */
class PdfExporter(private val context: Context) {

    /** Una hoja para exportar. [pdfPage]: su página del PDF original, o null (hoja en blanco). */
    class Page(val items: List<PageItem>, val template: PageTemplate, val pdfPage: Int?)

    private val renderer = CanvasStrokeRenderer.create(Textures.store)
    private val templates = TemplateRenderer()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val srcRect = Rect()
    private val dstRect = RectF()

    /** [onPage] avisa cuántas hojas van listas. */
    fun export(pages: List<Page>, pdf: File?, includeTapes: Boolean, out: OutputStream, onPage: (Int) -> Unit) {
        val fd = pdf?.takeIf { it.exists() }?.let { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        val source = fd?.let { PdfRenderer(it) }
        val document = PdfDocument()
        try {
            pages.forEachIndexed { i, page ->
                exportPage(document, i, page, source, includeTapes)
                onPage(i + 1)
            }
            document.writeTo(out)
        } finally {
            document.close()
            source?.close()
            fd?.close()
        }
    }

    private fun exportPage(document: PdfDocument, index: Int, page: Page, source: PdfRenderer?, includeTapes: Boolean) {
        val pdfIndex = page.pdfPage?.takeIf { source != null && it in 0 until source.pageCount }
        val items = if (includeTapes) page.items else page.items.filter { it !is TapeItem }

        // Qué parte de la hoja va al PDF y de qué tamaño (en puntos, 1/72").
        val region = RectF(PageSize.rect)
        val pdfRect = RectF()
        var ptsW = A4_WIDTH_PT
        var ptsH = A4_WIDTH_PT * PageSize.HEIGHT / PageSize.WIDTH
        var pdfW = 0f
        if (pdfIndex != null) {
            val p = source!!.openPage(pdfIndex)
            pdfW = p.width.toFloat()
            val pdfH = p.height.toFloat()
            p.close()
            PdfBackground.fitInSheet(pdfW, pdfH, pdfRect)
            val k = pdfW / pdfRect.width() // puntos por unidad de la hoja
            if (items.all { inside(it, pdfRect) }) {
                // Lo normal: la página con su tamaño original.
                region.set(pdfRect)
                ptsW = pdfW
                ptsH = pdfH
            } else {
                // Hay anotaciones en el margen blanco: se exporta la hoja entera para no perderlas.
                ptsW = PageSize.WIDTH * k
                ptsH = PageSize.HEIGHT * k
            }
        }

        val bw = (ptsW * DPI / 72f).roundToInt().coerceAtLeast(1)
        val bh = (ptsH * DPI / 72f).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        try {
            bmp.eraseColor(Color.WHITE)
            // Hoja → imagen.
            val m = Matrix().apply {
                setTranslate(-region.left, -region.top)
                postScale(bw / region.width(), bh / region.height())
            }
            if (pdfIndex != null) {
                // Puntos del PDF → hoja → imagen.
                val t = Matrix().apply {
                    setScale(pdfRect.width() / pdfW, pdfRect.width() / pdfW)
                    postTranslate(pdfRect.left, pdfRect.top)
                    postConcat(m)
                }
                source!!.openPage(pdfIndex).use { it.render(bmp, null, t, PdfRenderer.Page.RENDER_MODE_FOR_PRINT) }
            }
            val canvas = Canvas(bmp)
            templates.draw(canvas, page.template, m, bw, bh)
            drawItems(canvas, items, m, overPdf = pdfIndex != null)

            val info = PdfDocument.PageInfo.Builder(ptsW.roundToInt(), ptsH.roundToInt(), index + 1).create()
            val out = document.startPage(info)
            out.canvas.scale(ptsW.roundToInt() / bw.toFloat(), ptsH.roundToInt() / bh.toFloat())
            out.canvas.drawBitmap(bmp, 0f, 0f, bitmapPaint)
            document.finishPage(out)
        } finally {
            bmp.recycle()
        }
    }

    /** Mismo orden que en pantalla: fotos → resaltador → tinta → textos → cintas. */
    private fun drawItems(canvas: Canvas, items: List<PageItem>, m: Matrix, overPdf: Boolean) {
        for (item in items) if (item is ImageItem) drawImage(canvas, item, m)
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
            // Se exporta tapando lo que cubre.
            Tapes.draw(canvas, item, covered = true)
            canvas.restore()
        }
    }

    private fun drawStroke(canvas: Canvas, item: InkItem, m: Matrix) {
        canvas.save()
        canvas.concat(m)
        renderer.draw(canvas, item.stroke, m)
        canvas.restore()
    }

    private fun drawImage(canvas: Canvas, item: ImageItem, m: Matrix) {
        val bmp = MediaFiles.load(context, item.file, maxSide = 2048) ?: return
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

    /** El elemento cae entero (con 2 unidades de margen) dentro de la página del PDF. */
    private fun inside(item: PageItem, rect: RectF): Boolean {
        val b = item.boundsRect() ?: return true
        return b.left >= rect.left - 2 && b.top >= rect.top - 2 && b.right <= rect.right + 2 && b.bottom <= rect.bottom + 2
    }

    companion object {
        /** Resolución de cada hoja exportada: nítida al imprimir y al hacer zoom. */
        const val DPI = 200f

        /** Ancho de una hoja en blanco exportada: A4 (595 pt), con la proporción de la hoja. */
        const val A4_WIDTH_PT = 595f
    }
}
