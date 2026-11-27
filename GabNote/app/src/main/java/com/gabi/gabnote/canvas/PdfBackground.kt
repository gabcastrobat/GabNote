package com.gabi.gabnote.canvas

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fondo de las hojas de un cuaderno PDF. Dibuja las páginas con PdfRenderer en un solo hilo
 * propio (PdfRenderer no admite varios hilos), sin frenar la interfaz:
 *
 * - **Base:** la página entera con la resolución del zoom de ajuste. Solo se piden la actual y
 *   sus vecinas, y se guardan como mucho [MAX_PAGES] (caché LRU).
 * - **Detalle:** con zoom, la zona visible se vuelve a dibujar a la resolución de la pantalla,
 *   así el texto se lee nítido. Hay una sola a la vez (la de la última vista pedida).
 *
 * Todas las funciones públicas se llaman desde el hilo principal; [onUpdate] avisa ahí cuando
 * hay algo nuevo para dibujar.
 */
class PdfBackground(file: File) {

    var onUpdate: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "GabNote-PDF").apply { priority = Thread.NORM_PRIORITY - 1 } }

    // Solo en el hilo del PDF.
    private var fd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    /** Tamaño de cada página en puntos PDF (ancho, alto); se lee al abrir. */
    @Volatile private var sizes: FloatArray? = null

    // ---- Estado del hilo principal ---------------------------------------------------------

    private val bases = LinkedHashMap<Int, Bitmap>(8, 0.75f, true)

    /** Páginas que no se pudieron dibujar (dañadas): no se reintentan en bucle. */
    private val failed = HashSet<Int>()
    private var detail: Detail? = null

    /** Lo que falta dibujar; el hilo del PDF lo toma en orden de prioridad. */
    private var wantedPages: List<Int> = emptyList()
    private var baseWidth = 0
    private var wantedDetail: DetailRequest? = null
    private var draining = false
    private var closed = false

    /** Zona nítida ya dibujada: [pageRect] en coordenadas de la hoja. */
    class Detail(val page: Int, val bitmap: Bitmap, val pageRect: RectF, val key: FloatArray)

    private class DetailRequest(val page: Int, val pdfToBitmap: Matrix, val w: Int, val h: Int, val pageRect: RectF, val key: FloatArray)

    init {
        worker.execute {
            try {
                val f = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val r = PdfRenderer(f)
                fd = f
                renderer = r
                sizes = FloatArray(r.pageCount * 2).also { s ->
                    for (i in 0 until r.pageCount) {
                        r.openPage(i).use { p -> s[2 * i] = p.width.toFloat(); s[2 * i + 1] = p.height.toFloat() }
                    }
                }
            } catch (e: Exception) {
                Log.e("GabNote", "No se pudo abrir el PDF", e)
            }
            main.post { if (!closed) { onUpdate?.invoke(); drain() } }
        }
    }

    /**
     * Dónde va la página [index] dentro de la hoja: centrada y lo más grande posible, sin
     * deformarla. null si todavía no se leyó su tamaño.
     */
    fun pageRect(index: Int, out: RectF): Boolean {
        val s = sizes ?: return false
        if (index < 0 || 2 * index + 1 >= s.size) return false
        fitInSheet(s[2 * index], s[2 * index + 1], out)
        return true
    }

    /**
     * Página actual [current] y sus vecinas, con la página entera de [widthPx] píxeles de ancho
     * (la hoja en zoom de ajuste). Lo que quede lejos se suelta de la caché.
     */
    fun show(current: Int, neighbours: List<Int>, widthPx: Int) {
        if (closed || widthPx <= 0) return
        val wanted = listOf(current) + neighbours.filter { it != current && it >= 0 }
        if (wanted == wantedPages && widthPx == baseWidth) return
        if (widthPx != baseWidth) {
            // Cambió el ancho (rotación): todo se vuelve a dibujar.
            baseWidth = widthPx
            bases.clear()
        }
        wantedPages = wanted
        if (detail?.page != current) detail = null
        drain()
    }

    /** Página entera ya dibujada, o null si todavía no está. */
    fun base(index: Int): Bitmap? = bases[index]

    /**
     * Zona nítida para la vista [pageToScreen] de [viewW]×[viewH]. Devuelve la última que haya
     * de esta página (aunque sea de una vista anterior: se dibuja en su lugar de la hoja) y, si
     * no corresponde a esta vista, pide la nueva.
     */
    fun detail(index: Int, pageToScreen: Matrix, viewW: Int, viewH: Int): Detail? {
        val current = detail?.takeIf { it.page == index }
        if (closed) return current
        val key = FloatArray(9).also { pageToScreen.getValues(it) }
        if (current != null && sameKey(current.key, key)) return current
        if (wantedDetail?.let { it.page == index && sameKey(it.key, key) } == true) return current

        val s = sizes ?: return current
        val pr = RectF()
        if (!pageRect(index, pr)) return current
        val onScreen = RectF(pr).also { pageToScreen.mapRect(it) }
        val visible = RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
        if (!visible.intersect(onScreen)) return current
        val w = visible.width().roundToInt()
        val h = visible.height().roundToInt()
        if (w <= 0 || h <= 0) return current
        // Puntos PDF → píxeles del bitmap de la zona visible.
        val scale = onScreen.width() / s[2 * index]
        val m = Matrix().apply {
            setScale(scale, scale)
            postTranslate(onScreen.left - visible.left, onScreen.top - visible.top)
        }
        val screenToPage = Matrix().also { pageToScreen.invert(it) }
        val zoneInPage = RectF(visible).also { screenToPage.mapRect(it) }
        wantedDetail = DetailRequest(index, m, w, h, zoneInPage, key)
        drain()
        return current
    }

    /** Ya no hace falta la zona nítida (volvió al zoom de ajuste). */
    fun dropDetail() {
        wantedDetail = null
        detail = null
    }

    fun close() {
        if (closed) return
        closed = true
        bases.clear()
        detail = null
        wantedDetail = null
        worker.execute {
            runCatching { renderer?.close() }
            runCatching { fd?.close() }
            renderer = null
            fd = null
        }
        worker.shutdown()
    }

    // ---- Trabajo en el hilo del PDF ----------------------------------------------------------

    /** Toma lo siguiente más importante: la página actual, la zona nítida y luego las vecinas. */
    private fun drain() {
        if (draining || closed || sizes == null) return
        val pages = wantedPages
        val current = pages.firstOrNull()
        val job: (() -> Unit)? = when {
            current != null && bases[current] == null && current !in failed -> renderBaseJob(current)
            wantedDetail != null -> renderDetailJob(wantedDetail!!).also { wantedDetail = null }
            else -> pages.firstOrNull { bases[it] == null && it !in failed }?.let { renderBaseJob(it) }
        }
        if (job == null) return
        draining = true
        worker.execute(job)
    }

    private fun renderBaseJob(index: Int): () -> Unit {
        val width = baseWidth
        val s = sizes!!
        return {
            val pw = s[2 * index]
            val ph = s[2 * index + 1]
            val fit = min(PageSize.WIDTH / pw, PageSize.HEIGHT / ph)
            // Ancho de la página en la pantalla con zoom de ajuste.
            val bw = max(1, (width * (pw * fit / PageSize.WIDTH)).roundToInt())
            val bh = max(1, (bw * ph / pw).roundToInt())
            val bmp = render(index, bw, bh, Matrix().apply { setScale(bw / pw, bh / ph) })
            main.post {
                draining = false
                if (bmp == null) failed += index
                if (bmp != null && !closed && width == baseWidth && index in wantedPages) {
                    bases[index] = bmp
                    // Pocas páginas en memoria: se suelta la usada hace más tiempo.
                    while (bases.size > MAX_PAGES) {
                        val oldest = bases.keys.firstOrNull { it !in wantedPages } ?: break
                        bases.remove(oldest)
                    }
                    onUpdate?.invoke()
                }
                drain()
            }
        }
    }

    private fun renderDetailJob(req: DetailRequest): () -> Unit = {
        val bmp = render(req.page, req.w, req.h, req.pdfToBitmap)
        main.post {
            draining = false
            if (bmp != null && !closed && req.page == wantedPages.firstOrNull()) {
                detail = Detail(req.page, bmp, req.pageRect, req.key)
                onUpdate?.invoke()
            }
            drain()
        }
    }

    /** En el hilo del PDF. Fondo blanco: PdfRenderer deja transparente lo que no tiene dibujo. */
    private fun render(index: Int, w: Int, h: Int, transform: Matrix): Bitmap? {
        val r = renderer ?: return null
        return try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            r.openPage(index).use { it.render(bmp, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
            bmp
        } catch (e: Throwable) {
            // Página dañada o sin memoria: se queda en blanco, la app sigue.
            Log.e("GabNote", "No se pudo dibujar la página $index del PDF", e)
            null
        }
    }

    private fun sameKey(a: FloatArray, b: FloatArray): Boolean {
        for (i in 0 until 9) {
            // Traslación: medio píxel; escala: casi exacta.
            val tolerance = if (i == Matrix.MTRANS_X || i == Matrix.MTRANS_Y) 0.5f else 1e-4f
            if (abs(a[i] - b[i]) > tolerance) return false
        }
        return true
    }

    companion object {
        /** Páginas enteras en memoria (la actual, sus vecinas y una más). */
        const val MAX_PAGES = 4

        /**
         * Lugar de una página de [pw]×[ph] puntos dentro de la hoja: centrada y lo más grande
         * posible, sin deformarla. Lo usan la pantalla y la exportación.
         */
        fun fitInSheet(pw: Float, ph: Float, out: RectF) {
            val k = min(PageSize.WIDTH / pw, PageSize.HEIGHT / ph)
            val w = pw * k
            val h = ph * k
            out.set((PageSize.WIDTH - w) / 2, (PageSize.HEIGHT - h) / 2, (PageSize.WIDTH + w) / 2, (PageSize.HEIGHT + h) / 2)
        }
    }
}
