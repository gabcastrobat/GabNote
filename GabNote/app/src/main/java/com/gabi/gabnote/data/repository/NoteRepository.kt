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
import com.gabi.gabnote.canvas.PageItem
import com.gabi.gabnote.canvas.StrokeCodec
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.Pens
import androidx.ink.brush.Brush
import androidx.ink.strokes.Stroke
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
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncOp
import com.gabi.gabnote.data.entity.SyncOutboxEntity
import com.gabi.gabnote.data.entity.TombstoneEntity
import com.gabi.gabnote.data.entity.newUid
import com.gabi.gabnote.data.entity.FileOutboxEntity
import com.gabi.gabnote.sync.FileKind
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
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

    /**
     * Etapa 41: escrituras de la cola que fallaron (guardar un trazo, renombrar, borrar…). Las
     * lecturas y lo que se espera con `run` le llegan a quien lo pidió; esto es lo que antes se
     * perdía en silencio. Lo escucha el editor para avisar.
     */
    private val _saveFailures = MutableSharedFlow<Throwable>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val saveFailures: SharedFlow<Throwable> = _saveFailures

    init {
        scope.launch {
            for (job in queue) {
                // Un error en una operación no debe detener la cola: las siguientes se guardan igual.
                try {
                    job()
                } catch (e: Exception) {
                    android.util.Log.e("GabNote", "Error al guardar", e)
                    _saveFailures.tryEmit(e)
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

    // ---- Outbox y lápidas (Etapa 15) -----------------------------------------------------------
    // Siempre se llaman dentro de la transacción del cambio que registran.

    private suspend fun recordUpserts(kind: SyncKind, uids: List<String>, now: Long) {
        if (uids.isEmpty()) return
        db.syncDao().insertOutbox(uids.map { SyncOutboxEntity(kind = kind, uid = it, op = SyncOp.UPSERT, createdAt = now) })
    }

    private suspend fun recordDeletes(kind: SyncKind, uids: List<String>, now: Long) {
        if (uids.isEmpty()) return
        db.syncDao().insertTombstones(uids.map { TombstoneEntity(uid = it, kind = kind, deletedAt = now) })
        db.syncDao().insertOutbox(uids.map { SyncOutboxEntity(kind = kind, uid = it, op = SyncOp.DELETE, createdAt = now) })
    }

    /** Archivos que hay que subir (Etapa 17); dentro de la transacción de la fila que los usa. */
    private suspend fun recordFiles(kind: FileKind, names: List<String>, now: Long) {
        if (names.isEmpty()) return
        db.syncDao().insertFiles(names.distinct().map { FileOutboxEntity(kind, it, now) })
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
    suspend fun createNotebook(title: String, coverColor: Int, template: PageTemplate, folderId: Long? = null): Long =
        createNotebook(title, coverColor, template.id, folderId)

    /** [templateId]: un formato de siempre o una plantilla propia ("img:<id>", Etapa 26). */
    suspend fun createNotebook(
        title: String, coverColor: Int, templateId: String, folderId: Long? = null, continuous: Boolean = false,
    ): Long = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val notebook = NotebookEntity(
                title = title,
                coverColor = coverColor,
                sortOrder = db.notebookDao().minSortOrder() - 1, // los nuevos, arriba
                createdAt = now,
                updatedAt = now,
                folderId = folderId,
                continuous = continuous,
            )
            val id = db.notebookDao().insert(notebook)
            val page = newPage(id, 0.0, templateId, now)
            db.pageDao().insert(page)
            recordUpserts(SyncKind.NOTEBOOK, listOf(notebook.uid), now)
            recordUpserts(SyncKind.PAGE, listOf(page.uid), now)
            id
        }
    }

    /**
     * Cuaderno hecho con un PDF ya copiado a la app ([file], en filesDir/pdf): una hoja por
     * página, con la página de fondo. Devuelve su id.
     */
    /** Etapa 37: cuaderno que ya usa esa copia del PDF (el mismo archivo), o null. */
    suspend fun notebookWithPdf(file: String): Long? = run { db.notebookDao().latestUsingPdf(file) }

    suspend fun createPdfNotebook(title: String, coverColor: Int, file: String, pageCount: Int, folderId: Long? = null): Long = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val notebook = NotebookEntity(
                title = title,
                coverColor = coverColor,
                sortOrder = db.notebookDao().minSortOrder() - 1,
                createdAt = now,
                updatedAt = now,
                pdfFile = file,
                folderId = folderId,
            )
            val id = db.notebookDao().insert(notebook)
            val pages = List(pageCount) { i -> newPage(id, i.toDouble(), PageTemplate.BLANK.id, now).copy(pdfPage = i) }
            db.pageDao().insertAll(pages)
            recordUpserts(SyncKind.NOTEBOOK, listOf(notebook.uid), now)
            recordUpserts(SyncKind.PAGE, pages.map { it.uid }, now)
            recordFiles(FileKind.PDF, listOf(file), now)
            id
        }
    }

    suspend fun notebook(id: Long): NotebookEntity? = run { db.notebookDao().get(id) }

    fun renameNotebook(id: Long, title: String) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.notebookDao().rename(id, title, now)
            recordUpserts(SyncKind.NOTEBOOK, listOfNotNull(db.notebookDao().uidOf(id)), now)
        }
    }

    fun deleteNotebook(context: Context, id: Long) = enqueue { deleteNotebookNow(context, id) }

    // ---- Carpetas y favoritos (Etapa 24) ---------------------------------------------------------

    fun observeFolders(): Flow<List<com.gabi.gabnote.data.entity.FolderEntity>> = db.folderDao().observeAll()

    suspend fun createFolder(name: String, color: Int): Long = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val folder = com.gabi.gabnote.data.entity.FolderEntity(
                name = name, color = color, sortOrder = db.folderDao().maxSortOrder() + 1, createdAt = now, updatedAt = now,
            )
            val id = db.folderDao().insert(folder)
            recordUpserts(SyncKind.FOLDER, listOf(folder.uid), now)
            id
        }
    }

    fun updateFolder(id: Long, name: String, color: Int) = enqueue {
        db.withTransaction {
            val folder = db.folderDao().get(id) ?: return@withTransaction
            val now = System.currentTimeMillis()
            db.folderDao().update(id, name, color, now)
            recordUpserts(SyncKind.FOLDER, listOf(folder.uid), now)
        }
    }

    /**
     * Borra la carpeta. Sus cuadernos pasan a la raíz o, con [deleteNotebooks], se borran con todo
     * lo que tienen.
     */
    fun deleteFolder(context: Context, id: Long, deleteNotebooks: Boolean) = enqueue {
        val folder = db.folderDao().get(id) ?: return@enqueue
        val notebooks = db.notebookDao().idsInFolder(id)
        if (deleteNotebooks) {
            for (nb in notebooks) deleteNotebookNow(context, nb)
        }
        db.withTransaction {
            val now = System.currentTimeMillis()
            if (!deleteNotebooks) {
                for (nb in notebooks) db.notebookDao().setFolder(nb, null, now)
                recordUpserts(SyncKind.NOTEBOOK, notebooks.mapNotNull { db.notebookDao().uidOf(it) }, now)
            }
            db.folderDao().delete(id)
            recordDeletes(SyncKind.FOLDER, listOf(folder.uid), now)
        }
    }

    /** Mueve el cuaderno a la carpeta [folderId] (null = raíz). */
    fun moveNotebook(id: Long, folderId: Long?) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.notebookDao().setFolder(id, folderId, now)
            recordUpserts(SyncKind.NOTEBOOK, listOfNotNull(db.notebookDao().uidOf(id)), now)
        }
    }

    /** Etapa 27: "Hoja continua" o "Hojas normales". */
    fun setContinuous(id: Long, continuous: Boolean) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.notebookDao().setContinuous(id, continuous, now)
            recordUpserts(SyncKind.NOTEBOOK, listOfNotNull(db.notebookDao().uidOf(id)), now)
        }
    }

    /** Etapa 27: la hoja continua crece hasta [height] (unidades de la hoja). Nunca se achica. */
    fun growPage(notebookId: Long, pageId: Long, height: Float) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.pageDao().setHeight(pageId, height, now)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.PAGE, listOfNotNull(db.pageDao().uidOf(pageId)), now)
        }
    }

    fun setFavorite(id: Long, favorite: Boolean) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.notebookDao().setFavorite(id, favorite, now)
            recordUpserts(SyncKind.NOTEBOOK, listOfNotNull(db.notebookDao().uidOf(id)), now)
        }
    }

    /** Borra el cuaderno ya, dentro de la cola de escritura. */
    private suspend fun deleteNotebookNow(context: Context, id: Long) {
        val notebook = db.notebookDao().get(id) ?: return
        val pdf = notebook.pdfFile
        val pdfUnused = db.withTransaction {
            db.notebookDao().deleteWithContent(id)
            // Una sola lápida: borrar el cuaderno borra todo lo que tiene (y gana sobre ediciones dentro).
            recordDeletes(SyncKind.NOTEBOOK, listOf(notebook.uid), System.currentTimeMillis())
            val unused = pdf != null && db.notebookDao().countUsingPdf(pdf) == 0
            // Si nadie más lo usa, ya no hace falta subirlo.
            if (pdf != null && unused) db.syncDao().deleteFile(FileKind.PDF, pdf)
            unused
        }
        // La copia del PDF ya no la usa nadie (con nombre por hash, otro cuaderno podría compartirla).
        if (pdf != null && pdfUnused) PdfFiles.file(context, pdf).delete()
    }

    // ---- Hojas ------------------------------------------------------------------------------

    suspend fun pagesOf(notebookId: Long): List<PageEntity> = run {
        val pages = db.pageDao().pagesOf(notebookId)
        // Un cuaderno nunca queda sin hojas.
        pages.ifEmpty {
            val now = System.currentTimeMillis()
            val page = newPage(notebookId, 0.0, PageTemplate.BLANK.id, now)
            db.withTransaction {
                val id = db.pageDao().insert(page)
                recordUpserts(SyncKind.PAGE, listOf(page.uid), now)
                listOf(page.copy(id = id))
            }
        }
    }

    /** Hoja nueva al final del cuaderno. */
    suspend fun addPage(notebookId: Long, template: PageTemplate): PageEntity = addPage(notebookId, template.id)

    suspend fun addPage(notebookId: Long, templateId: String): PageEntity = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val position = (db.pageDao().maxPosition(notebookId) ?: -1.0) + 1.0
            val page = newPage(notebookId, position, templateId, now)
            val id = db.pageDao().insert(page)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.PAGE, listOf(page.uid), now)
            page.copy(id = id)
        }
    }

    fun setTemplate(notebookId: Long, pageId: Long, template: PageTemplate) = setTemplate(notebookId, pageId, template.id)

    fun setTemplate(notebookId: Long, pageId: Long, templateId: String) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.pageDao().setTemplate(pageId, templateId, now)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.PAGE, listOfNotNull(db.pageDao().uidOf(pageId)), now)
        }
    }

    // ---- Acciones del panel de hojas (Etapa 20b) ---------------------------------------------
    // Cada una lee el orden y escribe las posiciones en una sola transacción de Room.

    /**
     * Dentro de una transacción: posición para una hoja que va al lugar [index] de [others]
     * (las demás hojas, en orden). Si no cabe entre sus vecinas, renumera [others] y lo anota.
     */
    private suspend fun positionFor(others: List<PageEntity>, index: Int, now: Long): Double {
        PagePositions.between(others.map { it.position }, index)?.let { return it }
        val fresh = PagePositions.renumbered(others.size, index)
        val changed = others.filterIndexed { i, p -> p.position != fresh[i] }
        others.forEachIndexed { i, p -> if (p.position != fresh[i]) db.pageDao().setPosition(p.id, fresh[i], now) }
        recordUpserts(SyncKind.PAGE, changed.map { it.uid }, now)
        return index.toDouble()
    }

    /** Hoja nueva en el lugar [index] (0 = primera), con el formato [template]. */
    suspend fun insertPage(notebookId: Long, index: Int, template: PageTemplate): PageEntity =
        insertPage(notebookId, index, template.id)

    suspend fun insertPage(notebookId: Long, index: Int, templateId: String): PageEntity = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val pages = db.pageDao().pagesOf(notebookId)
            val position = positionFor(pages, index.coerceIn(0, pages.size), now)
            val page = newPage(notebookId, position, templateId, now)
            val id = db.pageDao().insert(page)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.PAGE, listOf(page.uid), now)
            page.copy(id = id)
        }
    }

    /**
     * Copia de la hoja [pageId] justo después de ella: mismo formato y página del PDF, y una copia
     * de cada elemento (trazos, formas, fotos, stickers, cintas y textos) con ids nuevos. Las fotos
     * comparten el archivo. Las etiquetas no se copian: marcan un lugar, y quedan en la original.
     */
    suspend fun duplicatePage(notebookId: Long, pageId: Long): PageEntity? {
        prepareIds()
        return run {
            db.withTransaction {
                val now = System.currentTimeMillis()
                val pages = db.pageDao().pagesOf(notebookId)
                val index = pages.indexOfFirst { it.id == pageId }
                if (index < 0) return@withTransaction null
                val source = pages[index]
                val position = positionFor(pages, index + 1, now)
                val copy = source.copy(id = 0, position = position, updatedAt = now, uid = newUid())
                val newPageId = db.pageDao().insert(copy)

                val elements = db.elementDao().elementsOfPage(pageId)
                val ids = elements.associate { it.id to newElementId() }
                // Etapa 29a: las capas de la hoja se copian (con uid nuevos; la Principal, con el de la hoja nueva).
                val newPageUid = db.pageDao().uidOf(newPageId).orEmpty()
                val sourceUid = db.pageDao().uidOf(pageId).orEmpty()
                val layerIds = HashMap<Long, Long>()
                for (layer in db.layerDao().forPage(pageId)) {
                    val principal = layer.uid == com.gabi.gabnote.data.entity.LayerEntity.principalUid(sourceUid)
                    val copy = layer.copy(
                        id = 0, pageId = newPageId, createdAt = now, updatedAt = now,
                        uid = if (principal) com.gabi.gabnote.data.entity.LayerEntity.principalUid(newPageUid) else newUid(),
                    )
                    layerIds[layer.id] = db.layerDao().insert(copy)
                    recordUpserts(SyncKind.LAYER, listOf(copy.uid), now)
                }
                val newElements = elements.map {
                    it.copy(
                        id = ids.getValue(it.id), pageId = newPageId, createdAt = now, uid = newUid(),
                        layerId = it.layerId?.let(layerIds::get),
                    )
                }
                val strokes = db.elementDao().strokeDataOfPage(pageId).map {
                    StrokeDataEntity(ids.getValue(it.elementId), it.brushFamily, it.colorArgb, it.size, it.epsilon, it.inputs)
                }
                val images = db.elementDao().imageDataOfPage(pageId).map { it.copy(elementId = ids.getValue(it.elementId)) }
                val tapes = db.elementDao().tapeDataOfPage(pageId).map { it.copy(elementId = ids.getValue(it.elementId)) }
                val texts = db.elementDao().textDataOfPage(pageId).map { it.copy(elementId = ids.getValue(it.elementId)) }
                db.elementDao().applyChange(emptyList(), newElements, strokes, images, tapes, texts)

                db.notebookDao().touch(notebookId, now)
                recordUpserts(SyncKind.PAGE, listOf(copy.uid), now)
                recordUpserts(SyncKind.ELEMENT, newElements.map { it.uid }, now)
                copy.copy(id = newPageId)
            }
        }
    }

    /** Lleva la hoja [pageId] al lugar [toIndex] del cuaderno. Sus etiquetas van con ella. */
    suspend fun movePage(notebookId: Long, pageId: Long, toIndex: Int) = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val pages = db.pageDao().pagesOf(notebookId)
            val page = pages.firstOrNull { it.id == pageId } ?: return@withTransaction
            val others = pages.filter { it.id != pageId }
            val target = toIndex.coerceIn(0, others.size)
            if (pages.indexOf(page) == target) return@withTransaction
            db.pageDao().setPosition(pageId, positionFor(others, target, now), now)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.PAGE, listOf(page.uid), now)
        }
    }

    /**
     * Borra la hoja [pageId] con sus elementos y etiquetas. Una sola lápida de la hoja basta: la
     * nube y el otro dispositivo borran todo lo que tiene. Un cuaderno nunca queda sin hojas.
     * Devuelve false si no se borró.
     */
    suspend fun deletePage(notebookId: Long, pageId: Long): Boolean = run { deletePageNow(notebookId, pageId) }

    /**
     * Igual que [deletePage], pero entra a la cola ya mismo (sin esperar): lo que se pida después
     * desde la pantalla ya ve la hoja borrada. [after] corre en la cola con el resultado.
     */
    fun deletePageQueued(notebookId: Long, pageId: Long, after: suspend (Boolean) -> Unit) = enqueue {
        val deleted = try {
            deletePageNow(notebookId, pageId)
        } catch (e: Exception) {
            android.util.Log.e("GabNote", "No se pudo borrar la hoja", e)
            false
        }
        after(deleted)
    }

    /**
     * Etapa 36: borra la hoja si quedó en blanco (sin elementos, enlaces ni etiquetas) y no es la
     * única. Va en la cola, después de lo pendiente de guardar, así que no borra lo recién escrito.
     */
    fun deletePageIfEmpty(notebookId: Long, pageId: Long, after: suspend (Boolean) -> Unit = {}) = enqueue {
        val deleted = try {
            val empty = db.elementDao().countOnPage(pageId) == 0 &&
                db.linkDao().countOnPage(pageId) == 0 &&
                db.tagDao().countOnPage(pageId) == 0
            empty && deletePageNow(notebookId, pageId)
        } catch (e: Exception) {
            android.util.Log.e("GabNote", "Quitar hoja en blanco", e)
            false
        }
        after(deleted)
    }

    private suspend fun deletePageNow(notebookId: Long, pageId: Long): Boolean =
        db.withTransaction {
            val pages = db.pageDao().pagesOf(notebookId)
            val page = pages.firstOrNull { it.id == pageId }
            if (page == null || pages.size <= 1) return@withTransaction false
            val now = System.currentTimeMillis()
            db.pageDao().deleteWithContent(pageId)
            db.notebookDao().touch(notebookId, now)
            recordDeletes(SyncKind.PAGE, listOf(page.uid), now)
            true
        }

    private fun newPage(notebookId: Long, position: Double, templateId: String, now: Long) =
        PageEntity(
            notebookId = notebookId,
            position = position,
            widthPt = PageSize.WIDTH,
            heightPt = PageSize.HEIGHT,
            templateId = templateId,
            updatedAt = now,
        )

    // ---- Capas (Etapa 29a) -----------------------------------------------------------------------

    fun observeLayers(pageId: Long): Flow<List<com.gabi.gabnote.data.entity.LayerEntity>> = db.layerDao().observeForPage(pageId)

    suspend fun layersOf(pageId: Long): List<com.gabi.gabnote.data.entity.LayerEntity> = run { db.layerDao().forPage(pageId) }

    /** Etapa 30b: el momento de la grabación de cada trazo de la hoja que lo tiene. */
    suspend fun elementAudio(pageId: Long): Map<Long, com.gabi.gabnote.canvas.AudioStamp> = run {
        db.elementDao().audioOfPage(pageId).associate { it.id to com.gabi.gabnote.canvas.AudioStamp(it.audioUid, it.audioMs) }
    }

    /** Etapa 29b: capas ocultas en el cuaderno (lo pendiente de guardar ya cuenta). */
    suspend fun hiddenLayers(notebookId: Long): Int = run { db.layerDao().hiddenInNotebook(notebookId) }

    /** La capa de cada elemento de la hoja (sin entrada o null = Principal). */
    suspend fun elementLayers(pageId: Long): Map<Long, Long?> = run {
        db.layerDao().elementLayers(pageId).associate { it.id to it.layerId }
    }

    /** Capa nueva encima de todas. Devuelve su id. */
    suspend fun addLayer(notebookId: Long, pageId: Long, name: String, sortOrder: Int): Long = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val layer = com.gabi.gabnote.data.entity.LayerEntity(
                pageId = pageId, name = name, sortOrder = sortOrder, visible = true, locked = false, createdAt = now, updatedAt = now,
            )
            val id = db.layerDao().insert(layer)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.LAYER, listOf(layer.uid), now)
            id
        }
    }

    /**
     * Cambia nombre, orden, visible o bloqueada. [id] null = la Principal de la hoja (se crea su
     * fila, con el uid de siempre, la primera vez que se cambia).
     */
    fun updateLayer(pageId: Long, id: Long?, name: String, sortOrder: Int, visible: Boolean, locked: Boolean) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val rowId = id ?: principalRow(pageId, now)
            db.layerDao().update(rowId, name, sortOrder, visible, locked, now)
            db.pageDao().touch(pageId, now)
            recordUpserts(SyncKind.LAYER, listOfNotNull(db.layerDao().get(rowId)?.uid), now)
        }
    }

    /** Id de la fila de la Principal de [pageId]; si no existe, la crea. */
    private suspend fun principalRow(pageId: Long, now: Long): Long {
        val uid = com.gabi.gabnote.data.entity.LayerEntity.principalUid(db.pageDao().uidOf(pageId).orEmpty())
        db.layerDao().byUid(uid)?.let { return it.id }
        return db.layerDao().insert(
            com.gabi.gabnote.data.entity.LayerEntity(
                pageId = pageId, name = com.gabi.gabnote.data.entity.LayerEntity.PRINCIPAL_NAME, sortOrder = 0,
                visible = true, locked = false, createdAt = now, updatedAt = now, uid = uid,
            )
        )
    }

    /** Borra la capa [id] (no la Principal). Sus elementos los quita antes el editor (con su historial). */
    fun deleteLayer(id: Long) = enqueue {
        db.withTransaction {
            val layer = db.layerDao().get(id) ?: return@withTransaction
            db.layerDao().delete(id)
            recordDeletes(SyncKind.LAYER, listOf(layer.uid), System.currentTimeMillis())
        }
    }

    // ---- Grabaciones (Etapa 30a) ---------------------------------------------------------------

    fun observeRecordings(notebookId: Long): Flow<List<com.gabi.gabnote.data.entity.RecordingEntity>> =
        db.recordingDao().observeForNotebook(notebookId)

    /** Guarda una grabación terminada ([file] ya está en filesDir/recordings). Devuelve su id. */
    suspend fun addRecording(
        notebookId: Long, file: String, durationMs: Long, createdAt: Long,
        uid: String = com.gabi.gabnote.data.entity.newUid(),
    ): Long = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val rec = com.gabi.gabnote.data.entity.RecordingEntity(
                notebookId = notebookId, file = file, durationMs = durationMs, createdAt = createdAt, uid = uid,
            )
            val id = db.recordingDao().insert(rec)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.RECORDING, listOf(rec.uid), now)
            recordFiles(FileKind.RECORDINGS, listOf(file), now)
            id
        }
    }

    /** Borra la grabación (no se puede deshacer). Devuelve su archivo, para borrarlo del dispositivo. */
    suspend fun deleteRecording(id: Long): String? = run {
        db.withTransaction {
            val rec = db.recordingDao().get(id) ?: return@withTransaction null
            val now = System.currentTimeMillis()
            db.recordingDao().delete(id)
            db.notebookDao().touch(rec.notebookId, now)
            recordDeletes(SyncKind.RECORDING, listOf(rec.uid), now)
            rec.file
        }
    }

    // ---- Enlaces (Etapa 28) ----------------------------------------------------------------------

    fun observeLinks(pageId: Long): Flow<List<com.gabi.gabnote.data.entity.LinkEntity>> = db.linkDao().observeForPage(pageId)

    suspend fun linksOf(pageId: Long): List<com.gabi.gabnote.data.entity.LinkEntity> = run { db.linkDao().forPage(pageId) }

    fun addLink(notebookId: Long, pageId: Long, zone: android.graphics.RectF, type: com.gabi.gabnote.data.entity.LinkType, target: String) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val link = com.gabi.gabnote.data.entity.LinkEntity(
                pageId = pageId, left = zone.left, top = zone.top, right = zone.right, bottom = zone.bottom,
                type = type, target = target, createdAt = now, updatedAt = now,
            )
            db.linkDao().insert(link)
            db.notebookDao().touch(notebookId, now)
            recordUpserts(SyncKind.LINK, listOf(link.uid), now)
        }
    }

    fun updateLink(id: Long, type: com.gabi.gabnote.data.entity.LinkType, target: String) = enqueue {
        db.withTransaction {
            val link = db.linkDao().get(id) ?: return@withTransaction
            val now = System.currentTimeMillis()
            db.linkDao().update(id, type, target, now)
            recordUpserts(SyncKind.LINK, listOf(link.uid), now)
        }
    }

    fun deleteLink(id: Long) = enqueue {
        db.withTransaction {
            val link = db.linkDao().get(id) ?: return@withTransaction
            db.linkDao().delete(id)
            recordDeletes(SyncKind.LINK, listOf(link.uid), System.currentTimeMillis())
        }
    }

    suspend fun pageByUid(uid: String): PageEntity? = run { db.linkDao().pageByUid(uid) }

    suspend fun notebookByUid(uid: String): NotebookEntity? = run { db.linkDao().notebookByUid(uid) }

    suspend fun pageUid(pageId: Long): String? = run { db.pageDao().uidOf(pageId) }

    suspend fun notebookUid(notebookId: Long): String? = run { db.notebookDao().uidOf(notebookId) }

    // ---- Plantillas propias (Etapa 26) ---------------------------------------------------------

    fun observeTemplates(): Flow<List<com.gabi.gabnote.data.entity.TemplateEntity>> = db.templateDao().observeAll()

    suspend fun template(id: String): com.gabi.gabnote.data.entity.TemplateEntity? = run { db.templateDao().get(id) }

    /** Guarda las plantillas recién importadas (sus imágenes ya están en filesDir/templates). */
    suspend fun addTemplates(imported: List<com.gabi.gabnote.data.media.TemplateFiles.Imported>): List<com.gabi.gabnote.data.entity.TemplateEntity> = run {
        db.withTransaction {
            val now = System.currentTimeMillis()
            val rows = imported.mapIndexed { i, t ->
                com.gabi.gabnote.data.entity.TemplateEntity(
                    id = com.gabi.gabnote.data.entity.newUid(), name = t.name, file = t.file, width = t.width,
                    height = t.height, createdAt = now + i, updatedAt = now,
                )
            }
            db.templateDao().insertAll(rows)
            recordUpserts(SyncKind.TEMPLATE, rows.map { it.id }, now)
            recordFiles(FileKind.TEMPLATES, rows.map { it.file }, now)
            rows
        }
    }

    fun renameTemplate(id: String, name: String) = enqueue {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.templateDao().rename(id, name, now)
            recordUpserts(SyncKind.TEMPLATE, listOf(id), now)
        }
    }

    /** Borra la plantilla; las hojas que la usaban se ven en blanco. Su imagen se limpia después. */
    fun deleteTemplate(id: String) = enqueue {
        db.withTransaction {
            db.templateDao().delete(id)
            recordDeletes(SyncKind.TEMPLATE, listOf(id), System.currentTimeMillis())
        }
    }

    // ---- Trazos -----------------------------------------------------------------------------

    suspend fun strokesForPage(pageId: Long): List<StrokeRow> = run { db.elementDao().strokesForPage(pageId) }

    /**
     * Guarda un cambio de la hoja (sin esperar). Se llama desde el hilo principal. [layers]: la capa
     * de cada elemento (Etapa 29a; sin entrada = Principal).
     */
    fun persist(
        notebookId: Long, pageId: Long, change: Change, layers: Map<Long, Long?> = emptyMap(),
        audio: Map<Long, com.gabi.gabnote.canvas.AudioStamp> = emptyMap(),
    ) {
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
                layerId = layers[item.id],
                audioUid = audio[item.id]?.uid,
                audioMs = audio[item.id]?.ms,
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
            TextDataEntity(it.id, it.text, it.font, it.color, it.cx, it.cy, it.size, it.rotation, it.w, it.h, it.boxWidth, it.bold)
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
                // Los uid se leen antes de borrar: las lápidas los necesitan.
                val removedUids = if (removedIds.isEmpty()) emptyList() else db.elementDao().uidsOf(removedIds)
                db.elementDao().applyChange(removedIds, elements, strokes, images, tapes, texts)
                db.pageDao().touch(pageId, now)
                db.notebookDao().touch(notebookId, now)
                recordDeletes(SyncKind.ELEMENT, removedUids, now)
                recordUpserts(SyncKind.ELEMENT, elements.map { it.uid }, now)
                recordFiles(FileKind.MEDIA, images.map { it.file }, now)
            }
        }
    }

    /**
     * Todos los elementos de la hoja [pageId], reconstruidos. Las filas se leen en un solo paso de
     * la cola (después de lo pendiente de guardar); los trazos se decodifican fuera de ella.
     */
    suspend fun itemsForPage(pageId: Long): List<PageItem> {
        val rows = run {
            PageRows(
                db.elementDao().strokesForPage(pageId),
                db.elementDao().imagesForPage(pageId),
                db.elementDao().tapesForPage(pageId),
                db.elementDao().textsForPage(pageId),
            )
        }
        return withContext(Dispatchers.Default) {
            val strokes = rows.strokes.mapNotNull { row ->
                runCatching {
                    val pen = PenType.fromId(row.brushFamily)
                    val brush = Brush.createWithColorIntArgb(Pens.family(pen), row.colorArgb, row.size, row.epsilon)
                    InkItem(row.id, row.zIndex, pen, Stroke(brush, StrokeCodec.decode(row.inputs)),
                        shape = row.type == ElementType.SHAPE)
                }.getOrNull()
            }
            val images = rows.images.map { r ->
                val d = r.data
                ImageItem(
                    r.id, r.zIndex, d.file, sticker = r.type == ElementType.STICKER,
                    cx = d.centerX, cy = d.centerY, w = d.width, h = d.height, rotation = d.rotation,
                    crop = android.graphics.RectF(d.cropLeft, d.cropTop, d.cropRight, d.cropBottom),
                )
            }
            val tapes = rows.tapes.map { r ->
                val d = r.data
                TapeItem(r.id, r.zIndex, d.x0, d.y0, d.x1, d.y1, d.width, d.design)
            }
            val texts = rows.texts.map { r ->
                val d = r.data
                TextItem(
                    r.id, r.zIndex, d.text, d.font, d.colorArgb, d.centerX, d.centerY, d.size, d.rotation,
                    d.width, d.height, d.boxWidth, d.bold,
                )
            }
            strokes + images + tapes + texts
        }
    }

    private class PageRows(
        val strokes: List<StrokeRow>,
        val images: List<ImageRow>,
        val tapes: List<TapeRow>,
        val texts: List<TextRow>,
    )

    /** Ids de todas las hojas (para borrar miniaturas de hojas que ya no existen). */
    suspend fun allPageIds(): Set<Long> = run { db.pageDao().allIds().toHashSet() }

    // ---- Fotos, stickers y cintas -------------------------------------------------------------

    suspend fun imagesForPage(pageId: Long): List<ImageRow> = run { db.elementDao().imagesForPage(pageId) }
    suspend fun tapesForPage(pageId: Long): List<TapeRow> = run { db.elementDao().tapesForPage(pageId) }
    suspend fun textsForPage(pageId: Long): List<TextRow> = run { db.elementDao().textsForPage(pageId) }

    /** Copia comprimida de una imagen externa dentro de la app. */
    suspend fun importImage(context: Context, uri: Uri): MediaFiles.Imported =
        withContext(Dispatchers.IO) { MediaFiles.import(context, uri) }

    /**
     * Borra copias que ya nadie usa. Desde la Etapa 17 nunca borra un archivo pendiente de subir
     * ni uno con menos de 7 días (el deshacer o el otro dispositivo todavía pueden necesitarlo).
     * Con sesión solo se llama después de una bajada exitosa; sin sesión, al abrir la app.
     */
    fun cleanUpMedia(context: Context) = enqueue {
        val images = db.elementDao().allImageFiles().toSet()
        val thumbs = db.tagDao().allThumbFiles().toSet()
        val pending = db.syncDao().allPendingFileNames().toSet()
        val cutoff = System.currentTimeMillis() - MIN_FILE_AGE_MS
        MediaFiles.cleanUp(context, images + pending, thumbs + pending, cutoff)
        PdfFiles.cleanUp(context, db.notebookDao().allPdfFiles().toSet() + pending, cutoff)
        MediaFiles.cleanDir(MediaFiles.templatesDir(context), db.templateDao().allFiles().toSet() + pending, cutoff)
        // Etapa 30a: una grabación en curso todavía no tiene fila; nunca se borra un .m4a reciente.
        MediaFiles.cleanDir(com.gabi.gabnote.data.media.RecordingFiles.dir(context), db.recordingDao().allFiles().toSet() + pending, cutoff)
    }

    companion object {
        /** Un archivo sin usar se borra solo si tiene al menos esta edad. */
        const val MIN_FILE_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }

    // ---- Etiquetas ----------------------------------------------------------------------------

    fun observeTags(notebookId: Long): Flow<List<TagEntity>> = db.tagDao().observeForNotebook(notebookId)

    /** Etapa 25b: hojas cuyo texto escrito a mano tiene todas las [words] (ya normalizadas). */
    suspend fun searchPages(words: List<String>): List<com.gabi.gabnote.data.dao.PageSearchRow> {
        // Solo letras y números: nada que pueda romper la sintaxis de FTS. Cada palabra, como prefijo.
        val terms = words.map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()
        return db.pageTextDao().search(terms.joinToString(" ") { "$it*" })
    }

    /**
     * Etapa 43a: las líneas reconocidas de la hoja (JSON de page_text.segments), o null si no está
     * leída o cambió después. Pasa por la cola: espera a que se guarde lo pendiente de esa hoja.
     */
    suspend fun freshSegments(pageId: Long): String? = run { db.pageTextDao().freshSegments(pageId) }

    fun observeIndexProgress(): Flow<Pair<Int, Int>> =
        kotlinx.coroutines.flow.combine(db.pageTextDao().observeIndexedCount(), db.pageTextDao().observePageCount()) { a, b -> a to b }

    /** Etapa 25a: todas las etiquetas, para buscarlas desde la biblioteca. */
    fun observeAllTags(): Flow<List<com.gabi.gabnote.data.dao.TagSearchRow>> = db.tagDao().observeAllForSearch()

    suspend fun addTag(tag: TagEntity): Long = run {
        db.withTransaction {
            val id = db.tagDao().insert(tag)
            val now = System.currentTimeMillis()
            recordUpserts(SyncKind.TAG, listOf(tag.uid), now)
            recordFiles(FileKind.TAGS, listOfNotNull(tag.thumbFile), now)
            id
        }
    }

    fun deleteTag(id: Long) = enqueue {
        db.withTransaction {
            val uid = db.tagDao().uidOf(id) ?: return@withTransaction
            db.tagDao().delete(id)
            recordDeletes(SyncKind.TAG, listOf(uid), System.currentTimeMillis())
        }
    }
}
