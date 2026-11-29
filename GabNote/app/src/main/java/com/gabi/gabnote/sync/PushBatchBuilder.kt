package com.gabi.gabnote.sync

import android.util.Base64
import com.gabi.gabnote.data.dao.SyncDao
import com.gabi.gabnote.data.entity.ElementType
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncOp
import com.gabi.gabnote.data.entity.SyncOutboxEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Convierte filas del outbox en un lote: lee el estado actual de cada fila por su uid.
 * Si una fila ya no existe (p. ej. una hoja de un cuaderno que luego se borró), no se sube:
 * su borrado ya viaja por la lápida del cuaderno.
 */
class PushBatchBuilder(private val dao: SyncDao) {

    /** [batch] a subir y [outboxIds] que se pueden quitar del outbox cuando se haya subido. */
    class Built(val batch: PushBatch, val outboxIds: List<Long>)

    suspend fun build(rows: List<SyncOutboxEntity>, maxBytes: Int = SyncConfig.BATCH_BYTES): Built {
        val upserts = rows.filter { it.op == SyncOp.UPSERT }.groupBy { it.kind }
        val deleteRows = rows.filter { it.op == SyncOp.DELETE }

        val notebooks = dao.notebooksByUid(uids(upserts[SyncKind.NOTEBOOK])).associateBy { it.notebook.uid }
        val folders = dao.foldersByUid(uids(upserts[SyncKind.FOLDER])).associateBy { it.uid }
        val templates = dao.templatesById(uids(upserts[SyncKind.TEMPLATE])).associateBy { it.id }
        val links = dao.linksByUid(uids(upserts[SyncKind.LINK])).associateBy { it.link.uid }
        val layers = dao.layersByUid(uids(upserts[SyncKind.LAYER])).associateBy { it.layer.uid }
        val recordings = dao.recordingsByUid(uids(upserts[SyncKind.RECORDING])).associateBy { it.recording.uid }
        val pages = dao.pagesByUid(uids(upserts[SyncKind.PAGE])).associateBy { it.page.uid }
        val elements = dao.elementsByUid(uids(upserts[SyncKind.ELEMENT])).associateBy { it.element.uid }
        val tags = dao.tagsByUid(uids(upserts[SyncKind.TAG])).associateBy { it.tag.uid }
        val tombstones = dao.tombstonesByUid(deleteRows.map { it.uid }).associateBy { it.uid }

        val elementIds = elements.values.map { it.element.id }
        val strokes = if (elementIds.isEmpty()) emptyMap() else dao.strokeData(elementIds).associateBy { it.elementId }
        val images = if (elementIds.isEmpty()) emptyMap() else dao.imageData(elementIds).associateBy { it.elementId }
        val tapes = if (elementIds.isEmpty()) emptyMap() else dao.tapeData(elementIds).associateBy { it.elementId }
        val texts = if (elementIds.isEmpty()) emptyMap() else dao.textData(elementIds).associateBy { it.elementId }

        val nbOut = mutableListOf<NotebookDto>()
        val fdOut = mutableListOf<FolderDto>()
        val tpOut = mutableListOf<TemplateDto>()
        val lkOut = mutableListOf<LinkDto>()
        val lyOut = mutableListOf<LayerDto>()
        val rcOut = mutableListOf<RecordingDto>()
        val pgOut = mutableListOf<PageDto>()
        val elOut = mutableListOf<ElementDto>()
        val tgOut = mutableListOf<TagDto>()
        val delOut = mutableListOf<DeleteDto>()
        val ids = mutableListOf<Long>()
        var bytes = 0

        // En el orden del outbox, hasta el tope de bytes (siempre al menos una fila).
        for (row in rows) {
            var size = 200
            when (row.op) {
                SyncOp.DELETE -> tombstones[row.uid]?.let {
                    delOut += DeleteDto(it.uid, it.kind.name, it.deletedAt)
                }
                SyncOp.UPSERT -> when (row.kind) {
                    SyncKind.NOTEBOOK -> notebooks[row.uid]?.let { r ->
                        val it = r.notebook
                        nbOut += NotebookDto(
                            it.uid, it.title, it.coverColor, it.sortOrder, it.pdfFile, it.createdAt, it.updatedAt,
                            folderUid = r.folderUid, favorite = it.favorite, continuous = it.continuous,
                        )
                    }
                    SyncKind.FOLDER -> folders[row.uid]?.let {
                        fdOut += FolderDto(it.uid, it.name, it.color, it.sortOrder, it.createdAt, it.updatedAt)
                    }
                    SyncKind.LAYER -> layers[row.uid]?.let { r ->
                        val l = r.layer
                        lyOut += LayerDto(l.uid, r.notebookUid, r.pageUid, l.name, l.sortOrder, l.visible, l.locked, l.createdAt, l.updatedAt)
                    }
                    SyncKind.RECORDING -> recordings[row.uid]?.let { r ->
                        val rec = r.recording
                        rcOut += RecordingDto(rec.uid, r.notebookUid, rec.file, rec.durationMs, rec.createdAt)
                    }
                    SyncKind.LINK -> links[row.uid]?.let { r ->
                        val l = r.link
                        lkOut += LinkDto(
                            l.uid, r.notebookUid, r.pageUid, l.left, l.top, l.right, l.bottom, l.type.name, l.target,
                            l.createdAt, l.updatedAt,
                        )
                    }
                    SyncKind.TEMPLATE -> templates[row.uid]?.let {
                        tpOut += TemplateDto(it.id, it.name, it.file, it.width, it.height, it.createdAt, it.updatedAt)
                    }
                    SyncKind.PAGE -> pages[row.uid]?.let { r ->
                        val p = r.page
                        pgOut += PageDto(p.uid, r.notebookUid, p.position, p.widthPt, p.heightPt, p.templateId, p.pdfPage, p.updatedAt)
                    }
                    SyncKind.TAG -> tags[row.uid]?.let { r ->
                        val t = r.tag
                        tgOut += TagDto(t.uid, r.notebookUid, r.pageUid, t.name, t.left, t.top, t.right, t.bottom, t.thumbFile, t.createdAt)
                    }
                    SyncKind.ELEMENT -> elements[row.uid]?.let { r ->
                        val e = r.element
                        val stroke = strokes[e.id]
                        val inputs = stroke?.inputs?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
                        size += inputs?.length ?: 0
                        val data: JsonObject = when (e.type) {
                            ElementType.STROKE, ElementType.SHAPE -> buildJsonObject {
                                stroke?.let {
                                    put("brushFamily", it.brushFamily)
                                    put("colorArgb", it.colorArgb)
                                    put("size", it.size)
                                    put("epsilon", it.epsilon)
                                }
                            }
                            ElementType.IMAGE, ElementType.STICKER -> buildJsonObject {
                                images[e.id]?.let {
                                    put("file", it.file)
                                    put("centerX", it.centerX); put("centerY", it.centerY)
                                    put("width", it.width); put("height", it.height)
                                    put("rotation", it.rotation)
                                    put("cropLeft", it.cropLeft); put("cropTop", it.cropTop)
                                    put("cropRight", it.cropRight); put("cropBottom", it.cropBottom)
                                }
                            }
                            ElementType.TAPE -> buildJsonObject {
                                tapes[e.id]?.let {
                                    put("x0", it.x0); put("y0", it.y0); put("x1", it.x1); put("y1", it.y1)
                                    put("width", it.width); put("design", it.design)
                                }
                            }
                            ElementType.TEXT -> buildJsonObject {
                                texts[e.id]?.let {
                                    put("text", it.text); put("font", it.font); put("colorArgb", it.colorArgb)
                                    put("centerX", it.centerX); put("centerY", it.centerY)
                                    put("size", it.size); put("rotation", it.rotation)
                                    put("width", it.width); put("height", it.height)
                                    // Etapa 22: cuadro de texto (0 / false en los embellecidos).
                                    put("boxWidth", it.boxWidth); put("bold", it.bold)
                                }
                            }
                        }
                        elOut += ElementDto(
                            uid = e.uid, notebookUid = r.notebookUid, pageUid = r.pageUid, type = e.type.name,
                            zIndex = e.zIndex, left = e.left, top = e.top, right = e.right, bottom = e.bottom,
                            createdAt = e.createdAt, data = data, inputsB64 = inputs, layerUid = r.layerUid,
                            audioUid = e.audioUid, audioMs = e.audioMs,
                        )
                    }
                }
            }
            if (ids.isNotEmpty() && bytes + size > maxBytes) {
                // No cabe: deshacer lo que se acaba de agregar de esta fila y cortar aquí.
                removeLast(row, nbOut, pgOut, elOut, tgOut, delOut, notebooks, pages, elements, tags, tombstones)
                if (row.op == SyncOp.UPSERT && row.kind == SyncKind.FOLDER && row.uid in folders) fdOut.removeAt(fdOut.lastIndex)
                if (row.op == SyncOp.UPSERT && row.kind == SyncKind.TEMPLATE && row.uid in templates) tpOut.removeAt(tpOut.lastIndex)
                if (row.op == SyncOp.UPSERT && row.kind == SyncKind.LINK && row.uid in links) lkOut.removeAt(lkOut.lastIndex)
                if (row.op == SyncOp.UPSERT && row.kind == SyncKind.LAYER && row.uid in layers) lyOut.removeAt(lyOut.lastIndex)
                if (row.op == SyncOp.UPSERT && row.kind == SyncKind.RECORDING && row.uid in recordings) rcOut.removeAt(rcOut.lastIndex)
                break
            }
            bytes += size
            ids += row.id
        }
        return Built(PushBatch(nbOut, pgOut, elOut, tgOut, delOut, fdOut, tpOut, lkOut, lyOut, rcOut), ids)
    }

