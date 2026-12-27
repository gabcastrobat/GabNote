package com.gabi.gabnote.data.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.gabi.gabnote.data.entity.ElementEntity
import com.gabi.gabnote.data.entity.ElementType
import com.gabi.gabnote.data.entity.ImageDataEntity
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.entity.TapeDataEntity
import com.gabi.gabnote.data.entity.TextDataEntity
import com.gabi.gabnote.data.entity.NotebookEntity
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.entity.StrokeDataEntity
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncOutboxEntity
import com.gabi.gabnote.data.entity.TombstoneEntity
import com.gabi.gabnote.data.entity.FileOutboxEntity
import com.gabi.gabnote.sync.FileKind
import kotlinx.coroutines.flow.Flow

/** Un cuaderno para la lista de inicio, con su cantidad de hojas. */
class NotebookSummary(
    val id: Long,
    val title: String,
    val coverColor: Int,
    val updatedAt: Long,
    val pageCount: Int,
    /** Hecho con un PDF. */
    val isPdf: Boolean,
    val createdAt: Long = 0,
    /** Etapa 24: carpeta (null = raíz) y estrella. */
    val folderId: Long? = null,
    val favorite: Boolean = false,
    /** Etapa 27: hoja continua. */
    val continuous: Boolean = false,
    /** Etapa 28: id global (para enlazar a este cuaderno). */
    val uid: String = "",
)

@Dao
interface NotebookDao {
    @Query(
        "SELECT n.id, n.title, n.coverColor, n.updatedAt, " +
            "(SELECT COUNT(*) FROM page p WHERE p.notebookId = n.id) AS pageCount, " +
            "(n.pdfFile IS NOT NULL) AS isPdf, n.createdAt, " +
            // Una carpeta que ya no existe (borrada en otro dispositivo) cuenta como raíz.
            "(SELECT f.id FROM folder f WHERE f.id = n.folderId) AS folderId, n.favorite, n.continuous, n.uid " +
            "FROM notebook n ORDER BY n.sortOrder"
    )
    fun observeSummaries(): Flow<List<NotebookSummary>>

    @Query("SELECT * FROM notebook WHERE id = :id")
    suspend fun get(id: Long): NotebookEntity?

    @Query("SELECT pdfFile FROM notebook WHERE pdfFile IS NOT NULL")
    suspend fun allPdfFiles(): List<String>

    /** Cuántos cuadernos usan esa copia del PDF (con nombre por hash, dos cuadernos pueden compartirla). */
    @Query("SELECT COUNT(*) FROM notebook WHERE pdfFile = :file")
    suspend fun countUsingPdf(file: String): Int

    /** Etapa 37: el cuaderno más reciente hecho con esa copia del PDF (para volver a él). */
    @Query("SELECT id FROM notebook WHERE pdfFile = :file ORDER BY updatedAt DESC, id DESC LIMIT 1")
    suspend fun latestUsingPdf(file: String): Long?

    @Query("SELECT uid FROM notebook WHERE id = :id")
    suspend fun uidOf(id: Long): String?

    @Query("SELECT COALESCE(MIN(sortOrder), 0) FROM notebook")
    suspend fun minSortOrder(): Int

    @Insert
    suspend fun insert(notebook: NotebookEntity): Long

