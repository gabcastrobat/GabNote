package com.gabi.gabnote.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

/**
 * Nube en memoria con las mismas reglas que sync_push en Neon: upsert por uid, idempotente,
 * elementos y etiquetas inmutables, lápidas, y borrar un cuaderno gana sobre lo que llegue
 * después para él. Cada escritura recibe un seq creciente.
 *
 * Fallas a voluntad: [failBeforeApply] (se corta la red antes de llegar) y [failAfterApply]
 * (la nube guardó pero la respuesta se perdió: la app reintentará el mismo lote).
 */
class FakeRemoteStore : RemoteStore {
    data class Row<T>(val value: T, val seq: Long)

    val notebooks = mutableMapOf<String, Row<NotebookDto>>()
    val folders = mutableMapOf<String, Row<FolderDto>>()
    val templates = mutableMapOf<String, Row<TemplateDto>>()
    val links = mutableMapOf<String, Row<LinkDto>>()
    val layers = mutableMapOf<String, Row<LayerDto>>()
    val recordings = mutableMapOf<String, Row<RecordingDto>>()
    val pages = mutableMapOf<String, Row<PageDto>>()
    val elements = mutableMapOf<String, Row<ElementDto>>()
    val tags = mutableMapOf<String, Row<TagDto>>()
    val tombstones = mutableMapOf<String, Row<DeleteDto>>()
    val files = mutableMapOf<String, ByteArray>()

    var seq = 0L
        private set
    var pushCalls = 0
        private set
    var failBeforeApply = 0
    var failAfterApply = 0

    private val lock = Mutex()

    override suspend fun push(batch: PushBatch): PushResult = lock.withLock { pushLocked(batch) }

    private fun pushLocked(batch: PushBatch): PushResult {
        pushCalls++
        if (failBeforeApply > 0) {
            failBeforeApply--
            throw RemoteException.Network(IOException("red cortada (simulada)"))
        }
        val result = apply(batch)
        if (failAfterApply > 0) {
            failAfterApply--
            throw RemoteException.Network(IOException("respuesta perdida (simulada)"))
        }
        return result
    }

    private fun apply(batch: PushBatch): PushResult {
        var written = 0
        val skipped = mutableListOf<String>()
        for (d in batch.deletes) {
            if (d.uid !in tombstones) tombstones[d.uid] = Row(d, ++seq)
            when (d.kind) {
                "NOTEBOOK" -> {
                    notebooks.remove(d.uid)
                    pages.values.removeAll { it.value.notebookUid == d.uid }
                    elements.values.removeAll { it.value.notebookUid == d.uid }
                    tags.values.removeAll { it.value.notebookUid == d.uid }
                    links.values.removeAll { it.value.notebookUid == d.uid }
                    layers.values.removeAll { it.value.notebookUid == d.uid }
                    recordings.values.removeAll { it.value.notebookUid == d.uid }
                }
                "PAGE" -> {
                    pages.remove(d.uid)
                    elements.values.removeAll { it.value.pageUid == d.uid }
                    tags.values.removeAll { it.value.pageUid == d.uid }
                    links.values.removeAll { it.value.pageUid == d.uid }
                    layers.values.removeAll { it.value.pageUid == d.uid }
                }
                "ELEMENT" -> elements.remove(d.uid)
                "TAG" -> tags.remove(d.uid)
                "FOLDER" -> folders.remove(d.uid)
                "TEMPLATE" -> templates.remove(d.uid)
                "LINK" -> links.remove(d.uid)
                "LAYER" -> layers.remove(d.uid)
                "RECORDING" -> recordings.remove(d.uid)
            }
        }
        fun dead(vararg uids: String) = uids.any { it in tombstones }
        for (l in batch.layers) {
            if (dead(l.uid, l.notebookUid, l.pageUid)) { skipped += l.uid; continue }
            val old = layers[l.uid]?.value
            if (old == null || old.updatedAt < l.updatedAt || (old.updatedAt == l.updatedAt && old != l)) {
                layers[l.uid] = Row(l, ++seq); written++
            }
        }
        for (l in batch.links) {
            if (dead(l.uid, l.notebookUid, l.pageUid)) { skipped += l.uid; continue }
            val old = links[l.uid]?.value
            if (old == null || old.updatedAt < l.updatedAt || (old.updatedAt == l.updatedAt && old != l)) {
                links[l.uid] = Row(l, ++seq); written++
            }
        }
        for (t in batch.templates) {
            if (dead(t.uid)) { skipped += t.uid; continue }
            val old = templates[t.uid]?.value
            if (old == null || old.updatedAt < t.updatedAt || (old.updatedAt == t.updatedAt && old != t)) {
                templates[t.uid] = Row(t, ++seq); written++
            }
        }
        for (f in batch.folders) {
            if (dead(f.uid)) { skipped += f.uid; continue }
            val old = folders[f.uid]?.value
            if (old == null || old.updatedAt < f.updatedAt || (old.updatedAt == f.updatedAt && old != f)) {
                folders[f.uid] = Row(f, ++seq); written++
            }
        }
        for (n in batch.notebooks) {
            if (dead(n.uid)) { skipped += n.uid; continue }
            val old = notebooks[n.uid]?.value
            if (old == null || old.updatedAt < n.updatedAt || (old.updatedAt == n.updatedAt && old != n)) {
                notebooks[n.uid] = Row(n, ++seq); written++
            }
        }
        for (p in batch.pages) {
            if (dead(p.uid, p.notebookUid)) { skipped += p.uid; continue }
            val old = pages[p.uid]?.value
            if (old == null || old.updatedAt < p.updatedAt || (old.updatedAt == p.updatedAt && old != p)) {
                pages[p.uid] = Row(p, ++seq); written++
            }
        }
        for (e in batch.elements) {
            if (dead(e.uid, e.notebookUid, e.pageUid)) { skipped += e.uid; continue }
            if (e.uid !in elements) { elements[e.uid] = Row(e, ++seq); written++ }
        }
        for (t in batch.tags) {
            if (dead(t.uid, t.notebookUid, t.pageUid)) { skipped += t.uid; continue }
            if (t.uid !in tags) { tags[t.uid] = Row(t, ++seq); written++ }
        }
        for (r in batch.recordings) {
            if (dead(r.uid, r.notebookUid)) { skipped += r.uid; continue }
            if (r.uid !in recordings) { recordings[r.uid] = Row(r, ++seq); written++ }
        }
        return PushResult(written, skipped)
    }