    private fun removeLast(
        row: SyncOutboxEntity,
        nb: MutableList<NotebookDto>, pg: MutableList<PageDto>, el: MutableList<ElementDto>,
        tg: MutableList<TagDto>, del: MutableList<DeleteDto>,
        notebooks: Map<String, *>, pages: Map<String, *>, elements: Map<String, *>, tags: Map<String, *>,
        tombstones: Map<String, *>,
    ) {
        when {
            row.op == SyncOp.DELETE -> if (row.uid in tombstones) del.removeAt(del.lastIndex)
            row.kind == SyncKind.NOTEBOOK -> if (row.uid in notebooks) nb.removeAt(nb.lastIndex)
            row.kind == SyncKind.PAGE -> if (row.uid in pages) pg.removeAt(pg.lastIndex)
            row.kind == SyncKind.ELEMENT -> if (row.uid in elements) el.removeAt(el.lastIndex)
            row.kind == SyncKind.TAG -> if (row.uid in tags) tg.removeAt(tg.lastIndex)
            row.kind == SyncKind.FOLDER || row.kind == SyncKind.TEMPLATE || row.kind == SyncKind.LINK ||
                row.kind == SyncKind.LAYER || row.kind == SyncKind.RECORDING -> Unit // lo quita build()
        }
    }

    private fun uids(rows: List<SyncOutboxEntity>?): List<String> = rows.orEmpty().map { it.uid }
}
