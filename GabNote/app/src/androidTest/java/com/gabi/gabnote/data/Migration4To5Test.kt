package com.gabi.gabnote.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.db.MIGRATION_4_5
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Migración 4→5 sobre una base v4 con datos como los de la tablet: cuadernos normales y de PDF,
 * hojas fuera de orden, los seis tipos de elemento con su detalle y una etiqueta.
 * Todo vive en la caché de la app: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class Migration4To5Test {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dbFile = File(context.cacheDir, "migration-test.db")

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    private val uuid = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
    private val strokeBytes = ByteArray(300) { (it * 7).toByte() }

    @After
    fun cleanUp() {
        listOf("", "-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
    }

    private fun SupportSQLiteDatabase.insert(table: String, vararg values: Pair<String, Any?>) {
        val cv = ContentValues()
        for ((k, v) in values) when (v) {
            null -> cv.putNull(k)
            is Int -> cv.put(k, v)
            is Long -> cv.put(k, v)
            is Float -> cv.put(k, v)
            is String -> cv.put(k, v)
            is ByteArray -> cv.put(k, v)
            else -> error("tipo $v")
        }
        insert(table, SQLiteDatabase.CONFLICT_ABORT, cv)
    }

    private fun seedV4(db: SupportSQLiteDatabase) {
        db.insert("notebook", "id" to 1L, "title" to "Cuaderno de prueba", "coverColor" to 0xFF3366CC.toInt(),
            "sortOrder" to 0, "createdAt" to 1000L, "updatedAt" to 2000L, "pdfFile" to null)
        db.insert("notebook", "id" to 2L, "title" to "Apuntes PDF", "coverColor" to 0xFFCC6633.toInt(),
            "sortOrder" to -1, "createdAt" to 1100L, "updatedAt" to 2100L, "pdfFile" to "0f1e2d3c-uuid.pdf")
        // Hojas insertadas fuera de orden: el orden lo da position, no el id.
        for ((id, nb, pos, pdf) in listOf(
            listOf(10L, 1L, 2, null), listOf(11L, 1L, 0, null), listOf(12L, 1L, 1, null),
            listOf(20L, 2L, 0, 0), listOf(21L, 2L, 1, 1),
        )) {
            db.insert("page", "id" to id, "notebookId" to nb, "position" to pos, "widthPt" to 1000f,
                "heightPt" to 1414f, "templateId" to "grid", "updatedAt" to 3000L, "pdfPage" to pdf)
        }
        val types = listOf("STROKE", "SHAPE", "IMAGE", "STICKER", "TAPE", "TEXT")
        types.forEachIndexed { i, type ->
            val id = 100L + i
            db.insert("element", "id" to id, "pageId" to 11L, "type" to type, "zIndex" to i,
                "left" to 1f, "top" to 2f, "right" to 3f, "bottom" to 4f, "createdAt" to 4000L)
            when (type) {
                "STROKE", "SHAPE" -> db.insert("stroke_data", "elementId" to id, "brushFamily" to "fountain",
                    "colorArgb" to -16777216, "size" to 3.5f, "epsilon" to 0.1f, "inputs" to strokeBytes)
                "IMAGE", "STICKER" -> db.insert("image_data", "elementId" to id, "file" to "img-$i.webp",
                    "centerX" to 5f, "centerY" to 6f, "width" to 7f, "height" to 8f, "rotation" to 0f,
                    "cropLeft" to 0f, "cropTop" to 0f, "cropRight" to 1f, "cropBottom" to 1f)
                "TAPE" -> db.insert("tape_data", "elementId" to id, "x0" to 0f, "y0" to 0f, "x1" to 9f,
                    "y1" to 9f, "width" to 2f, "design" to 3)
                "TEXT" -> db.insert("text_data", "elementId" to id, "text" to "Hola ñandú", "font" to 1,
                    "colorArgb" to -1, "centerX" to 1f, "centerY" to 1f, "size" to 20f, "rotation" to 0f,
                    "width" to 50f, "height" to 20f)
            }
        }
        // Un trazo en una hoja de PDF.
        db.insert("element", "id" to 200L, "pageId" to 21L, "type" to "STROKE", "zIndex" to 0,
            "left" to 0f, "top" to 0f, "right" to 1f, "bottom" to 1f, "createdAt" to 4100L)
        db.insert("stroke_data", "elementId" to 200L, "brushFamily" to "pencil", "colorArgb" to 1,
            "size" to 1f, "epsilon" to 0.1f, "inputs" to strokeBytes)
        db.insert("tag", "id" to 1L, "notebookId" to 1L, "pageId" to 11L, "name" to "Importante",
            "left" to 0f, "top" to 0f, "right" to 10f, "bottom" to 10f, "thumbFile" to "thumb.webp",
            "createdAt" to 5000L)
    }

    private fun SupportSQLiteDatabase.longs(sql: String): List<Long> =
        query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    private fun SupportSQLiteDatabase.strings(sql: String): List<String> =
        query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    @Test
    fun migra_sin_perder_nada() {
        helper.createDatabase(dbFile.path, 4).use { seedV4(it) }

        val db = helper.runMigrationsAndValidate(dbFile.path, 5, true, MIGRATION_4_5)

        // Cantidades iguales.
        val counts = listOf("notebook", "page", "element", "stroke_data", "image_data", "tape_data", "text_data", "tag")
            .map { db.longs("SELECT COUNT(*) FROM $it").single() }
        assertEquals(listOf(2L, 5L, 7L, 3L, 2L, 1L, 1L, 1L), counts)

        // uid con formato UUID v4 y sin repetir, en las cuatro tablas.
        val uids = listOf("notebook", "page", "element", "tag").flatMap { db.strings("SELECT uid FROM $it") }
        assertEquals(15, uids.size)
        assertTrue(uids.toString(), uids.all { uuid.matches(it) })
        assertEquals(uids.size, uids.toSet().size)

        // position es REAL y el orden se conserva.
        assertEquals(listOf("real"), db.strings("SELECT DISTINCT typeof(position) FROM page"))
        assertEquals(listOf(11L, 12L, 10L), db.longs("SELECT id FROM page WHERE notebookId = 1 ORDER BY position"))
        assertEquals(listOf(20L, 21L), db.longs("SELECT id FROM page WHERE notebookId = 2 ORDER BY position"))

        // El detalle sigue ligado y los bytes del trazo intactos.
        db.query("SELECT inputs FROM stroke_data WHERE elementId = 100").use { c ->
            c.moveToFirst(); assertArrayEquals(strokeBytes, c.getBlob(0))
        }
        assertEquals(listOf("Hola ñandú"), db.strings("SELECT text FROM text_data"))
        assertEquals(listOf("0f1e2d3c-uuid.pdf"), db.strings("SELECT pdfFile FROM notebook WHERE id = 2"))
        assertEquals(listOf(0L, 1L), db.longs("SELECT pdfPage FROM page WHERE notebookId = 2 ORDER BY position"))
        assertEquals(0L, db.longs("SELECT COUNT(*) FROM sync_outbox").single())
        assertEquals(0L, db.longs("SELECT COUNT(*) FROM tombstone").single())
        db.close()

        // Room abre la base migrada y la lee como siempre; con las llaves foráneas encendidas,
        // borrar un cuaderno sigue borrando su contenido.
        val room = Room.databaseBuilder(context, GabNoteDatabase::class.java, dbFile.path)
            .addMigrations(MIGRATION_4_5).build()
        try {
            runBlocking {
                assertEquals(listOf(11L, 12L, 10L), room.pageDao().pagesOf(1).map { it.id })
                assertEquals(2, room.elementDao().strokesForPage(11).size)
                assertEquals(2, room.elementDao().imagesForPage(11).size)
                room.notebookDao().deleteWithContent(2)
                assertEquals(null, room.notebookDao().get(2))
                assertEquals(0, room.elementDao().strokesForPage(21).size)
            }
        } finally {
            room.close()
        }
    }

    /** v5 → v6 → v7 (Etapas 17 y 18): solo aparecen tablas nuevas, vacías; lo demás no cambia. */
    @Test
    fun migra_5_a_6() {
        helper.createDatabase(dbFile.path, 4).use { seedV4(it) }
        helper.runMigrationsAndValidate(dbFile.path, 5, true, MIGRATION_4_5).close()
        helper.runMigrationsAndValidate(dbFile.path, 6, true).close()
        val db = helper.runMigrationsAndValidate(dbFile.path, 7, true)
        assertEquals(0L, db.longs("SELECT COUNT(*) FROM file_outbox").single())
        assertEquals(0L, db.longs("SELECT COUNT(*) FROM sync_inbox").single())
        assertEquals(7L, db.longs("SELECT COUNT(*) FROM element").single())
        assertEquals(listOf(11L, 12L, 10L), db.longs("SELECT id FROM page WHERE notebookId = 1 ORDER BY position"))
        db.close()
    }

    /**
     * Misma migración sobre una copia real de la tablet, si se dejó en la caché como real-v4.db
     * (no se guarda en el repo). Si no está, la prueba se salta.
     */
    @Test
    fun migra_copia_real() {
        val real = File(context.cacheDir, "real-v4.db")
        assumeTrue("Sin copia real en la caché", real.exists())
        real.copyTo(dbFile, overwrite = true)
        val tables = listOf("notebook", "page", "element", "stroke_data", "image_data", "tape_data", "text_data", "tag")
        val before = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            tables.map { t -> d.rawQuery("SELECT COUNT(*) FROM $t", null).use { it.moveToFirst(); it.getLong(0) } }
        }
        val order = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery("SELECT id FROM page ORDER BY notebookId, position, id", null).use { c ->
                buildList { while (c.moveToNext()) add(c.getLong(0)) }
            }
        }

        val db = helper.runMigrationsAndValidate(dbFile.path, 5, true, MIGRATION_4_5)
        assertEquals(before, tables.map { db.longs("SELECT COUNT(*) FROM $it").single() })
        assertEquals(order, db.longs("SELECT id FROM page ORDER BY notebookId, position, id"))
        val uids = listOf("notebook", "page", "element", "tag").flatMap { db.strings("SELECT uid FROM $it") }
        assertTrue(uids.all { uuid.matches(it) })
        assertEquals(uids.size, uids.toSet().size)
        db.close()
        android.util.Log.i("GabNoteTest", "Copia real migrada: $before")
    }
}