    /** Falla a voluntad en la bajada: se corta la red antes de responder. */
    var failPull = 0

    override suspend fun pullSince(cursor: SyncCursor, limit: Int): PullPage = lock.withLock {
        if (failPull > 0) {
            failPull--
            throw RemoteException.Network(IOException("red cortada en la bajada (simulada)"))
        }
        val json = kotlinx.serialization.json.Json
        val all = (recordings.values + layers.values + links.values + templates.values + folders.values + notebooks.values + pages.values + elements.values + tags.values + tombstones.values)
            .filter { it.seq > cursor.seq }.sortedBy { it.seq }
        val page = all.take(limit)
        val items = page.map { row ->
            when (val v = row.value) {
                is RecordingDto -> RemoteItem("RECORDING", json.encodeToJsonElement(RecordingDto.serializer(), v).jsonObject)
                is LayerDto -> RemoteItem("LAYER", json.encodeToJsonElement(LayerDto.serializer(), v).jsonObject)
                is LinkDto -> RemoteItem("LINK", json.encodeToJsonElement(LinkDto.serializer(), v).jsonObject)
                is TemplateDto -> RemoteItem("TEMPLATE", json.encodeToJsonElement(TemplateDto.serializer(), v).jsonObject)
                is FolderDto -> RemoteItem("FOLDER", json.encodeToJsonElement(FolderDto.serializer(), v).jsonObject)
                is NotebookDto -> RemoteItem("NOTEBOOK", json.encodeToJsonElement(NotebookDto.serializer(), v).jsonObject)
                is PageDto -> RemoteItem("PAGE", json.encodeToJsonElement(PageDto.serializer(), v).jsonObject)
                is ElementDto -> RemoteItem("ELEMENT", json.encodeToJsonElement(ElementDto.serializer(), v).jsonObject)
                is TagDto -> RemoteItem("TAG", json.encodeToJsonElement(TagDto.serializer(), v).jsonObject)
                is DeleteDto -> RemoteItem("DELETE", json.encodeToJsonElement(DeleteDto.serializer(), v).jsonObject)
                else -> error("tipo $v")
            }
        }
        PullPage(items, SyncCursor("0", page.lastOrNull()?.seq ?: cursor.seq), all.size > limit)
    }

    override suspend fun uploadFile(kind: FileKind, name: String, file: File): Boolean {
        val key = "${kind.wire}/$name"
        if (key in files) return false
        files[key] = file.readBytes()
        return true
    }

    override suspend fun downloadFile(kind: FileKind, name: String, target: File): Boolean {
        val bytes = files["${kind.wire}/$name"] ?: return false
        target.writeBytes(bytes)
        return true
    }

    override suspend fun fileExists(kind: FileKind, name: String): Boolean = "${kind.wire}/$name" in files
}
