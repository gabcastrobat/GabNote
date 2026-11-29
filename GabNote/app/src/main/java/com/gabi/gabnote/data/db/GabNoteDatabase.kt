package com.gabi.gabnote.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.gabi.gabnote.data.dao.ElementDao
import com.gabi.gabnote.data.dao.TagDao
import com.gabi.gabnote.data.dao.NotebookDao
import com.gabi.gabnote.data.dao.PageDao
import com.gabi.gabnote.data.dao.SyncDao
import com.gabi.gabnote.data.entity.SyncOutboxEntity
import com.gabi.gabnote.data.entity.FileOutboxEntity
import com.gabi.gabnote.data.entity.SyncInboxEntity
import com.gabi.gabnote.data.entity.SyncStateEntity
import com.gabi.gabnote.data.dao.SyncApplyDao
import com.gabi.gabnote.data.entity.TombstoneEntity
import com.gabi.gabnote.data.entity.ElementEntity
import com.gabi.gabnote.data.entity.ImageDataEntity
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.entity.TapeDataEntity
import com.gabi.gabnote.data.entity.TextDataEntity
import com.gabi.gabnote.data.entity.NotebookEntity
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.entity.StrokeDataEntity

@Database(
    entities = [
        NotebookEntity::class,
        com.gabi.gabnote.data.entity.FolderEntity::class,
        com.gabi.gabnote.data.entity.PageTextEntity::class,
        com.gabi.gabnote.data.entity.TemplateEntity::class,
        com.gabi.gabnote.data.entity.LinkEntity::class,
        com.gabi.gabnote.data.entity.LayerEntity::class,
        com.gabi.gabnote.data.entity.RecordingEntity::class,
        PageEntity::class,
        ElementEntity::class,
        StrokeDataEntity::class,
        ImageDataEntity::class,
        TapeDataEntity::class,
        TagEntity::class,
        TextDataEntity::class,
        SyncOutboxEntity::class,
        TombstoneEntity::class,
        FileOutboxEntity::class,
        SyncInboxEntity::class,
        SyncStateEntity::class,
    ],
    version = GabNoteDatabase.VERSION,
    exportSchema = true,
    // v2 (Etapa 6) solo agrega tablas: Room migra solo, sin tocar lo ya guardado.
    // v3 (Etapa 7) agrega la tabla de textos.
    // v4 (Etapa 14) agrega las columnas del PDF (null en lo ya guardado).
    // v5 (Etapa 15) es manual: MIGRATION_4_5 (uid, position REAL, outbox y lápidas).
    // v6 (Etapa 17) solo agrega la tabla file_outbox.
    // v7 (Etapa 18) solo agrega sync_inbox y sync_state.
    // v8 (Etapa 22) agrega boxWidth y bold a text_data (0 en los textos embellecidos de antes).
    // v9 (Etapa 24) agrega la tabla folder y notebook.folderId/favorite (null y 0 en lo de antes).
    // v10 (Etapa 25b) agrega la tabla FTS4 page_text (vacía: se llena sola en segundo plano).
    // v11 (Etapa 26) agrega la tabla template (plantillas propias).
    // v12 (Etapa 27) agrega notebook.continuous (0 en lo de antes).
    // v13 (Etapa 28) agrega la tabla link (enlaces).
    // v14 (Etapa 29a) agrega la tabla layer y element.layerId (null = capa Principal: todo lo de antes).
    // v15 (Etapa 30a) agrega la tabla recording (grabaciones de audio).
    // v16 (Etapa 30b) agrega element.audioUid/audioMs (null en lo de antes y en lo escrito sin grabar).
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16),
    ],
)
abstract class GabNoteDatabase : RoomDatabase() {
    abstract fun notebookDao(): NotebookDao
    abstract fun pageDao(): PageDao
    abstract fun elementDao(): ElementDao
    abstract fun tagDao(): TagDao
    abstract fun syncDao(): SyncDao
    abstract fun syncApplyDao(): SyncApplyDao
    abstract fun restoreDao(): com.gabi.gabnote.data.dao.RestoreDao
    abstract fun folderDao(): com.gabi.gabnote.data.dao.FolderDao
    abstract fun pageTextDao(): com.gabi.gabnote.data.dao.PageTextDao
    abstract fun templateDao(): com.gabi.gabnote.data.dao.TemplateDao
    abstract fun linkDao(): com.gabi.gabnote.data.dao.LinkDao
    abstract fun layerDao(): com.gabi.gabnote.data.dao.LayerDao
    abstract fun recordingDao(): com.gabi.gabnote.data.dao.RecordingDao

    companion object {
        /** Versión del esquema. El backup (Etapa 21) la compara con la de un .zip antes de restaurarlo. */
        const val VERSION = 16

        fun create(context: Context): GabNoteDatabase =
            Room.databaseBuilder(context, GabNoteDatabase::class.java, "gabnote.db")
                .addMigrations(MIGRATION_4_5)
                .build()
    }
}
