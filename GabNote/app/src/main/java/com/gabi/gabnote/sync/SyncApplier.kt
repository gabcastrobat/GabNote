package com.gabi.gabnote.sync

import android.util.Base64
import androidx.room.withTransaction
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.ElementEntity
import com.gabi.gabnote.data.entity.ElementType
import com.gabi.gabnote.data.entity.ImageDataEntity
import com.gabi.gabnote.data.entity.NotebookEntity
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.entity.StrokeDataEntity
import com.gabi.gabnote.data.entity.SyncInboxEntity
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncStateEntity
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.entity.TapeDataEntity
import com.gabi.gabnote.data.entity.TextDataEntity
import com.gabi.gabnote.data.entity.TombstoneEntity
import com.gabi.gabnote.data.repository.NoteRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

/** Lo que cambió en este dispositivo por una bajada, para que la pantalla se ponga al día. */
class RemoteChanges {
    /** Cuadernos con hojas nuevas o cambiadas (plantilla, orden). */
    val notebooks = HashSet<Long>()

    /** Cuadernos borrados en otro dispositivo. */
    val deletedNotebooks = HashSet<Long>()

    /** Por hoja: elementos que llegaron y elementos que se borraron (ids locales). */
    val added = HashMap<Long, MutableSet<Long>>()
    val removed = HashMap<Long, MutableSet<Long>>()

    /** Etapa 24: se borró una carpeta (la biblioteca se actualiza sola con Room). */
    var foldersChanged = false

    /** Etapa 26: llegó, cambió o se borró una plantilla (la hoja abierta puede necesitar redibujarse). */
    var templatesChanged = false

    /** Etapa 28: llegó, cambió o se borró un enlace. */
    var linksChanged = false

    /** Etapa 29a: llegó, cambió o se borró una capa. */
    var layersChanged = false

    fun isEmpty() = notebooks.isEmpty() && deletedNotebooks.isEmpty() && added.isEmpty() && removed.isEmpty() && !foldersChanged && !templatesChanged && !linksChanged && !layersChanged

    fun merge(other: RemoteChanges) {
        notebooks += other.notebooks
        deletedNotebooks += other.deletedNotebooks
        foldersChanged = foldersChanged || other.foldersChanged
        templatesChanged = templatesChanged || other.templatesChanged
        linksChanged = linksChanged || other.linksChanged
        layersChanged = layersChanged || other.layersChanged
        other.added.forEach { (k, v) -> added.getOrPut(k) { HashSet() } += v }
        other.removed.forEach { (k, v) -> removed.getOrPut(k) { HashSet() } += v }
    }
}

/**
 * Bajada (Etapa 18): pide a la nube lo nuevo desde el cursor y lo aplica en Room.
 *
 * Cada página bajada entra al inbox junto con el nuevo cursor, en una sola transacción: si se
 * corta a mitad, no se pierde ni se salta nada. Después se aplica todo lo del inbox que ya tiene
 * a su padre (una hoja necesita su cuaderno; un trazo, su hoja). Lo demás espera.
 *
 * Reglas de conflicto:
 * - Elementos y etiquetas: inmutables. Se suman los de los dos lados; una lápida los borra.
 * - Título, color y plantilla: si hay un cambio local pendiente, gana el updated_at más reciente;
 *   si no, manda la nube (dibujar no cuenta como cambio del título).
 * - Borrar un cuaderno gana: se borra con todo, y lo que llegue después para él se descarta.
 */
