package com.gabi.gabnote.data.dao

import androidx.room.Dao
import androidx.room.Query
import com.gabi.gabnote.data.db.SQL_UUID

/**
 * Lo que necesita [com.gabi.gabnote.sync.RestoreReconciler] (Etapa 21) para dejar la nube igual
 * que un backup restaurado: dar uid nuevos a lo que la nube ya borró y marcar como más reciente
 * lo que la nube cambió después del backup.
 */
@Dao
interface RestoreDao {

    // ---- uid nuevos (un borrado en la nube es para siempre: lo que vuelve, vuelve con otro uid) ---

    @Query("UPDATE notebook SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyNotebook(id: Long)

    @Query("UPDATE page SET uid = $SQL_UUID WHERE notebookId = :notebookId")
    suspend fun rekeyPagesOfNotebook(notebookId: Long)

    @Query("UPDATE element SET uid = $SQL_UUID WHERE pageId IN (SELECT id FROM page WHERE notebookId = :notebookId)")
    suspend fun rekeyElementsOfNotebook(notebookId: Long)

    @Query("UPDATE tag SET uid = $SQL_UUID WHERE notebookId = :notebookId")
    suspend fun rekeyTagsOfNotebook(notebookId: Long)

    @Query("UPDATE page SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyPage(id: Long)

    @Query("UPDATE element SET uid = $SQL_UUID WHERE pageId = :pageId")
    suspend fun rekeyElementsOfPage(pageId: Long)

    @Query("UPDATE tag SET uid = $SQL_UUID WHERE pageId = :pageId")
    suspend fun rekeyTagsOfPage(pageId: Long)

    @Query("UPDATE element SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyElement(id: Long)

    @Query("UPDATE tag SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyTag(id: Long)

    @Query("UPDATE folder SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyFolder(id: Long)

    @Query("UPDATE link SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyLink(id: Long)

    @Query("UPDATE layer SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyLayer(id: Long)

    @Query("UPDATE recording SET uid = $SQL_UUID WHERE id = :id")
    suspend fun rekeyRecording(id: Long)

    @Query("UPDATE recording SET uid = $SQL_UUID WHERE notebookId = :notebookId")
    suspend fun rekeyRecordingsOfNotebook(notebookId: Long)

    @Query("UPDATE layer SET uid = :uid WHERE id = :id")
    suspend fun setLayerUid(id: Long, uid: String)

    @Query("SELECT id FROM layer WHERE pageId = :pageId")
    suspend fun layerIdsOfPage(pageId: Long): List<Long>

    @Query("SELECT id, uid FROM page WHERE notebookId = :notebookId")
    suspend fun pagesOfNotebook(notebookId: Long): List<PageUidRow>

    @Query("SELECT uid FROM page WHERE id = :id")
    suspend fun pageUid(id: Long): String?

    @Query("UPDATE layer SET updatedAt = :now WHERE uid IN (:uids) AND updatedAt < :now")
    suspend fun touchLayers(uids: List<String>, now: Long)

    @Query("UPDATE link SET uid = $SQL_UUID WHERE pageId = :pageId")
    suspend fun rekeyLinksOfPage(pageId: Long)

    @Query("UPDATE link SET uid = $SQL_UUID WHERE pageId IN (SELECT id FROM page WHERE notebookId = :notebookId)")
    suspend fun rekeyLinksOfNotebook(notebookId: Long)

    @Query("UPDATE link SET updatedAt = :now WHERE uid IN (:uids) AND updatedAt < :now")
    suspend fun touchLinks(uids: List<String>, now: Long)

    /** Plantilla con id nuevo; sus hojas la siguen usando (Etapa 26). */
    @androidx.room.Transaction
    suspend fun rekeyTemplate(old: String, new: String) {
        renameTemplateId(old, new)
        repointPages("img:$old", "img:$new")
    }

    @Query("UPDATE template SET id = :new WHERE id = :old")
    suspend fun renameTemplateId(old: String, new: String)

    @Query("UPDATE page SET templateId = :new WHERE templateId = :old")
    suspend fun repointPages(old: String, new: String)

    @Query("UPDATE template SET updatedAt = :now WHERE id IN (:ids) AND updatedAt < :now")
    suspend fun touchTemplates(ids: List<String>, now: Long)

    @Query("UPDATE folder SET updatedAt = :now WHERE uid IN (:uids) AND updatedAt < :now")
    suspend fun touchFolders(uids: List<String>, now: Long)

    // ---- El backup gana sobre los cambios de la nube posteriores -----------------------------

    @Query("UPDATE notebook SET updatedAt = :now WHERE uid IN (:uids) AND updatedAt < :now")
    suspend fun touchNotebooks(uids: List<String>, now: Long)

    @Query("UPDATE page SET updatedAt = :now WHERE uid IN (:uids) AND updatedAt < :now")
    suspend fun touchPages(uids: List<String>, now: Long)

    // ---- Lo que ya existe aquí ----------------------------------------------------------------

    @Query(
        "SELECT uid FROM notebook WHERE uid IN (:uids) UNION SELECT uid FROM page WHERE uid IN (:uids) " +
            "UNION SELECT uid FROM element WHERE uid IN (:uids) UNION SELECT uid FROM tag WHERE uid IN (:uids) " +
            "UNION SELECT uid FROM folder WHERE uid IN (:uids) UNION SELECT id FROM template WHERE id IN (:uids) " +
            "UNION SELECT uid FROM link WHERE uid IN (:uids) UNION SELECT uid FROM layer WHERE uid IN (:uids) " +
            "UNION SELECT uid FROM recording WHERE uid IN (:uids) " +
            "UNION SELECT uid FROM tombstone WHERE uid IN (:uids)"
    )
    suspend fun knownUids(uids: List<String>): List<String>
}

class PageUidRow(val id: Long, val uid: String)
