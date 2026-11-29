package com.gabi.gabnote.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.gabi.gabnote.data.entity.ElementEntity
import com.gabi.gabnote.data.entity.ImageDataEntity
import com.gabi.gabnote.data.entity.NotebookEntity
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.entity.StrokeDataEntity
import com.gabi.gabnote.data.entity.SyncInboxEntity
import com.gabi.gabnote.data.entity.SyncStateEntity
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.entity.TapeDataEntity
import com.gabi.gabnote.data.entity.TextDataEntity
import com.gabi.gabnote.data.entity.TombstoneEntity

/** Lo que llega de la nube (Etapa 18). Nada de esto escribe en el outbox: no se vuelve a subir. */
@Dao
interface SyncApplyDao {
    // ---- Inbox y cursor ------------------------------------------------------------------------

    @Insert
    suspend fun insertInbox(rows: List<SyncInboxEntity>)

    @Query("SELECT * FROM sync_inbox ORDER BY id")
    suspend fun inbox(): List<SyncInboxEntity>

    @Query("DELETE FROM sync_inbox WHERE id IN (:ids)")
    suspend fun deleteInbox(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM sync_inbox")
    suspend fun inboxCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putState(state: SyncStateEntity)

    @Query("SELECT value FROM sync_state WHERE `key` = :key")
    suspend fun state(key: String): String?

    // ---- Buscar por uid --------------------------------------------------------------------

    @Query("SELECT * FROM notebook WHERE uid = :uid")
    suspend fun notebook(uid: String): NotebookEntity?

    @Query("SELECT * FROM folder WHERE uid = :uid")
    suspend fun folder(uid: String): com.gabi.gabnote.data.entity.FolderEntity?

    @Query("SELECT * FROM template WHERE id = :id")
    suspend fun template(id: String): com.gabi.gabnote.data.entity.TemplateEntity?

    @Query("SELECT * FROM link WHERE uid = :uid")
    suspend fun link(uid: String): com.gabi.gabnote.data.entity.LinkEntity?

    @Query("SELECT * FROM layer WHERE uid = :uid")
    suspend fun layer(uid: String): com.gabi.gabnote.data.entity.LayerEntity?

    @Query("SELECT * FROM page WHERE uid = :uid")
    suspend fun page(uid: String): PageEntity?

    @Query("SELECT * FROM element WHERE uid = :uid")
    suspend fun element(uid: String): ElementEntity?

    @Query("SELECT * FROM tag WHERE uid = :uid")
    suspend fun tag(uid: String): TagEntity?

    @Query("SELECT COUNT(*) FROM tombstone WHERE uid IN (:uids)")
    suspend fun tombstonedCount(uids: List<String>): Int

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE kind = :kind AND uid = :uid AND op = 'UPSERT'")
    suspend fun pendingUpsert(kind: String, uid: String): Int

    // ---- Escribir lo que llegó ---------------------------------------------------------------

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTombstone(row: TombstoneEntity)

    @Insert
    suspend fun insertNotebook(row: NotebookEntity): Long

    @Query(
        "UPDATE notebook SET title = :title, coverColor = :coverColor, sortOrder = :sortOrder, " +
            "pdfFile = :pdfFile, folderId = :folderId, favorite = :favorite, continuous = :continuous, " +
            "updatedAt = MAX(updatedAt, :updatedAt) WHERE id = :id"
    )
    suspend fun updateNotebook(
        id: Long, title: String, coverColor: Int, sortOrder: Int, pdfFile: String?, folderId: Long?,
        favorite: Boolean, continuous: Boolean, updatedAt: Long,
    )

    // ---- Carpetas (Etapa 24) -------------------------------------------------------------------

    @Insert
    suspend fun insertFolder(row: com.gabi.gabnote.data.entity.FolderEntity): Long

    @Query(
        "UPDATE folder SET name = :name, color = :color, sortOrder = :sortOrder, " +
            "updatedAt = MAX(updatedAt, :updatedAt) WHERE id = :id"
    )
    suspend fun updateFolder(id: Long, name: String, color: Int, sortOrder: Int, updatedAt: Long)

    @Query("DELETE FROM folder WHERE id = :id")
    suspend fun deleteFolder(id: Long)

    // ---- Plantillas (Etapa 26) -----------------------------------------------------------------

    @Insert
    suspend fun insertTemplate(row: com.gabi.gabnote.data.entity.TemplateEntity)

    @Query(
        "UPDATE template SET name = :name, file = :file, width = :width, height = :height, " +
            "updatedAt = MAX(updatedAt, :updatedAt) WHERE id = :id"
    )
    suspend fun updateTemplate(id: String, name: String, file: String, width: Int, height: Int, updatedAt: Long)

    @Query("DELETE FROM template WHERE id = :id")
    suspend fun deleteTemplate(id: String)

    // ---- Enlaces (Etapa 28) --------------------------------------------------------------------

    @Insert
    suspend fun insertLink(row: com.gabi.gabnote.data.entity.LinkEntity)

    @Query(
        "UPDATE link SET \"left\" = :left, top = :top, \"right\" = :right, bottom = :bottom, type = :type, " +
            "target = :target, updatedAt = MAX(updatedAt, :updatedAt) WHERE id = :id"
    )
    suspend fun updateLink(
        id: Long, left: Float, top: Float, right: Float, bottom: Float,
        type: com.gabi.gabnote.data.entity.LinkType, target: String, updatedAt: Long,
    )

    @Query("DELETE FROM link WHERE id = :id")
    suspend fun deleteLink(id: Long)

    // ---- Capas (Etapa 29a) ---------------------------------------------------------------------

    @Insert
    suspend fun insertLayer(row: com.gabi.gabnote.data.entity.LayerEntity): Long

    @Query(
        "UPDATE layer SET name = :name, sortOrder = :sortOrder, visible = :visible, locked = :locked, " +
            "updatedAt = MAX(updatedAt, :updatedAt) WHERE id = :id"
    )
    suspend fun updateLayer(id: Long, name: String, sortOrder: Int, visible: Boolean, locked: Boolean, updatedAt: Long)

    @Query("DELETE FROM layer WHERE id = :id")
    suspend fun deleteLayer(id: Long)

    @Query("SELECT id FROM element WHERE layerId = :layerId")
    suspend fun elementIdsOfLayer(layerId: Long): List<Long>

    /** Sus cuadernos pasan a la raíz (sin subirlo: en la nube ya apuntan a una carpeta borrada). */
    @Query("UPDATE notebook SET folderId = NULL WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: Long)

    @Insert
    suspend fun insertPage(row: PageEntity): Long

    @Query(
        "UPDATE page SET position = :position, widthPt = :widthPt, heightPt = :heightPt, templateId = :templateId, " +
            "pdfPage = :pdfPage, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updatePage(id: Long, position: Double, widthPt: Float, heightPt: Float, templateId: String?, pdfPage: Int?, updatedAt: Long)

    @Insert
    suspend fun insertElement(row: ElementEntity)

    @Insert
    suspend fun insertStroke(row: StrokeDataEntity)

    @Insert
    suspend fun insertImage(row: ImageDataEntity)

    @Insert
    suspend fun insertTape(row: TapeDataEntity)

    @Insert
    suspend fun insertText(row: TextDataEntity)

    @Insert
    suspend fun insertTag(row: TagEntity)

    // ---- Borrar lo que se borró en otro dispositivo -----------------------------------------

    @Query("DELETE FROM sync_outbox WHERE uid = :uid")
    suspend fun dropOutbox(uid: String)

    @Query("DELETE FROM stroke_data WHERE elementId = :id")
    suspend fun deleteStroke(id: Long)

    @Query("DELETE FROM image_data WHERE elementId = :id")
    suspend fun deleteImage(id: Long)

    @Query("DELETE FROM tape_data WHERE elementId = :id")
    suspend fun deleteTape(id: Long)

    @Query("DELETE FROM text_data WHERE elementId = :id")
    suspend fun deleteText(id: Long)

    @Query("DELETE FROM element WHERE id = :id")
    suspend fun deleteElement(id: Long)

    @Query("DELETE FROM tag WHERE id = :id")
    suspend fun deleteTag(id: Long)

    @Query("SELECT id FROM element WHERE pageId = :pageId")
    suspend fun elementIdsOfPage(pageId: Long): List<Long>

    @Query("DELETE FROM tag WHERE pageId = :pageId")
    suspend fun deleteTagsOfPage(pageId: Long)

    @Query("DELETE FROM page WHERE id = :id")
    suspend fun deletePage(id: Long)

    // ---- Grabaciones (Etapa 30a) ----

    @Query("SELECT * FROM recording WHERE uid = :uid")
    suspend fun recording(uid: String): com.gabi.gabnote.data.entity.RecordingEntity?

    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun insertRecording(row: com.gabi.gabnote.data.entity.RecordingEntity)

    @Query("DELETE FROM recording WHERE id = :id")
    suspend fun deleteRecording(id: Long)
}

