package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.gabi.gabnote.tools.PageTemplate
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
 * El fondo de cada hoja (su página del PDF original y la plantilla) se compone en una imagen de
 * [DPI] puntos por pulgada. PdfDocument solo sabe dibujar con Canvas: no puede copiar páginas de
 * otro PDF, así que el texto original sale como imagen (se ve y se imprime nítido, pero ya no se
 * puede seleccionar). Desde la Etapa 43b, la tinta, el resaltador y las fotos van encima, directo
 * en la página: la tinta queda vectorial (nítida con cualquier zoom).
 *
 * Los textos de GabNote (Etapa 22) van encima de esa imagen como texto de verdad (se pueden
 * seleccionar y buscar), y las cintas encima de todo, como en pantalla. Desde la Etapa 43a, lo
 * reconocido de la letra a mano va debajo de la imagen ([PdfTextLayer]): no se ve, pero se busca.
 *
 * Se llama fuera del hilo principal. No toca el PDF original: solo lo lee.
 */
class PdfExporter(private val context: Context) {

    /** Una hoja para exportar. [pdfPage]: su página del PDF original, o null (hoja en blanco). */
    class Page(
        val items: List<PageItem>,
        val template: PageTemplate,
        val pdfPage: Int?,
        /** Etapa 26: imagen de su plantilla propia (en filesDir/templates), o null. */
        val templateFile: String? = null,
        /** Etapa 27: alto de la hoja (la hoja continua sale partida en páginas del tamaño normal). */
        val heightPt: Float = PageSize.HEIGHT,
        /** Etapa 28: uid de la hoja (destino de los enlaces a ella) y sus enlaces. */
        val uid: String? = null,
        val links: List<com.gabi.gabnote.data.entity.LinkEntity> = emptyList(),
        /** Etapa 29a: capas de la hoja (de abajo arriba) y la capa de cada elemento. Las ocultas no salen. */
        val layers: List<LayerInfo> = emptyList(),
        val itemLayers: Map<Long, Long?> = emptyMap(),
        /**
         * Etapa 43a: lo reconocido de la letra a mano (si la hoja está leída y no cambió desde
         * entonces). Va como texto invisible para poder buscar en el PDF.
         */
        val textLines: List<PdfTextLayer.Line> = emptyList(),
    )

    /** Qué parte de qué hoja quedó en cada página del PDF (para ubicar los enlaces). */
    private class Placed(val page: Page, val region: RectF, val width: Float, val height: Float)

    private val placed = ArrayList<Placed>()

