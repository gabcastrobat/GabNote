package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.view.View
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.gabi.gabnote.tools.Colors
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.TextFonts
import com.gabi.gabnote.tools.Textures

/**
 * Dibuja la hoja por capas, de abajo arriba:
 * página del PDF (cuadernos PDF) → formato → fotos y stickers → resaltador → tinta → cintas → recuadro y ventana de la lupa.
 * Así se puede escribir sobre una foto, el resaltador queda bajo la tinta y la cinta tapa todo.
 * Solo se redibuja cuando cambia algo.
 *
 * Caché (etapa 36): la hoja se graba en un [RenderNode] y se vuelve a grabar solo cuando cambia
 * algo de ella ([invalidate]) o la matriz. Mover el círculo del borrador o la lupa
 * ([invalidateDecorations]) reusa lo grabado, y un trazo de tinta nuevo que queda encima de todo
 * ([appendInk]) se dibuja aparte sin volver a grabar la hoja entera.
 */
class CommittedStrokesView(context: Context, private val viewport: Viewport) : View(context) {

    private val renderer = CanvasStrokeRenderer.create(Textures.store)
    private val templateRenderer = TemplateRenderer()
    private val media = MediaCache(context).also { it.onLoaded = { invalidate() } }

    /**
     * Hoja oscura (solo pantalla): papel carbón, plantillas con líneas suaves y la tinta oscura se
     * ve clara. En las páginas de un PDF no se aplica (el PDF sigue blanco y la tinta, normal).
     */
    var darkPaper: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            darkStrokes.clear()
            darkTexts.clear()
            invalidate()
        }

    /** La hoja actual se ve oscura (no en una página de PDF). */
    val isDark: Boolean get() = darkPaper && pdfPage == null

    /** Copias de los trazos con el color de pantalla de la hoja oscura (reusan la malla). */
    private val darkStrokes = java.util.WeakHashMap<InkItem, androidx.ink.strokes.Stroke>()
    private val darkTexts = java.util.WeakHashMap<TextItem, TextItem>()

    private fun displayStroke(item: InkItem): androidx.ink.strokes.Stroke {
        if (!isDark) return item.stroke
        return darkStrokes.getOrPut(item) {
            val brush = item.stroke.brush
            val shown = Colors.onDarkPaper(brush.colorIntArgb)
            if (shown == brush.colorIntArgb) item.stroke
            else runCatching { item.stroke.copy(brush.copyWithColorIntArgb(shown)) }.getOrDefault(item.stroke)
        }
    }

    private fun displayText(item: TextItem): TextItem {
        if (!isDark) return item
        return darkTexts.getOrPut(item) {
            val shown = Colors.onDarkPaper(item.color)
            if (shown == item.color) item
            else TextItem(
                item.id, item.z, item.text, item.font, shown, item.cx, item.cy, item.size, item.rotation,
                item.w, item.h, item.boxWidth, item.bold,
            )
        }
    }

    var template: PageTemplate = PageTemplate.BLANK
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Etapa 29a: capas de la hoja, de abajo arriba (las ocultas no se dibujan). */
    var layers: List<LayerInfo> = listOf(LayerInfo.DEFAULT_PRINCIPAL)
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /**
     * Etapa 30b: lo que suena. Los trazos de esa grabación que todavía no suenan se ven tenues y
     * los que acaban de sonar, con un resaltado amarillo. Solo se redibuja cuando algún trazo
     * cambia de estado (no a cada avance del reproductor).
     */
    var audio: AudioPlayback? = null
        set(value) {
            val before = audioState(field)
            field = value
            if (audioState(value) != before) invalidate()
        }

    /** Cuántos trazos de la grabación ya sonaron y cuántos dejaron de estar resaltados. */
    private fun audioState(a: AudioPlayback?): Triple<String, Int, Int>? {
        val doc = document ?: return null
        if (a == null) return null
        var played = 0
        var done = 0
        for (s in doc.audioOf.values) if (s.uid == a.uid) {
            if (s.ms <= a.positionMs) played++
            if (s.ms <= a.positionMs - LIT_MS) done++
        }
        return Triple(a.uid, played, done)
    }

    /** 0 = normal, 1 = todavía no suena (tenue), 2 = acaba de sonar (resaltado). */
    private fun audioClass(doc: PageDocument, item: InkItem): Int {
        val a = audio ?: return 0
        val s = doc.audioOf[item.id] ?: return 0
        if (s.uid != a.uid) return 0
        return when {
            s.ms > a.positionMs -> 1
            s.ms > a.positionMs - LIT_MS -> 2
            else -> 0
        }
    }

    private val audioHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFD54F }
    private val haloRect = RectF()

    /** Etapa 28: enlaces de la hoja (zona con subrayado suave y 🔗). */
    var links: List<com.gabi.gabnote.data.entity.LinkEntity> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val linkLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x993F51B5.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4f
    }
    private val linkIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; textAlign = Paint.Align.LEFT }

    private fun drawLinks(canvas: Canvas, matrix: Matrix) {
        if (links.isEmpty()) return
        canvas.save()
        canvas.concat(matrix)
        for (l in links) {
            canvas.drawLine(l.left, l.bottom + 6f, l.right, l.bottom + 6f, linkLine)
            canvas.drawText("🔗", l.right + 4f, l.top + 30f, linkIcon)
        }
        canvas.restore()
    }

    /** Etapa 27: alto de la hoja (la hoja continua crece). */
    var pageHeight: Float = PageSize.HEIGHT
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Etapa 26: imagen de la plantilla propia de la hoja (encima del papel, debajo de todo lo demás). */
    var templateImage: android.graphics.Bitmap? = null
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }

    var document: PageDocument? = null
        set(value) {
            field = value
            invalidate()
        }

    /** El PDF del cuaderno no está en este dispositivo y está bajando (Etapa 17). */
    var pdfDownloading = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** PDF del cuaderno (si es un cuaderno PDF): sus páginas van de fondo, bajo todo lo demás. */
    var pdf: PdfBackground? = null
        set(value) {
            if (field === value) return
            field?.onUpdate = null
            field = value
            value?.onUpdate = { invalidate() }
            requestPdfPages()
            invalidate()
        }

    /** Página del PDF de la hoja actual (null en hojas normales) y las de sus vecinas. */
    private var pdfPage: Int? = null
    private var pdfNeighbours: List<Int> = emptyList()

    fun setPdfPage(page: Int?, neighbours: List<Int>) {
        if (page == pdfPage && neighbours == pdfNeighbours) return
        pdfPage = page
        pdfNeighbours = neighbours
        requestPdfPages()
        invalidate()
    }

    /** Pide la página actual y las vecinas con el ancho de la hoja en zoom de ajuste (= la vista). */
    private fun requestPdfPages() {
        val doc = pdf ?: return
        val page = pdfPage
        if (page == null) {
            // Hoja en blanco agregada al final: igual se deja lista la página de al lado.
            if (pdfNeighbours.isNotEmpty()) doc.show(pdfNeighbours.first(), pdfNeighbours.drop(1), width)
            return
        }
        doc.show(page, pdfNeighbours, width)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        requestPdfPages()
    }

    private val pdfRect = RectF()
    private val pdfDst = RectF()

    /**
     * Fondo PDF con la matriz [matrix]: la página entera y, si [sharp] y hay zoom, encima la
     * zona visible dibujada a la resolución de la pantalla. No es un elemento de la hoja: no se
     * borra ni se selecciona.
     */
    private fun drawPdf(canvas: Canvas, matrix: Matrix, sharp: Boolean) {
        val index = pdfPage ?: return
        val doc = pdf
        if (doc == null) {
            if (pdfDownloading) drawPdfPlaceholder(canvas, matrix)
            return
        }
        if (!doc.pageRect(index, pdfRect)) return
        pdfDst.set(pdfRect)
        matrix.mapRect(pdfDst)
        doc.base(index)?.let { canvas.drawBitmap(it, null, pdfDst, bitmapPaint) }
        if (!sharp) return
        // La base tiene la resolución del zoom de ajuste; con más zoom hace falta la zona nítida.
        val baseWidth = width * pdfRect.width() / PageSize.WIDTH
        if (pdfDst.width() <= baseWidth * 1.1f) {
            doc.dropDetail()
            return
        }
        doc.detail(index, matrix, width, height)?.let { d ->
            pdfDst.set(d.pageRect)
            matrix.mapRect(pdfDst)
            canvas.drawBitmap(d.bitmap, null, pdfDst, bitmapPaint)
        }
    }

    /** Cintas destapadas en esta sesión (al reabrir la hoja vuelven a estar tapadas). */
    val revealedTapes = HashSet<Long>()

    /** Ids seleccionados que se están moviendo; se dibujan con [selectionTransform]. */
    private var movingIds: Set<Long> = emptySet()
    private val selectionTransform = Matrix()
    private val combined = Matrix()

    /** Vista previa de mover/escalar/rotar: [transform] en coordenadas de la hoja. */
    fun previewTransform(ids: Set<Long>, transform: Matrix?) {
        if (transform == null) {
            if (movingIds.isEmpty()) return
            movingIds = emptySet()
            selectionTransform.reset()
            invalidate()
            return
        }
        val sameIds = ids == movingIds
        movingIds = ids
        selectionTransform.set(transform)
        // Arreglo (lentitud al mover una selección): la hoja grabada ya no tiene lo que se mueve,
        // así que a cada cuadro solo se dibuja la selección encima. Antes se volvía a grabar la
        // hoja ENTERA en cada movimiento del lápiz o del dedo.
        if (sameIds) super.invalidate() else invalidate()
    }

    /** Lupa (la fija [NoteCanvasView]); si está activa se dibuja su recuadro y su ventana. */
    var magnifier: Magnifier? = null

    private val density = resources.displayMetrics.density
    private val sourceRect = RectF()
    private val lensBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = 0xFF3F51B5.toInt()
    }
    private val lensSource = Paint(lensBorder).apply {
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }
    private val lensShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33000000
        setShadowLayer(12f * density, 0f, 3f * density, 0x55000000)
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val placeholder = Paint().apply { color = 0xFFEDEFF3.toInt() }
    private val placeholderText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8A90A0.toInt()
        textAlign = Paint.Align.CENTER
        textSize = PageSize.WIDTH / 30f
    }

    /** Hoja de PDF cuyo archivo todavía baja: gris con un aviso, en lugar de la página. */
    private fun drawPdfPlaceholder(canvas: Canvas, matrix: Matrix) {
        canvas.save()
        canvas.concat(matrix)
        canvas.drawRect(0f, 0f, PageSize.WIDTH, PageSize.HEIGHT, placeholder)
        canvas.drawText("Descargando PDF… (necesita WiFi)", PageSize.WIDTH / 2, PageSize.HEIGHT / 2, placeholderText)
        canvas.restore()
    }
    private val srcRect = Rect()
    private val dstRect = RectF()

    private var eraserX = 0f
    private var eraserY = 0f
    private var eraserRadius = 0f
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(160, 90, 90, 90)
    }

    /** Muestra el círculo del borrador en coordenadas de pantalla; radio 0 lo oculta. */
    fun showEraser(x: Float, y: Float, radius: Float) {
        eraserX = x
        eraserY = y
        eraserRadius = radius
        invalidateDecorations()
    }

    /**
     * Durante un gesto de zoom o desplazamiento la capa se "congela": se dibuja una vez con la
     * matriz del comienzo y el gesto solo la mueve y escala como imagen (rápido en el Helio G88).
     * Al soltar se descongela y se redibuja nítida con la matriz final.
     */
    private var frozen: Matrix? = null

    fun freeze() {
        frozen = Matrix(viewport.pageToScreen)
    }

    fun unfreeze() {
        frozen = null
        invalidate()
    }

    private val pageScreenRect = RectF()
    private val paperPaint = Paint().apply { color = Color.WHITE }

    // ---- Caché de la hoja (etapa 36) ----------------------------------------------------------

    private val contentNode = RenderNode("gabnote-page")
    private var contentDirty = true
    private val recordedMatrix = Matrix()

    /** Trazos nuevos que van encima de lo grabado, hasta la próxima grabación. */
    private val appended = ArrayList<InkItem>()

    /** Algo de la hoja cambió: la próxima vez se vuelve a grabar entera. */
    override fun invalidate() {
        contentDirty = true
        super.invalidate()
    }

    override fun onDetachedFromWindow() {
        // Fuera de pantalla no hace falta guardar la hoja grabada.
        contentNode.discardDisplayList()
        contentDirty = true
        appended.clear()
        super.onDetachedFromWindow()
    }

    /** Solo cambió lo que va encima (círculo del borrador, lupa): la hoja grabada sirve igual. */
    fun invalidateDecorations() {
        super.invalidate()
    }

    /**
     * Un trazo de tinta recién terminado. Si queda encima de todo lo que toca (no lo tapan cintas,
     * textos ni capas de más arriba), se dibuja sobre lo grabado sin volver a grabar la hoja.
     * Devuelve false si hace falta grabar todo (y ya lo pidió).
     */
    fun appendInk(item: InkItem): Boolean {
        val doc = document
        if (doc == null || !canAppend(doc, item)) {
            invalidate()
            return false
        }
        appended += item
        super.invalidate()
        return true
    }

    private fun canAppend(doc: PageDocument, item: InkItem): Boolean {
        if (contentDirty || frozen != null || audio != null || movingIds.isNotEmpty()) return false
        if (item.pen.isHighlighter || appended.size >= MAX_APPENDED) return false
        val b = item.bounds ?: return false
        val visible = layers.filter { it.visible }
        val known = layers.mapTo(HashSet()) { it.key }
        fun rank(i: PageItem): Int {
            val key = doc.layerKey(i).takeIf { it in known }
            return visible.indexOfFirst { it.key == key }
        }
        val mine = if (visible.isEmpty()) 0 else rank(item)
        if (mine < 0) return false
        val area = RectF(b.xMin - 2f, b.yMin - 2f, b.xMax + 2f, b.yMax + 2f)
        // Etapa 42: solo lo que está alrededor del trazo nuevo (antes, toda la hoja).
        for (other in doc.itemsNear(area.left, area.top, area.right, area.bottom)) {
            if (other.id == item.id) continue
            val r = if (visible.isEmpty()) 0 else rank(other)
            val above = r > mine || (r == mine && (other is TextItem || other is TapeItem || other.z > item.z))
            if (!above) continue
            val ob = other.boundsRect() ?: return false
            if (RectF.intersects(ob, area)) return false
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val base = frozen ?: viewport.pageToScreen
        if (frozen == null && canvas.isHardwareAccelerated && width > 0 && height > 0) {
            if (contentDirty || !contentNode.hasDisplayList() || recordedMatrix != base ||
                contentNode.width != width || contentNode.height != height
            ) {
                contentNode.setPosition(0, 0, width, height)
                val recording = contentNode.beginRecording(width, height)
                try {
                    drawContent(recording, base, skipMoving = true)
                } finally {
                    contentNode.endRecording()
                }
                recordedMatrix.set(base)
                contentDirty = false
                appended.clear()
            }
            canvas.drawRenderNode(contentNode)
            for (item in appended) drawStroke(canvas, item, base)
            // Lo que se está moviendo, encima, con la transformación de la vista previa.
            val doc = document
            if (doc != null && movingIds.isNotEmpty()) {
                combined.set(selectionTransform)
                combined.postConcat(base)
                drawPage(canvas, doc, base, preview = true, onlyMoving = true)
            }
        } else {
            // Durante un gesto (capa congelada) o al dibujar en un Bitmap (miniatura de etiqueta).
            drawContent(canvas, base)
        }
        val doc = document
        magnifier?.takeIf { it.active }?.let { drawMagnifier(canvas, it, doc) }
        if (eraserRadius > 0f) canvas.drawCircle(eraserX, eraserY, eraserRadius, eraserPaint)
    }

    /** El papel, el fondo, los elementos y los enlaces, con la matriz [base]. */
    private fun drawContent(canvas: Canvas, base: Matrix, skipMoving: Boolean = false) {
        // El papel: blanco (o carbón con la hoja oscura) dentro de la hoja; fuera queda el fondo del lienzo.
        pageScreenRect.set(0f, 0f, PageSize.WIDTH, pageHeight)
        base.mapRect(pageScreenRect)
        paperPaint.color = if (isDark) Colors.DARK_PAPER else Color.WHITE
        canvas.drawRect(pageScreenRect, paperPaint)
        drawPdf(canvas, base, sharp = frozen == null)
        templateRenderer.dark = isDark
        templateRenderer.draw(canvas, template, base, width, height, pageHeight)
        templateImage?.let { templateRenderer.drawImage(canvas, it, base, pageHeight) }
        val doc = document
        if (doc != null) {
            combined.set(selectionTransform)
            combined.postConcat(base)
            drawPage(canvas, doc, base, preview = true, skipMoving = skipMoving)
        }
        drawLinks(canvas, base)
    }

    /** Dibuja todas las capas de la hoja con la matriz [base] (pantalla o ventana de la lupa). */
    fun drawPage(
        canvas: Canvas, doc: PageDocument, base: Matrix, preview: Boolean = false,
        skipMoving: Boolean = false, onlyMoving: Boolean = false,
    ) {
        // Etapa 27: solo lo que está a la vista (en una hoja continua puede haber mucho más abajo).
        canvas.getClipBounds(clipScreen)
        visiblePage.set(clipScreen)
        base.invert(baseInverse)
        baseInverse.mapRect(visiblePage)
        visiblePage.inset(-CULL_MARGIN, -CULL_MARGIN)
        val visibleItems = when {
            onlyMoving -> doc.items.filter { it.id in movingIds }
            skipMoving && movingIds.isNotEmpty() -> doc.items.filter { it.id !in movingIds && isVisible(it) }
            else -> doc.items.filter { (preview && it.id in movingIds) || isVisible(it) }
        }
        // Etapa 29a: capa por capa, de abajo arriba; dentro de cada una, el orden de siempre.
        for (group in LayerInfo.visibleGroups(visibleItems, layers) { doc.layerKey(it) }) drawGroup(canvas, doc, group, base, preview)
    }

    private fun drawGroup(canvas: Canvas, doc: PageDocument, items: List<PageItem>, base: Matrix, preview: Boolean) {
        fun matrixOf(item: PageItem) = if (preview && item.id in movingIds) combined else base
        for (item in items) if (item is ImageItem) drawImage(canvas, item, matrixOf(item))
        // Etapa 30b: lo que acaba de sonar, con un resaltado debajo.
        if (audio != null) for (item in items) if (item is InkItem && audioClass(doc, item) == 2) drawHalo(canvas, item, matrixOf(item))
        // Sobre una página PDF el resaltador se mezcla "multiplicando": tiñe el papel pero el
        // texto impreso de abajo queda negro y nítido, como un resaltador de verdad.
        val multiply = pdf != null && pdfPage != null && items.any { it is InkItem && it.pen.isHighlighter }
        if (multiply) canvas.saveLayer(null, HighlighterBlend.paint)
        drawInks(canvas, doc, items.filter { it is InkItem && it.pen.isHighlighter }, ::matrixOf)
        if (multiply) canvas.restore()
        drawInks(canvas, doc, items.filter { it is InkItem && !it.pen.isHighlighter }, ::matrixOf)
        for (item in items) if (item is TextItem) drawText(canvas, item, matrixOf(item))
        for (item in items) if (item is TapeItem) {
            canvas.save()
            canvas.concat(matrixOf(item))
            Tapes.draw(canvas, item, covered = item.id !in revealedTapes)
            canvas.restore()
        }
    }

    /** Trazos en orden; con audio, los que todavía no suenan van juntos en una capa tenue. */
    private fun drawInks(canvas: Canvas, doc: PageDocument, inks: List<PageItem>, matrixOf: (PageItem) -> Matrix) {
        if (audio == null) {
            for (item in inks) drawStroke(canvas, item as InkItem, matrixOf(item))
            return
        }
        val (later, now) = inks.partition { audioClass(doc, it as InkItem) == 1 }
        for (item in now) drawStroke(canvas, item as InkItem, matrixOf(item))
        if (later.isEmpty()) return
        canvas.saveLayerAlpha(null, FADED_ALPHA)
        for (item in later) drawStroke(canvas, item as InkItem, matrixOf(item))
        canvas.restore()
    }

    private fun drawHalo(canvas: Canvas, item: InkItem, matrix: Matrix) {
        val b = item.bounds ?: return
        haloRect.set(b.xMin - HALO_PAD, b.yMin - HALO_PAD, b.xMax + HALO_PAD, b.yMax + HALO_PAD)
        canvas.save()
        canvas.concat(matrix)
        canvas.drawRoundRect(haloRect, HALO_PAD, HALO_PAD, audioHalo)
        canvas.restore()
    }

    private val clipScreen = Rect()
    private val visiblePage = RectF()
    private val baseInverse = Matrix()

    private fun isVisible(item: PageItem): Boolean = when (item) {
        is InkItem -> item.bounds?.let {
            it.xMax >= visiblePage.left && it.xMin <= visiblePage.right && it.yMax >= visiblePage.top && it.yMin <= visiblePage.bottom
        } ?: false
        else -> item.boundsRect()?.let { RectF.intersects(it, visiblePage) } ?: true
    }

    private fun drawImage(canvas: Canvas, item: ImageItem, matrix: Matrix) {
        canvas.save()
        canvas.concat(matrix)
        canvas.translate(item.cx, item.cy)
        canvas.rotate(item.rotation)
        dstRect.set(-item.w / 2, -item.h / 2, item.w / 2, item.h / 2)
        val bmp = media.get(item.file)
        if (bmp == null) {
            // Mientras carga: un recuadro gris (los stickers, nada).
            if (!item.sticker || media.isDownloading(item.file)) canvas.drawRect(dstRect, placeholder)
        } else {
            srcRect.set(
                (item.crop.left * bmp.width).toInt(),
                (item.crop.top * bmp.height).toInt(),
                (item.crop.right * bmp.width).toInt(),
                (item.crop.bottom * bmp.height).toInt(),
            )
            canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
        }
        canvas.restore()
    }

    /**
     * CanvasStrokeRenderer.draw NO aplica la matriz al lienzo (solo la usa para la calidad del
     * borde): hay que aplicarla aquí. Con la hoja sin zoom la matriz es la identidad y no se
     * notaba; en la lupa (2x–4x) los trazos salían en su tamaño y lugar normales.
     */
    private fun drawStroke(canvas: Canvas, item: InkItem, matrix: Matrix) {
        canvas.save()
        canvas.concat(matrix)
        renderer.draw(canvas, displayStroke(item), matrix)
        canvas.restore()
    }

    private fun drawText(canvas: Canvas, item: TextItem, matrix: Matrix) {
        // Etapa 22: el cuadro que se está editando lo dibuja su EditText.
        if (item.id == hiddenTextId) return
        TextRender.draw(canvas, context, displayText(item), matrix, cached = true)
    }

    /** Cuadro de texto que se está editando (no se dibuja aquí), o -1. */
    var hiddenTextId: Long = -1
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Recuadro de la zona ampliada y la ventana con la hoja a mayor tamaño. */
    private fun drawMagnifier(canvas: Canvas, lens: Magnifier, doc: PageDocument?) {
        lens.source(sourceRect)
        viewport.pageToScreen.mapRect(sourceRect)
        canvas.drawRect(sourceRect, lensSource)

        val w = lens.window
        val radius = 16f * density
        canvas.drawRoundRect(w, radius, radius, lensShadow)
        canvas.save()
        canvas.clipRect(w)
        canvas.drawColor(if (isDark) Colors.DARK_PAPER else Color.WHITE)
        drawPdf(canvas, lens.pageToWindow, sharp = false)
        templateRenderer.draw(canvas, template, lens.pageToWindow, width, height, pageHeight)
        templateImage?.let { templateRenderer.drawImage(canvas, it, lens.pageToWindow, pageHeight) }
        if (doc != null) drawPage(canvas, doc, lens.pageToWindow)
        canvas.restore()
        canvas.drawRoundRect(w, radius, radius, lensBorder)
    }

    private companion object {
        /** Margen (unidades de la hoja) para no cortar el borde de lo que asoma. */
        const val CULL_MARGIN = 40f

        /** Etapa 30b: un trazo queda resaltado 1.5 s después de sonar; los que faltan, al 25 %. */
        const val LIT_MS = 1_500L
        const val FADED_ALPHA = 64
        const val HALO_PAD = 10f

        /** Trazos encima de lo grabado antes de volver a grabar la hoja. */
        const val MAX_APPENDED = 64
    }
}
