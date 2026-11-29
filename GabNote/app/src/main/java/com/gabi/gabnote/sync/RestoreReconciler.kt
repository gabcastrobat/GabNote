package com.gabi.gabnote.sync

import android.util.Log
import androidx.room.withTransaction
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncOp
import com.gabi.gabnote.data.entity.SyncOutboxEntity
import com.gabi.gabnote.data.entity.SyncStateEntity
import com.gabi.gabnote.data.entity.TombstoneEntity
import kotlinx.serialization.json.JsonPrimitive

/**
 * Después de restaurar un backup con la nube activa (Etapa 21): deja la nube igual que el backup.
 *
 * "Restaurar reemplaza todo" vale para todos los dispositivos de la cuenta. Sin este paso, la
 * siguiente bajada traería los borrados posteriores al backup y volvería a borrar lo restaurado.
 *
 * Mira solo lo que la nube recibió después del backup (desde el cursor de bajada que trae la base
 * restaurada) y, sin aplicarlo:
 * - Lo que la nube borró y el backup tiene: vuelve con uid nuevos (en la nube un borrado es para
 *   siempre), con todo lo que cuelga de él.
 * - Lo que la nube tiene y el backup no (se creó después): se borra, aquí y en la nube.
 * - Títulos, colores y plantillas que la nube cambió después: gana el backup (se marcan como más
 *   recientes).
 * Luego todo entra al outbox (la nube ignora lo que ya tiene igual) y el cursor salta al final.
 */
class RestoreReconciler(private val db: GabNoteDatabase, private val remote: RemoteStore) {

    class Result(val revived: Int, val removed: Int)

