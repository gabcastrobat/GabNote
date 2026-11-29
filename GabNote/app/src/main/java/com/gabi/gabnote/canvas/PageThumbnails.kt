package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.LruCache
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.media.PdfFiles
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.TextFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * Miniaturas de las hojas para el panel de hojas (Etapa 20a).
 *
 * Cada miniatura se guarda como archivo en cacheDir/page-thumbs con el nombre
 * `<id de la hoja>_<page.updatedAt>.webp`: si la hoja no cambió, se lee el archivo; si cambió,
 * el nombre ya no coincide y se vuelve a dibujar (y se borra la vieja). Es un dato que se puede
 * rehacer, por eso va en la caché de Android y no se sincroniza.
 *
 * - En memoria se guardan las últimas (LRU por bytes), para que volver a pasar sea instantáneo.
 * - Se dibujan de a una, en un hilo propio de baja prioridad, en el orden en que se pidieron
 *   (primero las que se ven). Si la celda sale de la pantalla antes, su pedido se cancela.
 * - Una miniatura a la que le faltó algo (una foto o el PDF que todavía no bajó) no se guarda
 *   en disco: se rehace la próxima vez.
 */
class PageThumbnails(context: Context, private val repository: NoteRepository) {

    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "page-thumbs")

    private class Entry(val updatedAt: Long, val bitmap: Bitmap, val complete: Boolean)

    private val memory = object : LruCache<Long, Entry>(MEMORY_BYTES) {
        override fun sizeOf(key: Long, value: Entry) = value.bitmap.byteCount
    }

    private val renderThread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "GabNote-Miniaturas").apply { priority = Thread.MIN_PRIORITY + 1 }
    }.asCoroutineDispatcher()

    /** Una hoja a la vez (lectura + dibujo), en orden de llegada. */
    private val oneAtATime = Mutex()

    // Solo en el hilo de las miniaturas.
    private val raster by lazy { PageRaster(app, imageMaxSide = 512) }
    private val templates by lazy { TemplateRenderer() }
    private var pdfName: String? = null
    private var pdfFd: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null

    @Volatile private var fontsReady = false

    /** La miniatura ya en memoria para esta versión de la hoja, o null. Rápido: se llama al componer. */
    fun cached(page: PageEntity): Bitmap? = memory.get(page.id)?.takeIf { it.updatedAt == page.updatedAt }?.bitmap

    /**
     * La miniatura de [page]: de memoria, del archivo o dibujada. [pdfFile] es la copia del PDF
     * del cuaderno (o null); [inMemory], los elementos si la hoja ya está abierta en el editor.
     * Se llama desde el hilo principal; null si no se pudo dibujar.
     */
    suspend fun get(page: PageEntity, pdfFile: String?, inMemory: List<PageItem>?): Bitmap? {
        memory.get(page.id)?.let { if (it.updatedAt == page.updatedAt && it.complete) return it.bitmap }
        if (!fontsReady) {
            // La caché de fuentes no es para varios hilos: se llena aquí, en el principal.
            TextFonts.fonts.indices.forEach { TextFonts.typeface(app, it) }
            fontsReady = true
        }
        val file = File(dir, fileName(page.id, page.updatedAt))
        withContext(Dispatchers.IO) { if (file.exists()) BitmapFactory.decodeFile(file.path) else null }?.let {
            memory.put(page.id, Entry(page.updatedAt, it, complete = true))
            return it
        }
        // Al pasar rápido por la lista, las celdas que ya salieron se cancelan antes de leer nada.
        delay(DEBOUNCE_MS)
        return oneAtATime.withLock {
            memory.get(page.id)?.let { if (it.updatedAt == page.updatedAt && it.complete) return@withLock it.bitmap }
            val items = inMemory ?: repository.itemsForPage(page.id)
            // Etapa 26: archivo de su plantilla propia (si tiene).
            val templateFile = com.gabi.gabnote.data.entity.TemplateEntity.idOf(page.templateId)
                ?.let { repository.template(it)?.file }
            // Etapa 29a: capas (las ocultas no salen en la miniatura).
            val layers = LayerInfo.of(repository.layersOf(page.id), page.uid)
            val itemLayers = repository.elementLayers(page.id)
            val groups = LayerInfo.visibleGroups(items, layers) { itemLayers[it.id] }
            coroutineContext.ensureActive()
            withContext(renderThread) {
                try {
                    val (bitmap, complete) = render(page, groups, pdfFile, templateFile)
                    memory.put(page.id, Entry(page.updatedAt, bitmap, complete))
                    if (complete) save(page.id, file, bitmap)
                    bitmap
                } catch (e: Exception) {
                    Log.e("GabNote", "No se pudo dibujar la miniatura de la hoja ${page.id}", e)
                    null
                }
            }
        }
    }

    /** Hojas que cambiaron por otro camino que no sube updatedAt (bajada de la nube, Etapa 18). */
    suspend fun invalidate(pageIds: Collection<Long>) {
        if (pageIds.isEmpty()) return
        pageIds.forEach { memory.remove(it) }
        withContext(Dispatchers.IO) {
            val prefixes = pageIds.map { "${it}_" }
            dir.listFiles()?.forEach { f -> if (prefixes.any { f.name.startsWith(it) }) f.delete() }
        }
    }

    /** Borra las miniaturas de hojas que ya no existen (cuadernos borrados). */
    suspend fun prune(existing: Set<Long>) = withContext(Dispatchers.IO) {
        dir.listFiles()?.forEach { f ->
            val id = f.name.substringBefore('_').toLongOrNull()
            if (id == null || id !in existing) f.delete()
        }
    }

    /** Suelta el PDF abierto para las miniaturas (al cerrar el cuaderno). */
    fun releasePdf() {
        renderThread.executor.execute { closePdf() }
    }

    // ---- Hilo de las miniaturas ---------------------------------------------------------------

    private fun render(page: PageEntity, groups: List<List<PageItem>>, pdfFile: String?, templateFile: String?): Pair<Bitmap, Boolean> {
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        // Hoja → miniatura.
        val m = Matrix().apply { setScale(WIDTH / PageSize.WIDTH, HEIGHT / PageSize.HEIGHT) }
        var complete = true
        var overPdf = false
        val pdfPage = page.pdfPage
        if (pdfPage != null && pdfFile != null) {
            val renderer = pdfRenderer(pdfFile)
            if (renderer == null) {
                complete = false // el PDF todavía no bajó a este dispositivo
            } else if (pdfPage in 0 until renderer.pageCount) {
                renderer.openPage(pdfPage).use { p ->
                    val pw = p.width.toFloat()
                    val rect = RectF()
                    PdfBackground.fitInSheet(pw, p.height.toFloat(), rect)
                    // Puntos del PDF → hoja → miniatura.
                    val t = Matrix().apply {
                        setScale(rect.width() / pw, rect.width() / pw)
                        postTranslate(rect.left, rect.top)
                        postConcat(m)
                    }
                    p.render(bmp, null, t, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                overPdf = true
            }
        }
        val canvas = Canvas(bmp)
        templates.draw(canvas, PageTemplate.fromId(page.templateId), m, WIDTH, HEIGHT)
        if (templateFile != null && pdfPage == null) {
            val image = com.gabi.gabnote.data.media.TemplateFiles.load(app, templateFile, maxSide = maxOf(WIDTH, HEIGHT))
            if (image == null) {
                complete = false // la plantilla todavía no bajó a este dispositivo
            } else {
                templates.drawImage(canvas, image, m)
                image.recycle()
            }
        }
        for (group in groups) complete = raster.drawItems(canvas, group, m, overPdf) && complete
        return bmp to complete
    }

    private fun pdfRenderer(name: String): PdfRenderer? {
        if (name == pdfName && pdfRenderer != null) return pdfRenderer
        closePdf()
        val file = PdfFiles.file(app, name)
        if (!file.exists()) return null
        return runCatching {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pdfFd = fd
            PdfRenderer(fd).also {
                pdfRenderer = it
                pdfName = name
            }
        }.onFailure { Log.e("GabNote", "No se pudo abrir el PDF para miniaturas", it); closePdf() }.getOrNull()
    }

    private fun closePdf() {
        runCatching { pdfRenderer?.close() }
        runCatching { pdfFd?.close() }
        pdfRenderer = null
        pdfFd = null
        pdfName = null
    }

    private fun save(pageId: Long, file: File, bitmap: Bitmap) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, it) }
            if (!tmp.renameTo(file)) tmp.delete()
            // Las versiones viejas de esta hoja ya no sirven.
            val prefix = "${pageId}_"
            dir.listFiles()?.forEach { f -> if (f.name.startsWith(prefix) && f.name != file.name) f.delete() }
        }.onFailure { Log.e("GabNote", "No se pudo guardar la miniatura", it) }
    }

    private fun fileName(pageId: Long, updatedAt: Long) = "${pageId}_$updatedAt.webp"

    companion object {
        /** Tamaño de cada miniatura en píxeles, con la proporción de la hoja. */
        const val WIDTH = 280
        val HEIGHT = (WIDTH * PageSize.HEIGHT / PageSize.WIDTH).roundToInt()

        /** Memoria para miniaturas ya dibujadas (~300 KB cada una: unas 80). */
        private const val MEMORY_BYTES = 24 * 1024 * 1024

        private const val DEBOUNCE_MS = 80L
    }
}
