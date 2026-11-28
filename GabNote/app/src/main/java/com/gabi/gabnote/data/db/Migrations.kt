package com.gabi.gabnote.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * UUID v4 en minúsculas, generado por SQLite (para rellenar las filas que ya existen).
 * Formato: xxxxxxxx-xxxx-4xxx-[89ab]xxx-xxxxxxxxxxxx.
 */
internal const val SQL_UUID =
    "lower(hex(randomblob(4))) || '-' || lower(hex(randomblob(2))) || '-4' || " +
        "substr(lower(hex(randomblob(2))), 2) || '-' || " +
        "substr('89ab', 1 + (abs(random()) % 4), 1) || substr(lower(hex(randomblob(2))), 2) || '-' || " +
        "lower(hex(randomblob(6)))"

/**
 * v4 → v5 (Etapa 15, base para sincronizar):
 * - Columna `uid` (UUID, índice único) en notebook, page, element y tag, rellenada en lo existente.
 * - `page.position` pasa de entero a REAL (índice fraccional) conservando el orden.
 * - Tablas `sync_outbox` y `tombstone`, vacías.
 *
 * No borra ni cambia nada de lo guardado: solo agrega. La tabla page se reconstruye (SQLite no
 * cambia el tipo de una columna); antes se comprueba que las llaves foráneas estén apagadas,
 * porque con ellas encendidas borrar la tabla vieja borraría en cascada los elementos.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        check(db.longFor("PRAGMA foreign_keys") == 0L) {
            "Migración 4→5 con llaves foráneas encendidas: se cancela para no borrar nada."
        }
        val before = counts(db)

        // notebook, element, tag: agregar la columna basta.
        for (table in listOf("notebook", "element", "tag")) {
            db.execSQL("ALTER TABLE `$table` ADD COLUMN `uid` TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE `$table` SET `uid` = $SQL_UUID")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_${table}_uid` ON `$table` (`uid`)")
        }

        // page: tabla nueva con position REAL y uid, copiar, cambiar de nombre.
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `page_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`notebookId` INTEGER NOT NULL, `position` REAL NOT NULL, `widthPt` REAL NOT NULL, " +
                "`heightPt` REAL NOT NULL, `templateId` TEXT, `updatedAt` INTEGER NOT NULL, " +
                "`pdfPage` INTEGER DEFAULT NULL, `uid` TEXT NOT NULL DEFAULT '', " +
                "FOREIGN KEY(`notebookId`) REFERENCES `notebook`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL(
            "INSERT INTO `page_new` (`id`, `notebookId`, `position`, `widthPt`, `heightPt`, `templateId`, " +
                "`updatedAt`, `pdfPage`, `uid`) " +
                "SELECT `id`, `notebookId`, CAST(`position` AS REAL), `widthPt`, `heightPt`, `templateId`, " +
                "`updatedAt`, `pdfPage`, $SQL_UUID FROM `page`"
        )
        db.execSQL("DROP TABLE `page`")
        db.execSQL("ALTER TABLE `page_new` RENAME TO `page`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_page_notebookId_position` ON `page` (`notebookId`, `position`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_page_uid` ON `page` (`uid`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_outbox` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`kind` TEXT NOT NULL, `uid` TEXT NOT NULL, `op` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_outbox_kind_uid` ON `sync_outbox` (`kind`, `uid`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tombstone` (`uid` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                "`deletedAt` INTEGER NOT NULL, PRIMARY KEY(`uid`))"
        )

        // Nada se perdió y las referencias siguen bien. Si algo falla, la transacción se deshace.
        check(counts(db) == before) { "Migración 4→5: cambió la cantidad de filas ($before → ${counts(db)})" }
        db.query("PRAGMA foreign_key_check").use { c ->
            check(!c.moveToFirst()) { "Migración 4→5: referencia rota en la tabla ${c.getString(0)}" }
        }
    }

    private fun counts(db: SupportSQLiteDatabase): List<Long> =
        listOf("notebook", "page", "element", "stroke_data", "image_data", "tape_data", "text_data", "tag")
            .map { db.longFor("SELECT COUNT(*) FROM `$it`") }

    private fun SupportSQLiteDatabase.longFor(sql: String): Long =
        query(sql).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
}