    private val templates = TemplateRenderer()
    private val raster = PageRaster(context, imageMaxSide = 2048)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** [onPage] avisa cuántas hojas van listas. */
    fun export(pages: List<Page>, pdf: File?, includeTapes: Boolean, out: OutputStream, onPage: (Int) -> Unit) {
        val fd = pdf?.takeIf { it.exists() }?.let { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        val source = fd?.let { PdfRenderer(it) }
        val document = PdfDocument()
        placed.clear()
        try {
            pages.forEachIndexed { i, page ->
                exportPage(document, i, page, source, includeTapes)
                onPage(i + 1)
            }
            val links = pdfLinks()
            if (links.isEmpty()) {
                document.writeTo(out)
            } else {
                // Etapa 28: PdfDocument no sabe de enlaces; se agregan al archivo ya escrito.
                val temp = File.createTempFile("export", ".pdf", context.cacheDir)
                try {
                    temp.outputStream().use { document.writeTo(it) }
                    if (!PdfLinkWriter.addLinks(temp, links)) android.util.Log.w("GabNote", "El PDF quedó sin enlaces")
                    temp.inputStream().use { it.copyTo(out) }
                } finally {
                    temp.delete()
                }
            }
        } finally {
            document.close()
            source?.close()
            fd?.close()
        }
    }

    /**
     * Etapa 31: la hoja como imagen PNG, al doble de su resolución (3840 px de ancho en una hoja
     * normal). Igual que en pantalla: capa por capa (sin las ocultas), cada una con fotos,
     * resaltador, tinta, textos y cintas. En un cuaderno PDF sale la página del PDF, o la hoja
     * entera si hay anotaciones en el margen. Una hoja continua muy larga se achica para no pasar
     * de [MAX_PNG_PIXELS].
     */
    fun exportPng(page: Page, pdf: File?, includeTapes: Boolean, out: OutputStream, scale: Float = PNG_SCALE) {
        val bmp = renderPage(page, pdf, includeTapes, scale)
        try {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        } finally {
            bmp.recycle()
        }
    }

    /**
     * La hoja dibujada en un Bitmap a [scale] veces su tamaño (lo usan el PNG y, desde la Etapa 32,
     * el panel de material al lado). Quien la pide la recicla cuando ya no la usa.
     */
    fun renderPage(page: Page, pdf: File?, includeTapes: Boolean, scale: Float): Bitmap {
        val fd = pdf?.takeIf { it.exists() && page.pdfPage != null }?.let { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        val source = fd?.let { PdfRenderer(it) }
        try {
            val pdfIndex = page.pdfPage?.takeIf { source != null && it in 0 until source.pageCount }
            val items = if (includeTapes) page.items else page.items.filter { it !is TapeItem }
            val region = RectF(0f, 0f, PageSize.WIDTH, maxOf(page.heightPt, PageSize.HEIGHT))
            val pdfRect = RectF()
            var pdfW = 0f
            if (pdfIndex != null) {
                val p = source!!.openPage(pdfIndex)
                pdfW = p.width.toFloat()
                val pdfH = p.height.toFloat()
                p.close()
                PdfBackground.fitInSheet(pdfW, pdfH, pdfRect)
                region.set(0f, 0f, PageSize.WIDTH, PageSize.HEIGHT)
                if (items.all { inside(it, pdfRect) }) region.set(pdfRect)
            }
            var s = scale
            val pixels = region.width() * s * region.height() * s
            if (pixels > MAX_PNG_PIXELS) s *= kotlin.math.sqrt(MAX_PNG_PIXELS / pixels)
            val bw = (region.width() * s).roundToInt().coerceAtLeast(1)
            val bh = (region.height() * s).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(Color.WHITE)
                val m = Matrix().apply {
                    setTranslate(-region.left, -region.top)
                    postScale(bw / region.width(), bh / region.height())
                }
                if (pdfIndex != null) {
                    val t = Matrix().apply {
                        setScale(pdfRect.width() / pdfW, pdfRect.width() / pdfW)
                        postTranslate(pdfRect.left, pdfRect.top)
                        postConcat(m)
                    }
                    source!!.openPage(pdfIndex).use { it.render(bmp, null, t, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                }
                val canvas = Canvas(bmp)
                templates.draw(canvas, page.template, m, bw, bh, page.heightPt)
                if (page.templateFile != null && pdfIndex == null) {
                    com.gabi.gabnote.data.media.TemplateFiles.load(context, page.templateFile, maxSide = maxOf(bw, bh))?.let {
                        templates.drawImage(canvas, it, m, page.heightPt)
                        it.recycle()
                    }
                }
                val layers = page.layers.ifEmpty { listOf(LayerInfo.DEFAULT_PRINCIPAL) }
                for (group in LayerInfo.visibleGroups(items, layers) { page.itemLayers[it.id] }) {
                    raster.drawItems(canvas, group, m, overPdf = pdfIndex != null)
                }
                return bmp
            } catch (e: Throwable) {
                bmp.recycle()
                throw e
            }
        } finally {
            source?.close()
            fd?.close()
        }
    }

    private fun exportPage(document: PdfDocument, index: Int, page: Page, source: PdfRenderer?, includeTapes: Boolean) {
        if (page.pdfPage == null && page.heightPt > PageSize.HEIGHT + 1f) {
            // Etapa 27: la hoja continua, en tramos del alto normal (cada uno, una página del PDF).
            val n = kotlin.math.ceil(page.heightPt / PageSize.HEIGHT).toInt()
            for (k in 0 until n) {
                exportRegion(document, page, null, includeTapes, RectF(0f, k * PageSize.HEIGHT, PageSize.WIDTH, (k + 1) * PageSize.HEIGHT))
            }
        } else {
            exportRegion(document, page, source, includeTapes, RectF(PageSize.rect))
        }
    }

    private fun exportRegion(document: PdfDocument, page: Page, source: PdfRenderer?, includeTapes: Boolean, segment: RectF) {
        val pdfIndex = page.pdfPage?.takeIf { source != null && it in 0 until source.pageCount }
        val items = if (includeTapes) page.items else page.items.filter { it !is TapeItem }

        // Qué parte de la hoja va al PDF y de qué tamaño (en puntos, 1/72").
        val region = RectF(segment)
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
            templates.draw(canvas, page.template, m, bw, bh, page.heightPt)
            if (page.templateFile != null && pdfIndex == null) {
                com.gabi.gabnote.data.media.TemplateFiles.load(context, page.templateFile, maxSide = maxOf(bw, bh))?.let {
                    templates.drawImage(canvas, it, m, page.heightPt)
                    it.recycle()
                }
            }
            // Etapa 43b: en la imagen solo queda el fondo (página del PDF y plantilla). Todo lo demás
            // va directo a la página del PDF: la tinta como trazados (vectorial), encima del fondo.
            // Etapa 29a: capa por capa (las ocultas no salen).
            val groups = LayerInfo.visibleGroups(items, page.layers.ifEmpty { listOf(LayerInfo.DEFAULT_PRINCIPAL) }) { page.itemLayers[it.id] }
            val shown = groups.flatten()

            placed += Placed(page, RectF(region), ptsW.roundToInt().toFloat(), ptsH.roundToInt().toFloat())
            val info = PdfDocument.PageInfo.Builder(ptsW.roundToInt(), ptsH.roundToInt(), document.pages.size + 1).create()
            val out = document.startPage(info)
            // Hoja → puntos del PDF.
            val toPts = Matrix(m).apply { postScale(ptsW.roundToInt() / bw.toFloat(), ptsH.roundToInt() / bh.toFloat()) }
            // Etapa 43a: primero el texto reconocido; la imagen de la hoja (opaca: fondo blanco) lo tapa.
            drawTextLayer(out.canvas, page, region, shown, toPts)
            bmp.setHasAlpha(false)
            out.canvas.save()
            out.canvas.scale(ptsW.roundToInt() / bw.toFloat(), ptsH.roundToInt() / bh.toFloat())
            out.canvas.drawBitmap(bmp, 0f, 0f, bitmapPaint)
            out.canvas.restore()
            // Etapa 43b: fotos, resaltador y tinta de cada capa, en orden, sobre el fondo. Cada foto
            // se lee al tamaño en que se ve a DPI (como cuando iba dentro de la imagen de la hoja).
            // Solo lo que toca esta parte de la hoja (en la hoja continua, cada tramo lo suyo: si no,
            // cada página del PDF llevaría todos los trazos de la hoja), recortado a la página.
            val ptsPerUnit = ptsW.roundToInt() / region.width()
            val imageSide = { img: ImageItem -> (maxOf(img.w, img.h) * ptsPerUnit * DPI / 72f).roundToInt().coerceAtLeast(16) }
            out.canvas.save()
            out.canvas.clipRect(0f, 0f, ptsW.roundToInt().toFloat(), ptsH.roundToInt().toFloat())
            for (group in groups) {
                val drawn = group.filter { it !is TextItem && it !is TapeItem && touches(it, region) }
                raster.drawItems(out.canvas, drawn, toPts, overPdf = pdfIndex != null, imageSide = imageSide)
            }
            out.canvas.restore()
            for (item in shown) if (item is TextItem) TextRender.draw(out.canvas, context, item, toPts, cached = false, forPdf = true)
            for (item in shown) if (item is TapeItem) {
                out.canvas.save()
                out.canvas.concat(toPts)
                Tapes.draw(out.canvas, item, covered = true)
                out.canvas.restore()
            }
            document.finishPage(out)
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Etapa 43a: las líneas reconocidas de esta parte de la hoja, cada una en el lugar y del tamaño
     * de lo escrito. Se llama antes de dibujar la imagen de la hoja, que las tapa.
     */
    private fun drawTextLayer(canvas: Canvas, page: Page, region: RectF, shown: List<PageItem>, toPts: Matrix) {
        if (page.textLines.isEmpty()) return
        val shownIds = shown.mapTo(HashSet()) { it.id }
        val hiddenInk = page.items.filterIsInstance<InkItem>().filter { it.id !in shownIds }
            .mapNotNull { it.bounds?.let { b -> floatArrayOf(b.xMin, b.yMin, b.xMax, b.yMax) } }
        val textBoxes = page.items.filterIsInstance<TextItem>().map { t ->
            val r = t.boundsRect()
            PdfTextLayer.Line(t.text, r.left, r.top, r.right, r.bottom)
        }
        val lines = PdfTextLayer.linesIn(
            page.textLines, floatArrayOf(region.left, region.top, region.right, region.bottom), textBoxes, hiddenInk,
        )
        val box = RectF()
        for (line in lines) {
            box.set(line.left, line.top, line.right, line.bottom)
            toPts.mapRect(box)
            textPaint.textSize = 1f
            textPaint.textScaleX = 1f
            val (size, scaleX) = PdfTextLayer.fit(textPaint.measureText(line.text), box.width(), box.height())
            textPaint.textSize = size
            textPaint.textScaleX = scaleX
            val fm = textPaint.fontMetrics
            canvas.drawText(line.text, box.left, box.centerY() - (fm.ascent + fm.descent) / 2, textPaint)
        }
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        typeface = android.graphics.Typeface.DEFAULT
    }

    /**
     * Los enlaces de cada página del PDF, en puntos (origen abajo a la izquierda). Un enlace va en
     * la página donde cae su centro (en la hoja continua, el tramo que lo tiene). Los enlaces a una
     * hoja apuntan a la primera página del PDF de esa hoja; los que llevan a otro cuaderno, o a una
     * hoja que no se exportó, no van.
     */
    private fun pdfLinks(): List<PdfLinkWriter.Link> {
        val out = ArrayList<PdfLinkWriter.Link>()
        placed.forEachIndexed { index, p ->
            val kx = p.width / p.region.width()
            val ky = p.height / p.region.height()
            for (l in p.page.links) {
                val cx = (l.left + l.right) / 2
                val cy = (l.top + l.bottom) / 2
                if (!p.region.contains(cx, cy)) continue
                val rect = RectF(
                    ((l.left - p.region.left) * kx).coerceIn(0f, p.width),
                    (p.height - (l.top - p.region.top) * ky).coerceIn(0f, p.height),
                    ((l.right - p.region.left) * kx).coerceIn(0f, p.width),
                    (p.height - (l.bottom - p.region.top) * ky).coerceIn(0f, p.height),
                )
                // En PdfLinkWriter, rect.top es el borde de arriba (y mayor) y rect.bottom el de abajo.
                when (l.type) {
                    com.gabi.gabnote.data.entity.LinkType.URL -> out += PdfLinkWriter.Link.Uri(index, rect, l.target)
                    com.gabi.gabnote.data.entity.LinkType.PAGE -> {
                        val target = placed.indexOfFirst { it.page.uid == l.target }
                        if (target >= 0) out += PdfLinkWriter.Link.GoTo(index, rect, target, placed[target].height)
                    }
                    com.gabi.gabnote.data.entity.LinkType.NOTEBOOK -> Unit
                }
            }
        }
        return out
    }

    /** Etapa 43b: el elemento toca (con 2 unidades de margen) esa parte de la hoja. Sin caja: sí. */
    private fun touches(item: PageItem, rect: RectF): Boolean {
        val b = item.boundsRect() ?: return true
        return b.right >= rect.left - 2 && b.left <= rect.right + 2 && b.bottom >= rect.top - 2 && b.top <= rect.bottom + 2
    }

    /** El elemento cae entero (con 2 unidades de margen) dentro de la página del PDF. */
    private fun inside(item: PageItem, rect: RectF): Boolean {
        val b = item.boundsRect() ?: return true
        return b.left >= rect.left - 2 && b.top >= rect.top - 2 && b.right <= rect.right + 2 && b.bottom <= rect.bottom + 2
    }

    companion object {
        /** Resolución de cada hoja exportada: nítida al imprimir y al hacer zoom. */
        const val DPI = 200f

        /** Etapa 31: el PNG sale al doble de la resolución de la hoja. */
        const val PNG_SCALE = 2f

        /** Tope del PNG: 32 millones de píxeles (unos 128 MB mientras se arma). */
        const val MAX_PNG_PIXELS = 32_000_000f

        /** Ancho de una hoja en blanco exportada: A4 (595 pt), con la proporción de la hoja. */
        const val A4_WIDTH_PT = 595f
    }
}
