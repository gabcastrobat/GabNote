package com.gabi.gabnote.data.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.entity.PageTextEntity
import kotlinx.coroutines.flow.Flow

/** Índice de lo escrito a mano (Etapa 25b). */
@Dao
interface PageTextDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: PageTextEntity)

    /** Hojas sin leer o que cambiaron desde que se leyeron (las más recientes primero). */
    @Query(
        "SELECT p.id FROM page p LEFT JOIN page_text t ON t.rowid = p.id " +
            "WHERE t.rowid IS NULL OR t.updatedAt != p.updatedAt ORDER BY p.updatedAt DESC LIMIT :limit"
    )
    suspend fun pendingPageIds(limit: Int): List<Long>

    @Query("SELECT updatedAt FROM page WHERE id = :pageId")
    suspend fun pageUpdatedAt(pageId: Long): Long?

    /** Lo de hojas que ya no existen. */
    @Query("DELETE FROM page_text WHERE rowid NOT IN (SELECT id FROM page)")
    suspend fun deleteOrphans()

    /** Que se vuelvan a leer (p. ej. cambiaron en otro dispositivo sin subir su updatedAt). */
    @Query("DELETE FROM page_text WHERE rowid IN (:pageIds)")
    suspend fun invalidate(pageIds: List<Long>)

    /**
     * Etapa 50: el texto de las hojas ya leídas y al día, con los uid que usa la nube. Las hojas
     * sin uid todavía (antes de la carga inicial) no salen.
     */
    @Query(
        "SELECT p.uid AS pageUid, n.uid AS notebookUid, t.text AS text, t.updatedAt AS updatedAt " +
            "FROM page_text t JOIN page p ON p.id = t.rowid JOIN notebook n ON n.id = p.notebookId " +
            "WHERE t.updatedAt = p.updatedAt AND p.uid != '' AND n.uid != ''"
    )
    suspend fun cloudRows(): List<PageTextCloudRow>

    @Query(
        "SELECT COUNT(*) FROM page p JOIN page_text t ON t.rowid = p.id WHERE t.updatedAt = p.updatedAt"
    )
    fun observeIndexedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM page")
    fun observePageCount(): Flow<Int>

    /**
     * Etapa 43a: las líneas reconocidas de la hoja (JSON), solo si se leyó y no cambió desde
     * entonces. null si no está leída o quedó vieja.
     */
    @Query(
        "SELECT t.segments FROM page_text t JOIN page p ON p.id = t.rowid " +
            "WHERE t.rowid = :pageId AND t.updatedAt = p.updatedAt"
    )
    suspend fun freshSegments(pageId: Long): String?

    /**
     * Búsqueda: [match] en sintaxis FTS ("palabra* otra*", todas deben estar). Con la hoja, su
     * cuaderno, el número de hoja, un fragmento con lo encontrado entre « » y las líneas.
     */
    @Query(
        "SELECT p.*, n.title AS notebookTitle, n.pdfFile AS pdfFile, " +
            "(SELECT COUNT(*) FROM page p2 WHERE p2.notebookId = p.notebookId AND " +
            "(p2.position < p.position OR (p2.position = p.position AND p2.uid < p.uid))) + 1 AS pageNumber, " +
            "snippet(page_text, '«', '»', '…', 0, 8) AS snippet, page_text.segments AS segments " +
            "FROM page_text JOIN page p ON p.id = page_text.rowid JOIN notebook n ON n.id = p.notebookId " +
            "WHERE page_text MATCH :match ORDER BY p.updatedAt DESC LIMIT 50"
    )
    suspend fun search(match: String): List<PageSearchRow>
}

/** Una hoja encontrada por lo escrito a mano. */
class PageSearchRow(
    @Embedded val page: PageEntity,
    val notebookTitle: String,
    val pdfFile: String?,
    val pageNumber: Int,
    /** Fragmento con lo encontrado entre « ». */
    val snippet: String,
    val segments: String,
)

/** Texto de una hoja listo para subir (Etapa 50). */
data class PageTextCloudRow(
    val pageUid: String,
    val notebookUid: String,
    val text: String,
    val updatedAt: Long,
)
