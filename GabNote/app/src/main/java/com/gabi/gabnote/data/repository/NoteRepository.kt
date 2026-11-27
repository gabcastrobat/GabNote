package com.gabi.gabnote.data.repository

import androidx.room.withTransaction
import android.content.Context
import android.net.Uri
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.ImageItem
import com.gabi.gabnote.canvas.PageSize
import com.gabi.gabnote.canvas.InkItem
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.canvas.TextItem
import com.gabi.gabnote.data.dao.TextRow
import com.gabi.gabnote.data.entity.TextDataEntity
import com.gabi.gabnote.data.dao.ImageRow
import com.gabi.gabnote.data.dao.TapeRow
import com.gabi.gabnote.data.entity.ImageDataEntity
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.entity.TapeDataEntity
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.data.media.PdfFiles
import kotlinx.coroutines.withContext
import com.gabi.gabnote.data.dao.NotebookSummary
import com.gabi.gabnote.data.dao.StrokeRow
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.ElementEntity
import com.gabi.gabnote.data.entity.ElementType
import com.gabi.gabnote.data.entity.NotebookEntity
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.entity.StrokeDataEntity
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Único punto por el que la UI llega a los datos.
 *
 * Todas las operaciones pasan por una sola cola, en orden. Así, una lectura nunca adelanta a una
 * escritura pendiente (p. ej. al volver a una hoja, se leen sus trazos ya guardados).
 */