class SyncApplier(
    private val db: GabNoteDatabase,
    private val repository: NoteRepository,
    private val remote: RemoteStore,
) {
    private val dao = db.syncApplyDao()
    private val json = Json { ignoreUnknownKeys = true }

    /** Baja y aplica todo lo pendiente. Lanza [RemoteException] si la nube no responde. */
    suspend fun pullAll(pageSize: Int = PAGE_SIZE, onChanges: (RemoteChanges) -> Unit = {}): RemoteChanges {
        val total = RemoteChanges()
        // Los ids de elemento salen del mismo contador que usa el editor: nunca chocan.
        repository.prepareIds()
        // Si quedó algo de una bajada anterior (p. ej. se cerró la app), se aplica primero.
        applyInbox().takeUnless { it.isEmpty() }?.let { total.merge(it); onChanges(it) }
        while (true) {
            val cursor = SyncCursor.decode(dao.state(CURSOR_KEY))
            val page = remote.pullSince(cursor, pageSize)
            if (page.items.isEmpty() && page.cursor == cursor) break
            val changes = db.withTransaction {
                dao.insertInbox(page.items.map { SyncInboxEntity(kind = it.kind, body = it.body.toString()) })
                dao.putState(SyncStateEntity(CURSOR_KEY, page.cursor.encode()))
                applyInboxLocked()
            }
            if (!changes.isEmpty()) {
                total.merge(changes)
                onChanges(changes)
            }
            if (!page.hasMore) break
        }
        return total
    }

    private suspend fun applyInbox(): RemoteChanges = db.withTransaction { applyInboxLocked() }

    /** Aplica lo que se pueda del inbox (dentro de una transacción), en orden de llegada. */
    private suspend fun applyInboxLocked(): RemoteChanges {
        val changes = RemoteChanges()
        var progress = true
        while (progress) {
            progress = false
            val done = mutableListOf<Long>()
            for (row in dao.inbox()) {
                val body = json.parseToJsonElement(row.body) as JsonObject
                val finished = when (row.kind) {
                    "DELETE" -> applyDelete(body, changes)
                    "FOLDER" -> applyFolder(body)
                    "TEMPLATE" -> applyTemplate(body, changes)
                    "LINK" -> applyLink(body, changes)
                    "LAYER" -> applyLayer(body, changes)
                    "NOTEBOOK" -> applyNotebook(body, changes)
                    "PAGE" -> applyPage(body, changes)
                    "ELEMENT" -> applyElement(body, changes)
                    "TAG" -> applyTag(body)
                    "RECORDING" -> applyRecording(body)
                    else -> true // tipo desconocido (versión nueva de la nube): se ignora
                }
                if (finished) done += row.id
            }
            if (done.isNotEmpty()) {
                dao.deleteInbox(done)
                progress = true
            }
        }
        return changes
    }

    // ---- Cada tipo. Devuelven true si la fila ya se puede quitar del inbox ------------------

    private suspend fun applyDelete(b: JsonObject, changes: RemoteChanges): Boolean {
        val uid = b.str("uid")
        val kind = b.str("kind")
        // Un tipo que esta versión no conoce (de una versión más nueva): se ignora.
        val syncKind = runCatching { SyncKind.valueOf(kind) }.getOrNull() ?: return true
        dao.insertTombstone(TombstoneEntity(uid, syncKind, b.long("deleted_at")))
        dao.dropOutbox(uid) // ya no hay nada que subir de esto
        when (kind) {
            "NOTEBOOK" -> dao.notebook(uid)?.let { nb ->
                db.notebookDao().deleteWithContent(nb.id)
                changes.deletedNotebooks += nb.id
            }
            "PAGE" -> dao.page(uid)?.let { page ->
                for (id in dao.elementIdsOfPage(page.id)) deleteElement(id)
                dao.deleteTagsOfPage(page.id)
                dao.deletePage(page.id)
                changes.notebooks += page.notebookId
            }
            "ELEMENT" -> dao.element(uid)?.let { e ->
                deleteElement(e.id)
                changes.removed.getOrPut(e.pageId) { HashSet() } += e.id
            }
            "TAG" -> dao.tag(uid)?.let { dao.deleteTag(it.id) }
            // Etapa 30a: el archivo se queda hasta la limpieza (otro dispositivo o un backup lo pueden usar).
            "RECORDING" -> dao.recording(uid)?.let { dao.deleteRecording(it.id) }
            // Etapa 24: los cuadernos de una carpeta borrada quedan en la raíz.
            // Etapa 29a: la capa y lo que tenía (sus elementos también llegan borrados, uno por uno).
            "LAYER" -> dao.layer(uid)?.let { layer ->
                for (id in dao.elementIdsOfLayer(layer.id)) {
                    deleteElement(id)
                    changes.removed.getOrPut(layer.pageId) { HashSet() } += id
                }
                dao.deleteLayer(layer.id)
                changes.layersChanged = true
            }
            "LINK" -> dao.link(uid)?.let {
                dao.deleteLink(it.id)
                changes.linksChanged = true
            }
            // Etapa 26: las hojas que la usaban se ven en blanco.
            "TEMPLATE" -> dao.template(uid)?.let {
                dao.deleteTemplate(it.id)
                changes.templatesChanged = true
            }
            "FOLDER" -> dao.folder(uid)?.let { f ->
                dao.clearFolder(f.id)
                dao.deleteFolder(f.id)
                changes.foldersChanged = true
            }
        }
        return true
    }

    private suspend fun deleteElement(id: Long) {
        dao.deleteStroke(id)
        dao.deleteImage(id)
        dao.deleteTape(id)
        dao.deleteText(id)
        dao.deleteElement(id)
    }

    /** Capa (Etapa 29a): espera a su hoja; si cambió, gana el updated_at más reciente. */
    private suspend fun applyLayer(b: JsonObject, changes: RemoteChanges): Boolean {
        val l = json.decodeFromJsonElement(LayerDto.serializer(), b)
        if (dao.tombstonedCount(listOf(l.uid, l.pageUid, l.notebookUid)) > 0) return true
        val page = dao.page(l.pageUid) ?: return false
        val local = dao.layer(l.uid)
        if (local == null) {
            dao.insertLayer(
                com.gabi.gabnote.data.entity.LayerEntity(
                    pageId = page.id, name = l.name, sortOrder = l.sortOrder, visible = l.visible, locked = l.locked,
                    createdAt = l.createdAt, updatedAt = l.updatedAt, uid = l.uid,
                )
            )
            changes.layersChanged = true
            return true
        }
        val localPending = dao.pendingUpsert(SyncKind.LAYER.name, l.uid) > 0
        if (localPending && local.updatedAt >= l.updatedAt) return true
        if (local.name != l.name || local.sortOrder != l.sortOrder || local.visible != l.visible || local.locked != l.locked) {
            dao.updateLayer(local.id, l.name, l.sortOrder, l.visible, l.locked, l.updatedAt)
            changes.layersChanged = true
        }
        return true
    }

    /** Enlace (Etapa 28): espera a su hoja; si cambió, gana el updated_at más reciente. */
    private suspend fun applyLink(b: JsonObject, changes: RemoteChanges): Boolean {
        val l = json.decodeFromJsonElement(LinkDto.serializer(), b)
        if (dao.tombstonedCount(listOf(l.uid, l.pageUid, l.notebookUid)) > 0) return true
        val type = runCatching { com.gabi.gabnote.data.entity.LinkType.valueOf(l.type) }.getOrNull() ?: return true
        val page = dao.page(l.pageUid) ?: return false // espera a su hoja
        val local = dao.link(l.uid)
        if (local == null) {
            dao.insertLink(
                com.gabi.gabnote.data.entity.LinkEntity(
                    pageId = page.id, left = l.left, top = l.top, right = l.right, bottom = l.bottom, type = type,
                    target = l.target, createdAt = l.createdAt, updatedAt = l.updatedAt, uid = l.uid,
                )
            )
            changes.linksChanged = true
            return true
        }
        val localPending = dao.pendingUpsert(SyncKind.LINK.name, l.uid) > 0
        if (localPending && local.updatedAt >= l.updatedAt) return true
        if (local.type != type || local.target != l.target || local.left != l.left || local.top != l.top) {
            dao.updateLink(local.id, l.left, l.top, l.right, l.bottom, type, l.target, l.updatedAt)
            changes.linksChanged = true
        }
        return true
    }

    /** Plantilla (Etapa 26): gana el updated_at más reciente. Su imagen baja cuando se necesita. */
    private suspend fun applyTemplate(b: JsonObject, changes: RemoteChanges): Boolean {
        val t = json.decodeFromJsonElement(TemplateDto.serializer(), b)
        if (dao.tombstonedCount(listOf(t.uid)) > 0) return true
        val local = dao.template(t.uid)
        if (local == null) {
            dao.insertTemplate(
                com.gabi.gabnote.data.entity.TemplateEntity(t.uid, t.name, t.file, t.width, t.height, t.createdAt, t.updatedAt)
            )
            changes.templatesChanged = true
            return true
        }
        val localPending = dao.pendingUpsert(SyncKind.TEMPLATE.name, t.uid) > 0
        if (localPending && local.updatedAt >= t.updatedAt) return true
        if (local.name != t.name || local.file != t.file) {
            dao.updateTemplate(local.id, t.name, t.file, t.width, t.height, t.updatedAt)
            changes.templatesChanged = true
        }
        return true
    }

    /** Carpeta (Etapa 24): como un cuaderno, gana el updated_at más reciente. */
    private suspend fun applyFolder(b: JsonObject): Boolean {
        val f = json.decodeFromJsonElement(FolderDto.serializer(), b)
        if (dao.tombstonedCount(listOf(f.uid)) > 0) return true
        val local = dao.folder(f.uid)
        if (local == null) {
            dao.insertFolder(
                com.gabi.gabnote.data.entity.FolderEntity(
                    name = f.name, color = f.color, sortOrder = f.sortOrder, createdAt = f.createdAt,
                    updatedAt = f.updatedAt, uid = f.uid,
                )
            )
            return true
        }
        val localPending = dao.pendingUpsert(SyncKind.FOLDER.name, f.uid) > 0
        if (localPending && local.updatedAt >= f.updatedAt) return true
        if (local.name != f.name || local.color != f.color || local.sortOrder != f.sortOrder) {
            dao.updateFolder(local.id, f.name, f.color, f.sortOrder, f.updatedAt)
        }
        return true
    }

    private suspend fun applyNotebook(b: JsonObject, changes: RemoteChanges): Boolean {
        val n = json.decodeFromJsonElement(NotebookDto.serializer(), b)
        if (dao.tombstonedCount(listOf(n.uid)) > 0) return true
        // Etapa 24: su carpeta. Si todavía no llegó, espera; si se borró, va a la raíz.
        val folderId = n.folderUid?.let { fu ->
            dao.folder(fu)?.id ?: if (dao.tombstonedCount(listOf(fu)) > 0) null else return false
        }
        val local = dao.notebook(n.uid)
        if (local == null) {
            dao.insertNotebook(
                NotebookEntity(
                    title = n.title, coverColor = n.coverColor, sortOrder = n.sortOrder, createdAt = n.createdAt,
                    updatedAt = n.updatedAt, pdfFile = n.pdfFile, uid = n.uid, folderId = folderId, favorite = n.favorite,
                    continuous = n.continuous,
                )
            )
            return true
        }
        val localPending = dao.pendingUpsert(SyncKind.NOTEBOOK.name, n.uid) > 0
        if (localPending && local.updatedAt >= n.updatedAt) return true // gana el cambio local, que se subirá
        if (local.title != n.title || local.coverColor != n.coverColor || local.sortOrder != n.sortOrder ||
            local.pdfFile != n.pdfFile || local.folderId != folderId || local.favorite != n.favorite ||
            local.continuous != n.continuous
        ) {
            dao.updateNotebook(local.id, n.title, n.coverColor, n.sortOrder, n.pdfFile, folderId, n.favorite, n.continuous, n.updatedAt)
            changes.notebooks += local.id
        }
        return true
    }

    private suspend fun applyPage(b: JsonObject, changes: RemoteChanges): Boolean {
        val p = json.decodeFromJsonElement(PageDto.serializer(), b)
        if (dao.tombstonedCount(listOf(p.uid, p.notebookUid)) > 0) return true
        val notebook = dao.notebook(p.notebookUid) ?: return false // espera a su cuaderno
        val local = dao.page(p.uid)
        if (local == null) {
            dao.insertPage(
                PageEntity(
                    notebookId = notebook.id, position = p.position, widthPt = p.widthPt, heightPt = p.heightPt,
                    templateId = p.templateId, updatedAt = p.updatedAt, pdfPage = p.pdfPage, uid = p.uid,
                )
            )
            changes.notebooks += notebook.id
            return true
        }
        val localPending = dao.pendingUpsert(SyncKind.PAGE.name, p.uid) > 0
        if (localPending && local.updatedAt >= p.updatedAt) return true
        // Etapa 27: el alto también (la hoja continua creció en otro dispositivo).
        if (local.position != p.position || local.templateId != p.templateId || local.pdfPage != p.pdfPage ||
            local.heightPt != p.heightPt
        ) {
            dao.updatePage(local.id, p.position, p.widthPt, p.heightPt, p.templateId, p.pdfPage, maxOf(local.updatedAt, p.updatedAt))
            changes.notebooks += notebook.id
        }
        return true
    }

    private suspend fun applyElement(b: JsonObject, changes: RemoteChanges): Boolean {
        val e = json.decodeFromJsonElement(ElementDto.serializer(), b)
        if (dao.tombstonedCount(listOf(e.uid, e.pageUid, e.notebookUid)) > 0) return true
        if (dao.element(e.uid) != null) return true // inmutable: ya está
        val page = dao.page(e.pageUid) ?: return false // espera a su hoja
        val type = runCatching { ElementType.valueOf(e.type) }.getOrNull() ?: return true
        // Etapa 29a: su capa. La Principal (o ninguna) = null; otra, espera a que llegue.
        val layerId = e.layerUid?.takeIf { it != com.gabi.gabnote.data.entity.LayerEntity.principalUid(e.pageUid) }?.let { lu ->
            dao.layer(lu)?.id ?: if (dao.tombstonedCount(listOf(lu)) > 0) return true else return false
        }
        val id = repository.newElementId()
        dao.insertElement(
            ElementEntity(
                id = id, pageId = page.id, type = type, zIndex = e.zIndex, left = e.left, top = e.top,
                right = e.right, bottom = e.bottom, createdAt = e.createdAt, uid = e.uid, layerId = layerId,
                audioUid = e.audioUid?.takeIf { e.audioMs != null }, audioMs = e.audioMs?.takeIf { e.audioUid != null },
            )
        )
        val d = e.data
        when (type) {
            ElementType.STROKE, ElementType.SHAPE -> dao.insertStroke(
                StrokeDataEntity(
                    elementId = id, brushFamily = d.str("brushFamily"), colorArgb = d.int("colorArgb"),
                    size = d.float("size"), epsilon = d.float("epsilon"),
                    inputs = Base64.decode(e.inputsB64.orEmpty(), Base64.DEFAULT),
                )
            )
            ElementType.IMAGE, ElementType.STICKER -> dao.insertImage(
                ImageDataEntity(
                    elementId = id, file = d.str("file"), centerX = d.float("centerX"), centerY = d.float("centerY"),
                    width = d.float("width"), height = d.float("height"), rotation = d.float("rotation"),
                    cropLeft = d.float("cropLeft"), cropTop = d.float("cropTop"),
                    cropRight = d.float("cropRight", 1f), cropBottom = d.float("cropBottom", 1f),
                )
            )
            ElementType.TAPE -> dao.insertTape(
                TapeDataEntity(id, d.float("x0"), d.float("y0"), d.float("x1"), d.float("y1"), d.float("width"), d.int("design"))
            )
            ElementType.TEXT -> dao.insertText(
                TextDataEntity(
                    id, d.str("text"), d.int("font"), d.int("colorArgb"), d.float("centerX"), d.float("centerY"),
                    d.float("size"), d.float("rotation"), d.float("width"), d.float("height"),
                    boxWidth = d.float("boxWidth"), bold = (d["bold"] as? JsonPrimitive)?.content == "true",
                )
            )
        }
        changes.added.getOrPut(page.id) { HashSet() } += id
        return true
    }

    private suspend fun applyTag(b: JsonObject): Boolean {
        val t = json.decodeFromJsonElement(TagDto.serializer(), b)
        if (dao.tombstonedCount(listOf(t.uid, t.pageUid, t.notebookUid)) > 0) return true
        if (dao.tag(t.uid) != null) return true
        val notebook = dao.notebook(t.notebookUid) ?: return false
        val page = dao.page(t.pageUid) ?: return false
        dao.insertTag(
            TagEntity(
                notebookId = notebook.id, pageId = page.id, name = t.name, left = t.left, top = t.top,
                right = t.right, bottom = t.bottom, thumbFile = t.thumbFile, createdAt = t.createdAt, uid = t.uid,
            )
        )
        return true
    }

    /** Grabación (Etapa 30a): espera a su cuaderno. El audio baja cuando se va a escuchar. */
    private suspend fun applyRecording(b: JsonObject): Boolean {
        val r = json.decodeFromJsonElement(RecordingDto.serializer(), b)
        if (dao.tombstonedCount(listOf(r.uid, r.notebookUid)) > 0) return true
        if (dao.recording(r.uid) != null) return true
        val notebook = dao.notebook(r.notebookUid) ?: return false
        dao.insertRecording(
            com.gabi.gabnote.data.entity.RecordingEntity(
                notebookId = notebook.id, file = r.file, durationMs = r.durationMs, createdAt = r.createdAt, uid = r.uid,
            )
        )
        return true
    }

    // ---- Lectura del JSON ---------------------------------------------------------------------

    private fun JsonObject.str(key: String): String = (get(key) as JsonPrimitive).content
    private fun JsonObject.long(key: String): Long = (get(key) as JsonPrimitive).content.toLong()
    private fun JsonObject.int(key: String): Int = (get(key) as? JsonPrimitive)?.int ?: 0
    private fun JsonObject.float(key: String, default: Float = 0f): Float = (get(key) as? JsonPrimitive)?.floatOrNull ?: default

    companion object {
        const val CURSOR_KEY = "pullCursor"
        const val PAGE_SIZE = 500
    }
}