    @Query("UPDATE notebook SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: Long, title: String, now: Long)

    @Query("UPDATE notebook SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    // ---- Carpetas y favoritos (Etapa 24) -------------------------------------------------------

    @Query("UPDATE notebook SET folderId = :folderId, updatedAt = :now WHERE id = :id")
    suspend fun setFolder(id: Long, folderId: Long?, now: Long)

    @Query("UPDATE notebook SET favorite = :favorite, updatedAt = :now WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean, now: Long)

    @Query("UPDATE notebook SET continuous = :continuous, updatedAt = :now WHERE id = :id")
    suspend fun setContinuous(id: Long, continuous: Boolean, now: Long)

    @Query("SELECT id FROM notebook WHERE folderId = :folderId")
    suspend fun idsInFolder(folderId: Long): List<Long>

    /** Borra el cuaderno con todas sus hojas y elementos, en orden de hijos a padre. */
    @Transaction
    suspend fun deleteWithContent(id: Long) {
        deleteStrokeDataOf(id)
        deleteImageDataOf(id)
        deleteTapeDataOf(id)
        deleteTextDataOf(id)
        deleteTagsOf(id)
        deleteElementsOf(id)
        deletePagesOf(id)
        delete(id)
    }

    @Query(
        "DELETE FROM stroke_data WHERE elementId IN (SELECT e.id FROM element e " +
            "JOIN page p ON p.id = e.pageId WHERE p.notebookId = :notebookId)"
    )
    suspend fun deleteStrokeDataOf(notebookId: Long)

    @Query(
        "DELETE FROM image_data WHERE elementId IN (SELECT e.id FROM element e " +
            "JOIN page p ON p.id = e.pageId WHERE p.notebookId = :notebookId)"
    )
    suspend fun deleteImageDataOf(notebookId: Long)

    @Query(
        "DELETE FROM tape_data WHERE elementId IN (SELECT e.id FROM element e " +
            "JOIN page p ON p.id = e.pageId WHERE p.notebookId = :notebookId)"
    )
    suspend fun deleteTapeDataOf(notebookId: Long)

    @Query(
        "DELETE FROM text_data WHERE elementId IN (SELECT e.id FROM element e " +
            "JOIN page p ON p.id = e.pageId WHERE p.notebookId = :notebookId)"
    )
    suspend fun deleteTextDataOf(notebookId: Long)

    @Query("DELETE FROM tag WHERE notebookId = :notebookId")
    suspend fun deleteTagsOf(notebookId: Long)

    @Query("DELETE FROM element WHERE pageId IN (SELECT id FROM page WHERE notebookId = :notebookId)")
    suspend fun deleteElementsOf(notebookId: Long)

    @Query("DELETE FROM page WHERE notebookId = :notebookId")
    suspend fun deletePagesOf(notebookId: Long)

    @Query("DELETE FROM notebook WHERE id = :id")
    suspend fun delete(id: Long)
}

/** Capas (Etapa 29a). */
@Dao
interface LayerDao {
    @Query("SELECT * FROM layer WHERE pageId = :pageId ORDER BY sortOrder, id")
    fun observeForPage(pageId: Long): Flow<List<com.gabi.gabnote.data.entity.LayerEntity>>

    @Query("SELECT * FROM layer WHERE pageId = :pageId ORDER BY sortOrder, id")
    suspend fun forPage(pageId: Long): List<com.gabi.gabnote.data.entity.LayerEntity>

    @Query("SELECT * FROM layer WHERE id = :id")
    suspend fun get(id: Long): com.gabi.gabnote.data.entity.LayerEntity?

    @Query("SELECT * FROM layer WHERE uid = :uid")
    suspend fun byUid(uid: String): com.gabi.gabnote.data.entity.LayerEntity?

    @Insert
    suspend fun insert(layer: com.gabi.gabnote.data.entity.LayerEntity): Long

    @Query(
        "UPDATE layer SET name = :name, sortOrder = :sortOrder, visible = :visible, locked = :locked, " +
            "updatedAt = :now WHERE id = :id"
    )
    suspend fun update(id: Long, name: String, sortOrder: Int, visible: Boolean, locked: Boolean, now: Long)

    @Query("DELETE FROM layer WHERE id = :id")
    suspend fun delete(id: Long)

    /** La capa de cada elemento de la hoja (null = Principal). */
    @Query("SELECT id, layerId FROM element WHERE pageId = :pageId")
    suspend fun elementLayers(pageId: Long): List<ElementLayerRow>

    @Query("SELECT id FROM element WHERE layerId = :layerId")
    suspend fun elementsOf(layerId: Long): List<Long>

    /** Etapa 29b: cuántas capas ocultas hay en el cuaderno (para preguntar al exportar). */
    @Query("SELECT COUNT(*) FROM layer JOIN page ON page.id = layer.pageId WHERE page.notebookId = :notebookId AND layer.visible = 0")
    suspend fun hiddenInNotebook(notebookId: Long): Int
}

class ElementLayerRow(val id: Long, val layerId: Long?)

class ElementAudioRow(val id: Long, val audioUid: String, val audioMs: Long)

/** Grabaciones de audio (Etapa 30a). */
@Dao
interface RecordingDao {
    @Query("SELECT * FROM recording WHERE notebookId = :notebookId ORDER BY createdAt DESC, id DESC")
    fun observeForNotebook(notebookId: Long): Flow<List<com.gabi.gabnote.data.entity.RecordingEntity>>

    @Query("SELECT * FROM recording WHERE id = :id")
    suspend fun get(id: Long): com.gabi.gabnote.data.entity.RecordingEntity?

    @Insert
    suspend fun insert(recording: com.gabi.gabnote.data.entity.RecordingEntity): Long

    @Query("DELETE FROM recording WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT file FROM recording")
    suspend fun allFiles(): List<String>
}

/** Enlaces (Etapa 28). */
@Dao
interface LinkDao {
    @Query("SELECT COUNT(*) FROM link WHERE pageId = :pageId")
    suspend fun countOnPage(pageId: Long): Int

    @Query("SELECT * FROM link WHERE pageId = :pageId ORDER BY createdAt")
    fun observeForPage(pageId: Long): Flow<List<com.gabi.gabnote.data.entity.LinkEntity>>

    @Query("SELECT * FROM link WHERE id = :id")
    suspend fun get(id: Long): com.gabi.gabnote.data.entity.LinkEntity?

    @Query("SELECT * FROM link WHERE pageId = :pageId ORDER BY createdAt")
    suspend fun forPage(pageId: Long): List<com.gabi.gabnote.data.entity.LinkEntity>

    @Insert
    suspend fun insert(link: com.gabi.gabnote.data.entity.LinkEntity): Long

    @Query("UPDATE link SET type = :type, target = :target, updatedAt = :now WHERE id = :id")
    suspend fun update(id: Long, type: com.gabi.gabnote.data.entity.LinkType, target: String, now: Long)

    @Query("DELETE FROM link WHERE id = :id")
    suspend fun delete(id: Long)

    /** Hoja (por uid) a la que lleva un enlace: su cuaderno y su id. */
    @Query("SELECT * FROM page WHERE uid = :uid")
    suspend fun pageByUid(uid: String): PageEntity?

    @Query("SELECT * FROM notebook WHERE uid = :uid")
    suspend fun notebookByUid(uid: String): NotebookEntity?
}

/** Plantillas propias (Etapa 26). */
@Dao
interface TemplateDao {
    @Query("SELECT * FROM template ORDER BY createdAt, name")
    fun observeAll(): Flow<List<com.gabi.gabnote.data.entity.TemplateEntity>>

    @Query("SELECT * FROM template WHERE id = :id")
    suspend fun get(id: String): com.gabi.gabnote.data.entity.TemplateEntity?

    @Insert
    suspend fun insertAll(rows: List<com.gabi.gabnote.data.entity.TemplateEntity>)

    @Query("UPDATE template SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, name: String, now: Long)

    @Query("DELETE FROM template WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT file FROM template")
    suspend fun allFiles(): List<String>
}

/** Carpetas de la biblioteca (Etapa 24). */
@Dao
interface FolderDao {
    @Query("SELECT * FROM folder ORDER BY sortOrder, name")
    fun observeAll(): Flow<List<com.gabi.gabnote.data.entity.FolderEntity>>

    @Query("SELECT * FROM folder WHERE id = :id")
    suspend fun get(id: Long): com.gabi.gabnote.data.entity.FolderEntity?

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM folder")
    suspend fun maxSortOrder(): Int

    @Insert
    suspend fun insert(folder: com.gabi.gabnote.data.entity.FolderEntity): Long

    @Query("UPDATE folder SET name = :name, color = :color, updatedAt = :now WHERE id = :id")
    suspend fun update(id: Long, name: String, color: Int, now: Long)

    @Query("DELETE FROM folder WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PageDao {
    /** En orden; si dos hojas tienen la misma posición (llegadas de dos dispositivos), decide el uid. */
    @Query("SELECT * FROM page WHERE notebookId = :notebookId ORDER BY position, uid")
    suspend fun pagesOf(notebookId: Long): List<PageEntity>

    /** Posición de la última hoja, o null si el cuaderno no tiene hojas. */
    @Query("SELECT MAX(position) FROM page WHERE notebookId = :notebookId")
    suspend fun maxPosition(notebookId: Long): Double?

    @Query("SELECT uid FROM page WHERE id = :id")
    suspend fun uidOf(id: Long): String?

    @Insert
    suspend fun insert(page: PageEntity): Long

    @Insert
    suspend fun insertAll(pages: List<PageEntity>)

    /** Etapa 27: la hoja continua creció. */
    @Query("UPDATE page SET heightPt = :height, updatedAt = :now WHERE id = :id")
    suspend fun setHeight(id: Long, height: Float, now: Long)

    @Query("UPDATE page SET templateId = :templateId, updatedAt = :now WHERE id = :id")
    suspend fun setTemplate(id: Long, templateId: String, now: Long)

    @Query("UPDATE page SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    @Query("SELECT id FROM page")
    suspend fun allIds(): List<Long>

    // ---- Acciones del panel de hojas (Etapa 20b) ------------------------------------------

    @Query("SELECT * FROM page WHERE id = :id")
    suspend fun get(id: Long): PageEntity?

    @Query("UPDATE page SET position = :position, updatedAt = :now WHERE id = :id")
    suspend fun setPosition(id: Long, position: Double, now: Long)

    @Query("DELETE FROM stroke_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun deleteStrokeDataOf(pageId: Long)

    @Query("DELETE FROM image_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun deleteImageDataOf(pageId: Long)

    @Query("DELETE FROM tape_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun deleteTapeDataOf(pageId: Long)

    @Query("DELETE FROM text_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun deleteTextDataOf(pageId: Long)

    @Query("DELETE FROM tag WHERE pageId = :pageId")
    suspend fun deleteTagsOf(pageId: Long)

    @Query("DELETE FROM element WHERE pageId = :pageId")
    suspend fun deleteElementsOf(pageId: Long)

    @Query("DELETE FROM page WHERE id = :id")
    suspend fun delete(id: Long)

    /** Borra la hoja con sus elementos y etiquetas, de hijos a padre. */
    @Transaction
    suspend fun deleteWithContent(id: Long) {
        deleteStrokeDataOf(id)
        deleteImageDataOf(id)
        deleteTapeDataOf(id)
        deleteTextDataOf(id)
        deleteTagsOf(id)
        deleteElementsOf(id)
        delete(id)
    }
}

/** Un trazo leído de la base: columnas de element + stroke_data. */
class StrokeRow(
    val id: Long,
    val type: ElementType,
    val zIndex: Int,
    val brushFamily: String,
    val colorArgb: Int,
    val size: Float,
    val epsilon: Float,
    val inputs: ByteArray,
)

/** Una foto o sticker leído de la base: columnas de element + image_data. */
class ImageRow(
    val id: Long,
    val type: ElementType,
    val zIndex: Int,
    @Embedded val data: ImageDataEntity,
)

/** Una cinta leída de la base: columnas de element + tape_data. */
class TapeRow(
    val id: Long,
    val zIndex: Int,
    @Embedded val data: TapeDataEntity,
)

/** Un texto leído de la base: columnas de element + text_data. */
class TextRow(
    val id: Long,
    val zIndex: Int,
    @Embedded val data: TextDataEntity,
)

@Dao
interface ElementDao {
    /** Etapa 36: cuántos elementos tiene la hoja (para quitar hojas que quedaron en blanco). */
    @Query("SELECT COUNT(*) FROM element WHERE pageId = :pageId")
    suspend fun countOnPage(pageId: Long): Int

    /** Etapa 30b: el momento de la grabación de cada trazo de la hoja que lo tiene. */
    @Query("SELECT id, audioUid, audioMs FROM element WHERE pageId = :pageId AND audioUid IS NOT NULL AND audioMs IS NOT NULL")
    suspend fun audioOfPage(pageId: Long): List<ElementAudioRow>

    @Query(
        "SELECT e.id, e.zIndex, x.* FROM element e JOIN text_data x ON x.elementId = e.id " +
            "WHERE e.pageId = :pageId"
    )
    suspend fun textsForPage(pageId: Long): List<TextRow>

    @Insert
    suspend fun insertTextData(data: List<TextDataEntity>)

    @Query("DELETE FROM text_data WHERE elementId IN (:ids)")
    suspend fun deleteTextData(ids: List<Long>)

    @Query(
        "SELECT e.id, e.type, e.zIndex, s.brushFamily, s.colorArgb, s.size, s.epsilon, s.inputs " +
            "FROM element e JOIN stroke_data s ON s.elementId = e.id " +
            "WHERE e.pageId = :pageId ORDER BY e.zIndex, e.id"
    )
    suspend fun strokesForPage(pageId: Long): List<StrokeRow>

    @Query(
        "SELECT e.id, e.type, e.zIndex, i.* FROM element e JOIN image_data i ON i.elementId = e.id " +
            "WHERE e.pageId = :pageId"
    )
    suspend fun imagesForPage(pageId: Long): List<ImageRow>

    @Query(
        "SELECT e.id, e.zIndex, t.* FROM element e JOIN tape_data t ON t.elementId = e.id " +
            "WHERE e.pageId = :pageId"
    )
    suspend fun tapesForPage(pageId: Long): List<TapeRow>

    @Query("SELECT file FROM image_data")
    suspend fun allImageFiles(): List<String>

    // Filas completas de una hoja, para duplicarla (Etapa 20b).
    @Query("SELECT * FROM element WHERE pageId = :pageId")
    suspend fun elementsOfPage(pageId: Long): List<ElementEntity>

    @Query("SELECT * FROM stroke_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun strokeDataOfPage(pageId: Long): List<StrokeDataEntity>

    @Query("SELECT * FROM image_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun imageDataOfPage(pageId: Long): List<ImageDataEntity>

    @Query("SELECT * FROM tape_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun tapeDataOfPage(pageId: Long): List<TapeDataEntity>

    @Query("SELECT * FROM text_data WHERE elementId IN (SELECT id FROM element WHERE pageId = :pageId)")
    suspend fun textDataOfPage(pageId: Long): List<TextDataEntity>

    @Query("SELECT COALESCE(MAX(id), 0) FROM element")
    suspend fun maxId(): Long

    @Query("SELECT uid FROM element WHERE id IN (:ids)")
    suspend fun uidsOf(ids: List<Long>): List<String>

    @Insert
    suspend fun insertElements(elements: List<ElementEntity>)

    @Insert
    suspend fun insertStrokeData(data: List<StrokeDataEntity>)

    @Insert
    suspend fun insertImageData(data: List<ImageDataEntity>)

    @Insert
    suspend fun insertTapeData(data: List<TapeDataEntity>)

    @Query("DELETE FROM stroke_data WHERE elementId IN (:ids)")
    suspend fun deleteStrokeData(ids: List<Long>)

    @Query("DELETE FROM image_data WHERE elementId IN (:ids)")
    suspend fun deleteImageData(ids: List<Long>)

    @Query("DELETE FROM tape_data WHERE elementId IN (:ids)")
    suspend fun deleteTapeData(ids: List<Long>)

    @Query("DELETE FROM element WHERE id IN (:ids)")
    suspend fun deleteElements(ids: List<Long>)

    /** Aplica un cambio de la hoja de una sola vez (todo o nada). */
    @Transaction
    suspend fun applyChange(
        removedIds: List<Long>,
        elements: List<ElementEntity>,
        strokes: List<StrokeDataEntity>,
        images: List<ImageDataEntity>,
        tapes: List<TapeDataEntity>,
        texts: List<TextDataEntity>,
    ) {
        if (removedIds.isNotEmpty()) {
            deleteStrokeData(removedIds)
            deleteImageData(removedIds)
            deleteTapeData(removedIds)
            deleteTextData(removedIds)
            deleteElements(removedIds)
        }
        if (elements.isNotEmpty()) {
            insertElements(elements)
            if (strokes.isNotEmpty()) insertStrokeData(strokes)
            if (images.isNotEmpty()) insertImageData(images)
            if (tapes.isNotEmpty()) insertTapeData(tapes)
            if (texts.isNotEmpty()) insertTextData(texts)
        }
    }
}

@Dao
interface TagDao {
    @Query("SELECT COUNT(*) FROM tag WHERE pageId = :pageId")
    suspend fun countOnPage(pageId: Long): Int

    @Query("SELECT * FROM tag WHERE notebookId = :notebookId ORDER BY createdAt")
    fun observeForNotebook(notebookId: Long): Flow<List<TagEntity>>

    @Insert
    suspend fun insert(tag: TagEntity): Long

    @Query("DELETE FROM tag WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT uid FROM tag WHERE id = :id")
    suspend fun uidOf(id: Long): String?

    @Query("SELECT * FROM tag WHERE id = :id")
    suspend fun get(id: Long): TagEntity?

    @Query("SELECT thumbFile FROM tag WHERE thumbFile IS NOT NULL")
    suspend fun allThumbFiles(): List<String>

    /** Todas las etiquetas, con su cuaderno y el número de su hoja (Etapa 25a, búsqueda). */
    @Query(
        "SELECT t.*, n.title AS notebookTitle, " +
            "(SELECT COUNT(*) FROM page p2 WHERE p2.notebookId = p.notebookId AND " +
            "(p2.position < p.position OR (p2.position = p.position AND p2.uid < p.uid))) + 1 AS pageNumber " +
            "FROM tag t JOIN page p ON p.id = t.pageId JOIN notebook n ON n.id = t.notebookId ORDER BY t.name"
    )
    fun observeAllForSearch(): Flow<List<TagSearchRow>>
}

/** Etiqueta para la búsqueda de la biblioteca. */
class TagSearchRow(@Embedded val tag: TagEntity, val notebookTitle: String, val pageNumber: Int)

/**
 * Outbox y lápidas (Etapa 15). Se llama siempre dentro de la misma transacción que el cambio
 * local, para que nunca quede un cambio sin su registro (ni un registro sin su cambio).
 */
@Dao
interface SyncDao {
    /** Un cambio nuevo de la misma fila reemplaza al pendiente (y queda al final de la cola). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOutbox(rows: List<SyncOutboxEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTombstones(rows: List<TombstoneEntity>)

    @Query("SELECT * FROM sync_outbox ORDER BY id LIMIT :limit")
    suspend fun pendingOutbox(limit: Int): List<SyncOutboxEntity>

    @Query("SELECT COUNT(*) FROM sync_outbox")
    suspend fun outboxCount(): Int

    @Query("SELECT * FROM tombstone WHERE uid = :uid")
    suspend fun tombstone(uid: String): TombstoneEntity?

    // ---- Etapa 44: lápidas viejas que ya no hacen falta ---------------------------------------
    // Se pueden quitar si son anteriores a [before], su borrado ya subió (no queda en el outbox) y
    // nada de lo bajado que espera aplicarse (sync_inbox) las menciona. La nube guarda sus propias
    // lápidas para siempre y rechaza lo que llegue para un uid borrado: no hay forma de que vuelva.

    @Query("SELECT COUNT(*) FROM tombstone")
    suspend fun tombstoneCount(): Int

    @Query(
        "SELECT COUNT(*) FROM tombstone t WHERE t.deletedAt < :before " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o WHERE o.uid = t.uid) " +
            "AND NOT EXISTS (SELECT 1 FROM sync_inbox i WHERE instr(i.body, t.uid) > 0)"
    )
    suspend fun purgeableTombstones(before: Long): Int

    @Query(
        "DELETE FROM tombstone WHERE deletedAt < :before " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o WHERE o.uid = tombstone.uid) " +
            "AND NOT EXISTS (SELECT 1 FROM sync_inbox i WHERE instr(i.body, tombstone.uid) > 0)"
    )
    suspend fun purgeTombstones(before: Long): Int

    @Query("SELECT * FROM sync_outbox WHERE kind = :kind AND uid = :uid")
    suspend fun outboxFor(kind: SyncKind, uid: String): SyncOutboxEntity?

    @Query("SELECT COUNT(*) FROM sync_outbox")
    fun observeOutboxCount(): Flow<Int>

    /** Quita solo esas filas: si una fila cambió mientras se subía, tiene otro id y se queda. */
    @Query("DELETE FROM sync_outbox WHERE id IN (:ids)")
    suspend fun deleteOutbox(ids: List<Long>)

    // ---- Lo que se sube, leído por uid con los uid de sus padres ----------------------------

    /** Con el uid de su carpeta (null si está en la raíz o la carpeta ya no existe). */
    @Query(
        "SELECT n.*, f.uid AS folderUid FROM notebook n LEFT JOIN folder f ON f.id = n.folderId " +
            "WHERE n.uid IN (:uids)"
    )
    suspend fun notebooksByUid(uids: List<String>): List<NotebookSyncRow>

    @Query("SELECT * FROM folder WHERE uid IN (:uids)")
    suspend fun foldersByUid(uids: List<String>): List<com.gabi.gabnote.data.entity.FolderEntity>

    @Query("SELECT * FROM template WHERE id IN (:ids)")
    suspend fun templatesById(ids: List<String>): List<com.gabi.gabnote.data.entity.TemplateEntity>

    @Query(
        "SELECT l.*, p.uid AS pageUid, n.uid AS notebookUid FROM link l " +
            "JOIN page p ON p.id = l.pageId JOIN notebook n ON n.id = p.notebookId WHERE l.uid IN (:uids)"
    )
    suspend fun linksByUid(uids: List<String>): List<LinkSyncRow>

    @Query(
        "SELECT p.*, n.uid AS notebookUid FROM page p JOIN notebook n ON n.id = p.notebookId " +
            "WHERE p.uid IN (:uids)"
    )
    suspend fun pagesByUid(uids: List<String>): List<PageSyncRow>

    @Query(
        "SELECT e.*, p.uid AS pageUid, n.uid AS notebookUid, ly.uid AS layerUid FROM element e " +
            "JOIN page p ON p.id = e.pageId JOIN notebook n ON n.id = p.notebookId " +
            "LEFT JOIN layer ly ON ly.id = e.layerId WHERE e.uid IN (:uids)"
    )
    suspend fun elementsByUid(uids: List<String>): List<ElementSyncRow>

    @Query(
        "SELECT ly.*, p.uid AS pageUid, n.uid AS notebookUid FROM layer ly " +
            "JOIN page p ON p.id = ly.pageId JOIN notebook n ON n.id = p.notebookId WHERE ly.uid IN (:uids)"
    )
    suspend fun layersByUid(uids: List<String>): List<LayerSyncRow>

    @Query(
        "SELECT t.*, p.uid AS pageUid, n.uid AS notebookUid FROM tag t " +
            "JOIN page p ON p.id = t.pageId JOIN notebook n ON n.id = t.notebookId WHERE t.uid IN (:uids)"
    )
    suspend fun tagsByUid(uids: List<String>): List<TagSyncRow>

    @Query("SELECT r.*, n.uid AS notebookUid FROM recording r JOIN notebook n ON n.id = r.notebookId WHERE r.uid IN (:uids)")
    suspend fun recordingsByUid(uids: List<String>): List<RecordingSyncRow>

    @Query("SELECT * FROM stroke_data WHERE elementId IN (:ids)")
    suspend fun strokeData(ids: List<Long>): List<StrokeDataEntity>

    @Query("SELECT * FROM image_data WHERE elementId IN (:ids)")
    suspend fun imageData(ids: List<Long>): List<ImageDataEntity>

    @Query("SELECT * FROM tape_data WHERE elementId IN (:ids)")
    suspend fun tapeData(ids: List<Long>): List<TapeDataEntity>

    @Query("SELECT * FROM text_data WHERE elementId IN (:ids)")
    suspend fun textData(ids: List<Long>): List<TextDataEntity>

    @Query("SELECT * FROM tombstone WHERE uid IN (:uids)")
    suspend fun tombstonesByUid(uids: List<String>): List<TombstoneEntity>

    // ---- Carga inicial: todo lo que existe entra al outbox (sin pisar borrados pendientes) ----

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'FOLDER', uid, 'UPSERT', :now FROM folder ORDER BY id")
    suspend fun seedFolders(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'TEMPLATE', id, 'UPSERT', :now FROM template ORDER BY createdAt")
    suspend fun seedTemplates(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'NOTEBOOK', uid, 'UPSERT', :now FROM notebook ORDER BY id")
    suspend fun seedNotebooks(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'PAGE', uid, 'UPSERT', :now FROM page ORDER BY notebookId, position")
    suspend fun seedPages(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'ELEMENT', uid, 'UPSERT', :now FROM element ORDER BY pageId, zIndex, id")
    suspend fun seedElements(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'TAG', uid, 'UPSERT', :now FROM tag ORDER BY id")
    suspend fun seedTags(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'LINK', uid, 'UPSERT', :now FROM link ORDER BY id")
    suspend fun seedLinks(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'LAYER', uid, 'UPSERT', :now FROM layer ORDER BY id")
    suspend fun seedLayers(now: Long)

    @Query("INSERT OR IGNORE INTO sync_outbox (kind, uid, op, createdAt) SELECT 'RECORDING', uid, 'UPSERT', :now FROM recording ORDER BY id")
    suspend fun seedRecordings(now: Long)

    // ---- Archivos pendientes de subir (Etapa 17) ----------------------------------------------

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFiles(rows: List<FileOutboxEntity>)

    @Query("SELECT * FROM file_outbox WHERE kind IN (:kinds) ORDER BY createdAt LIMIT :limit")
    suspend fun pendingFiles(kinds: List<FileKind>, limit: Int): List<FileOutboxEntity>

    @Query("DELETE FROM file_outbox WHERE kind = :kind AND name = :name")
    suspend fun deleteFile(kind: FileKind, name: String)

    @Query("SELECT COUNT(*) FROM file_outbox WHERE kind IN (:kinds)")
    suspend fun fileCount(kinds: List<FileKind>): Int

    @Query("SELECT COUNT(*) FROM file_outbox")
    fun observeFileCount(): Flow<Int>

    @Query("SELECT name FROM file_outbox")
    suspend fun allPendingFileNames(): List<String>

    /** ¿Alguna fila usa todavía este archivo? */
    @Query(
        "SELECT (SELECT COUNT(*) FROM image_data WHERE file = :name) + " +
            "(SELECT COUNT(*) FROM tag WHERE thumbFile = :name) + " +
            "(SELECT COUNT(*) FROM notebook WHERE pdfFile = :name) + " +
            "(SELECT COUNT(*) FROM template WHERE file = :name) + " +
            "(SELECT COUNT(*) FROM recording WHERE file = :name)"
    )
    suspend fun fileReferences(name: String): Int

    @Query("INSERT OR IGNORE INTO file_outbox (kind, name, createdAt) SELECT DISTINCT 'MEDIA', file, :now FROM image_data")
    suspend fun seedMediaFiles(now: Long)

    @Query("INSERT OR IGNORE INTO file_outbox (kind, name, createdAt) SELECT DISTINCT 'TAGS', thumbFile, :now FROM tag WHERE thumbFile IS NOT NULL")
    suspend fun seedTagFiles(now: Long)

    @Query("INSERT OR IGNORE INTO file_outbox (kind, name, createdAt) SELECT DISTINCT 'TEMPLATES', file, :now FROM template")
    suspend fun seedTemplateFiles(now: Long)

    @Query("INSERT OR IGNORE INTO file_outbox (kind, name, createdAt) SELECT DISTINCT 'RECORDINGS', file, :now FROM recording")
    suspend fun seedRecordingFiles(now: Long)

    @Query("INSERT OR IGNORE INTO file_outbox (kind, name, createdAt) SELECT DISTINCT 'PDF', pdfFile, :now FROM notebook WHERE pdfFile IS NOT NULL")
    suspend fun seedPdfFiles(now: Long)

    @Transaction
    suspend fun seedAllFiles(now: Long) {
        seedMediaFiles(now)
        seedTagFiles(now)
        seedPdfFiles(now)
        seedTemplateFiles(now)
        seedRecordingFiles(now)
    }

    @Transaction
    suspend fun seedAll(now: Long) {
        // Las carpetas primero: un cuaderno que llega a otro dispositivo espera a su carpeta.
        seedFolders(now)
        seedTemplates(now)
        seedNotebooks(now)
        seedPages(now)
        // Las capas antes que los elementos: un elemento que llega espera a su capa.
        seedLayers(now)
        seedElements(now)
        seedTags(now)
        seedLinks(now)
        seedRecordings(now)
    }
}

/** Cuaderno con el uid de su carpeta, para subirlo (Etapa 24). */
class NotebookSyncRow(@Embedded val notebook: NotebookEntity, val folderUid: String?)

/** Enlace con los uid de su hoja y su cuaderno, para subirlo (Etapa 28). */
class LinkSyncRow(@Embedded val link: com.gabi.gabnote.data.entity.LinkEntity, val pageUid: String, val notebookUid: String)

/** Hoja con el uid de su cuaderno, para subirla. */
class PageSyncRow(@Embedded val page: PageEntity, val notebookUid: String)

/** Elemento con los uid de su hoja, su cuaderno y su capa (null = Principal), para subirlo. */
class ElementSyncRow(@Embedded val element: ElementEntity, val pageUid: String, val notebookUid: String, val layerUid: String?)

/** Capa con los uid de su hoja y su cuaderno, para subirla (Etapa 29a). */
class LayerSyncRow(@Embedded val layer: com.gabi.gabnote.data.entity.LayerEntity, val pageUid: String, val notebookUid: String)

/** Grabación con el uid de su cuaderno, para subirla (Etapa 30a). */
class RecordingSyncRow(@Embedded val recording: com.gabi.gabnote.data.entity.RecordingEntity, val notebookUid: String)

/** Etiqueta con los uid de su hoja y su cuaderno, para subirla. */
class TagSyncRow(@Embedded val tag: TagEntity, val pageUid: String, val notebookUid: String)