class NoteRepository(private val db: GabNoteDatabase) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (job in queue) {
                // Un error en una operación no debe detener la cola: las siguientes se guardan igual.
                try {
                    job()
                } catch (e: Exception) {
                    android.util.Log.e("GabNote", "Error al guardar", e)
                }
            }
        }
    }

    /** Encola sin esperar (escrituras desde el hilo principal). */
    private fun enqueue(job: suspend () -> Unit) {
        queue.trySend(job)
    }

    /** Encola y espera el resultado. */
    private suspend fun <T> run(block: suspend () -> T): T {
        val result = CompletableDeferred<T>()
        queue.send {
            try {
                result.complete(block())
            } catch (e: Throwable) {
                result.completeExceptionally(e)
            }
        }
        return result.await()
    }

    // ---- Ids de elementos: únicos en toda la base ---------------------------------------------

    private val nextElementId = AtomicLong(-1)

    suspend fun prepareIds() {
        if (nextElementId.get() < 0) {
            val max = run { db.elementDao().maxId() }
            nextElementId.compareAndSet(-1, max + 1)
        }
    }

    fun newElementId(): Long = nextElementId.getAndIncrement().also { check(it > 0) { "prepareIds() no se llamó" } }

    // ---- Cuadernos --------------------------------------------------------------------------

    fun observeNotebooks(): Flow<List<NotebookSummary>> = db.notebookDao().observeSummaries()

    /** Crea el cuaderno con su primera hoja en el formato elegido. Devuelve su id. */
    suspend fun createNotebook(title: String, coverColor: Int, template: PageTemplate): Long = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val id = db.notebookDao().insert(
                NotebookEntity(
                    title = title,
                    coverColor = coverColor,
                    sortOrder = db.notebookDao().minSortOrder() - 1, // los nuevos, arriba
                    createdAt = now,
                    updatedAt = now,
                )
            )
            db.pageDao().insert(newPage(id, 0, template, now))
            id
        }
    }

    /**
     * Cuaderno hecho con un PDF ya copiado a la app ([file], en filesDir/pdf): una hoja por
     * página, con la página de fondo. Devuelve su id.
     */
    suspend fun createPdfNotebook(title: String, coverColor: Int, file: String, pageCount: Int): Long = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val id = db.notebookDao().insert(
                NotebookEntity(
                    title = title,
                    coverColor = coverColor,
                    sortOrder = db.notebookDao().minSortOrder() - 1,
                    createdAt = now,
                    updatedAt = now,
                    pdfFile = file,
                )
            )
            db.pageDao().insertAll(List(pageCount) { i -> newPage(id, i, PageTemplate.BLANK, now).copy(pdfPage = i) })
            id
        }
    }

    suspend fun notebook(id: Long): NotebookEntity? = run { db.notebookDao().get(id) }

    fun renameNotebook(id: Long, title: String) = enqueue {
        db.notebookDao().rename(id, title, System.currentTimeMillis())
    }

    fun deleteNotebook(context: Context, id: Long) = enqueue {
        val pdf = db.notebookDao().get(id)?.pdfFile
        db.notebookDao().deleteWithContent(id)
        // La copia del PDF ya no la usa nadie.
        if (pdf != null) PdfFiles.file(context, pdf).delete()
    }

    // ---- Hojas ------------------------------------------------------------------------------

    suspend fun pagesOf(notebookId: Long): List<PageEntity> = run {
        val pages = db.pageDao().pagesOf(notebookId)
        // Un cuaderno nunca queda sin hojas.
        pages.ifEmpty {
            val page = newPage(notebookId, 0, PageTemplate.BLANK, System.currentTimeMillis())
            listOf(page.copy(id = db.pageDao().insert(page)))
        }
    }

    suspend fun addPage(notebookId: Long, position: Int, template: PageTemplate): PageEntity = run {
        val now = System.currentTimeMillis()
        val page = newPage(notebookId, position, template, now)
        val id = db.pageDao().insert(page)
        db.notebookDao().touch(notebookId, now)
        page.copy(id = id)
    }

    fun setTemplate(notebookId: Long, pageId: Long, template: PageTemplate) = enqueue {
        val now = System.currentTimeMillis()
        db.pageDao().setTemplate(pageId, template.id, now)
        db.notebookDao().touch(notebookId, now)
    }

    private fun newPage(notebookId: Long, position: Int, template: PageTemplate, now: Long) =
        PageEntity(
            notebookId = notebookId,
            position = position,
            widthPt = PageSize.WIDTH,
            heightPt = PageSize.HEIGHT,
            templateId = template.id,
            updatedAt = now,
        )

    // ---- Trazos -----------------------------------------------------------------------------

    suspend fun strokesForPage(pageId: Long): List<StrokeRow> = run { db.elementDao().strokesForPage(pageId) }

    /** Guarda un cambio de la hoja (sin esperar). Se llama desde el hilo principal. */
    fun persist(notebookId: Long, pageId: Long, change: Change) {
        val now = System.currentTimeMillis()
        val removedIds = change.removed.map { it.id }
        val elements = change.added.map { item ->
            val b = item.boundsRect()
            ElementEntity(
                id = item.id,
                pageId = pageId,
                type = when (item) {
                    is InkItem -> if (item.shape) ElementType.SHAPE else ElementType.STROKE
                    is ImageItem -> if (item.sticker) ElementType.STICKER else ElementType.IMAGE
                    is TapeItem -> ElementType.TAPE
                    is TextItem -> ElementType.TEXT
                },
                zIndex = item.z,
                left = b?.left ?: 0f,
                top = b?.top ?: 0f,
                right = b?.right ?: 0f,
                bottom = b?.bottom ?: 0f,
                createdAt = now,
            )
        }
        val images = change.added.filterIsInstance<ImageItem>().map {
            ImageDataEntity(
                elementId = it.id, file = it.file, centerX = it.cx, centerY = it.cy, width = it.w, height = it.h,
                rotation = it.rotation, cropLeft = it.crop.left, cropTop = it.crop.top,
                cropRight = it.crop.right, cropBottom = it.crop.bottom,
            )
        }
        val tapes = change.added.filterIsInstance<TapeItem>().map {
            TapeDataEntity(it.id, it.x0, it.y0, it.x1, it.y1, it.width, it.design)
        }
        val texts = change.added.filterIsInstance<TextItem>().map {
            TextDataEntity(it.id, it.text, it.font, it.color, it.cx, it.cy, it.size, it.rotation, it.w, it.h)
        }
        val inks = change.added.filterIsInstance<InkItem>()
        enqueue {
            // Trazos y pinceles de androidx.ink son inmutables: se pueden leer desde este hilo.
            // Así la codificación de los puntos no frena la interfaz.
            val strokes = inks.map { item ->
                val brush = item.stroke.brush
                StrokeDataEntity(
                    elementId = item.id,
                    brushFamily = item.pen.id,
                    colorArgb = brush.colorIntArgb,
                    size = brush.size,
                    epsilon = brush.epsilon,
                    inputs = item.encodedInputs,
                )
            }
            db.withTransaction {
                db.elementDao().applyChange(removedIds, elements, strokes, images, tapes, texts)
                db.pageDao().touch(pageId, now)
                db.notebookDao().touch(notebookId, now)
            }
        }
    }

    // ---- Fotos, stickers y cintas -------------------------------------------------------------

    suspend fun imagesForPage(pageId: Long): List<ImageRow> = run { db.elementDao().imagesForPage(pageId) }
    suspend fun tapesForPage(pageId: Long): List<TapeRow> = run { db.elementDao().tapesForPage(pageId) }
    suspend fun textsForPage(pageId: Long): List<TextRow> = run { db.elementDao().textsForPage(pageId) }

    /** Copia comprimida de una imagen externa dentro de la app. */
    suspend fun importImage(context: Context, uri: Uri): MediaFiles.Imported =
        withContext(Dispatchers.IO) { MediaFiles.import(context, uri) }

    /** Al abrir la app (sin nada que deshacer todavía): borra copias que ya nadie usa. */
    fun cleanUpMedia(context: Context) = enqueue {
        val images = db.elementDao().allImageFiles().toSet()
        val thumbs = db.tagDao().allThumbFiles().toSet()
        MediaFiles.cleanUp(context, images, thumbs)
        PdfFiles.cleanUp(context, db.notebookDao().allPdfFiles().toSet())
    }

    // ---- Etiquetas ----------------------------------------------------------------------------

    fun observeTags(notebookId: Long): Flow<List<TagEntity>> = db.tagDao().observeForNotebook(notebookId)

    suspend fun addTag(tag: TagEntity): Long = run { db.tagDao().insert(tag) }

    fun deleteTag(id: Long) = enqueue { db.tagDao().delete(id) }
}