    /** Lanza [RemoteException] si la nube no responde (se reintenta en la próxima sincronización). */
    suspend fun run(): Result {
        val apply = db.syncApplyDao()
        val start = SyncCursor.decode(apply.state(SyncApplier.CURSOR_KEY))
        val upserted = LinkedHashMap<String, SyncKind>()
        val deleted = LinkedHashMap<String, SyncKind>()
        var cursor = start
        while (true) {
            val page = remote.pullSince(cursor, SyncApplier.PAGE_SIZE)
            for (item in page.items) {
                val uid = (item.body["uid"] as? JsonPrimitive)?.content ?: continue
                if (item.kind == "DELETE") {
                    val kind = (item.body["kind"] as? JsonPrimitive)?.content
                        ?.let { runCatching { SyncKind.valueOf(it) }.getOrNull() } ?: continue
                    deleted[uid] = kind
                } else {
                    val kind = runCatching { SyncKind.valueOf(item.kind) }.getOrNull() ?: continue
                    upserted[uid] = kind
                }
            }
            val moved = page.cursor != cursor
            cursor = page.cursor
            if (!page.hasMore || !moved) break
        }

        return db.withTransaction {
            val now = System.currentTimeMillis()
            val restore = db.restoreDao()
            val sync = db.syncDao()

            // 1) Lo borrado en la nube que el backup tiene: vuelve con uid nuevos.
            var revived = 0
            val oldUids = ArrayList<TombstoneEntity>()
            for ((uid, kind) in deleted) {
                when (kind) {
                    SyncKind.NOTEBOOK -> apply.notebook(uid)?.let { nb ->
                        val before = restore.pagesOfNotebook(nb.id)
                        restore.rekeyNotebook(nb.id)
                        restore.rekeyPagesOfNotebook(nb.id)
                        restore.rekeyElementsOfNotebook(nb.id)
                        restore.rekeyTagsOfNotebook(nb.id)
                        restore.rekeyLinksOfNotebook(nb.id)
                        restore.rekeyRecordingsOfNotebook(nb.id)
                        for (p in before) rekeyLayers(p.id, p.uid)
                        revived++
                    }
                    SyncKind.PAGE -> apply.page(uid)?.let { p ->
                        rekeyLayers(p.id, p.uid)
                        restore.rekeyPage(p.id)
                        restore.rekeyElementsOfPage(p.id)
                        restore.rekeyTagsOfPage(p.id)
                        restore.rekeyLinksOfPage(p.id)
                        revived++
                    }
                    SyncKind.ELEMENT -> apply.element(uid)?.let { restore.rekeyElement(it.id); revived++ }
                    SyncKind.TAG -> apply.tag(uid)?.let { restore.rekeyTag(it.id); revived++ }
                    SyncKind.FOLDER -> apply.folder(uid)?.let { restore.rekeyFolder(it.id); revived++ }
                    SyncKind.LINK -> apply.link(uid)?.let { restore.rekeyLink(it.id); revived++ }
                    SyncKind.LAYER -> apply.layer(uid)?.let { restore.rekeyLayer(it.id); revived++ }
                    SyncKind.RECORDING -> apply.recording(uid)?.let { restore.rekeyRecording(it.id); revived++ }
                    SyncKind.TEMPLATE -> apply.template(uid)?.let {
                        restore.rekeyTemplate(it.id, com.gabi.gabnote.data.entity.newUid())
                        revived++
                    }
                }
                // El uid viejo queda como lápida: si algo suyo llega tarde, se descarta.
                oldUids += TombstoneEntity(uid, kind, now)
            }
            sync.insertTombstones(oldUids)
            fixPrincipals()

            // 2) Lo que se creó después del backup (en cualquier dispositivo): se borra en la nube.
            val candidates = upserted.filterKeys { it !in deleted }
            val known = HashSet<String>()
            for (chunk in candidates.keys.chunked(CHUNK)) known += restore.knownUids(chunk)
            val extra = candidates.filterKeys { it !in known }
            sync.insertTombstones(extra.map { (uid, kind) -> TombstoneEntity(uid, kind, now) })
            sync.insertOutbox(extra.map { (uid, kind) -> SyncOutboxEntity(kind = kind, uid = uid, op = SyncOp.DELETE, createdAt = now) })

            // 3) Lo que la nube cambió después y el backup tiene: gana el backup.
            val changed = candidates.filterKeys { it in known }
            for (chunk in changed.filterValues { it == SyncKind.NOTEBOOK }.keys.chunked(CHUNK)) restore.touchNotebooks(chunk, now)
            for (chunk in changed.filterValues { it == SyncKind.PAGE }.keys.chunked(CHUNK)) restore.touchPages(chunk, now)
            for (chunk in changed.filterValues { it == SyncKind.FOLDER }.keys.chunked(CHUNK)) restore.touchFolders(chunk, now)
            for (chunk in changed.filterValues { it == SyncKind.TEMPLATE }.keys.chunked(CHUNK)) restore.touchTemplates(chunk, now)
            for (chunk in changed.filterValues { it == SyncKind.LINK }.keys.chunked(CHUNK)) restore.touchLinks(chunk, now)
            for (chunk in changed.filterValues { it == SyncKind.LAYER }.keys.chunked(CHUNK)) restore.touchLayers(chunk, now)

            // 4) Todo lo del backup se vuelve a subir (con sus archivos) y el cursor salta al final.
            sync.seedAll(now)
            sync.seedAllFiles(now)
            apply.putState(SyncStateEntity(SyncApplier.CURSOR_KEY, cursor.encode()))

            Log.i(SyncManager.TAG, "Backup restaurado en la nube: $revived recuperados, ${extra.size} borrados")
            Result(revived, extra.size)
        }
    }

    /**
     * Etapa 29a: las capas de una hoja que vuelve con uid nuevo. La Principal tiene que quedar con
     * el uid que corresponde al uid nuevo de la hoja; las demás, con uid nuevos cualquiera.
     */
    private suspend fun rekeyLayers(pageId: Long, oldPageUid: String) {
        val restore = db.restoreDao()
        val principal = db.syncApplyDao().layer(com.gabi.gabnote.data.entity.LayerEntity.principalUid(oldPageUid))?.id
        for (id in restore.layerIdsOfPage(pageId)) restore.rekeyLayer(id)
        // Se llama antes de rekeyPage (PAGE) o después de rekeyNotebook (NOTEBOOK): se arregla al final.
        pendingPrincipal += pageId to principal
    }

    private val pendingPrincipal = ArrayList<Pair<Long, Long?>>()

    private suspend fun fixPrincipals() {
        val restore = db.restoreDao()
        for ((pageId, layerId) in pendingPrincipal) {
            val newUid = restore.pageUid(pageId) ?: continue
            if (layerId != null) restore.setLayerUid(layerId, com.gabi.gabnote.data.entity.LayerEntity.principalUid(newUid))
        }
        pendingPrincipal.clear()
    }

    private companion object {
        const val CHUNK = 900
    }
}
