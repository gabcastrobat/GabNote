package com.gabi.gabnote.sync

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 24: carpetas y favoritos, en la base y entre dos dispositivos (nube en memoria).
 * No toca los cuadernos de verdad.
 */
@RunWith(AndroidJUnit4::class)
class FoldersTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cloud = FakeRemoteStore()

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    inner class Device(private val name: String) {
        val db: GabNoteDatabase = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
        val repo = NoteRepository(db)
        private val prefs = SyncPrefs(context.getSharedPreferences("folders-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        private val engine = SyncEngine(db, cloud, prefs)
        private val applier = SyncApplier(db, repo, cloud)

        suspend fun sync() {
            engine.pushAll()
            applier.pullAll()
        }

        /** Espera a que la cola de escritura del repositorio termine. */
        suspend fun flush() = repo.notebook(0)

        private fun rows(sql: String): List<List<String?>> =
            db.openHelper.readableDatabase.query(sql).use { c ->
                buildList { while (c.moveToNext()) add((0 until c.columnCount).map { c.getString(it) }) }
            }

        fun folders() = rows("SELECT name FROM folder ORDER BY name").map { it[0] }

        /** (título, nombre de la carpeta o null, favorito) de cada cuaderno. */
        fun notebooks() = rows(
            "SELECT n.title, f.name, n.favorite FROM notebook n LEFT JOIN folder f ON f.id = n.folderId ORDER BY n.title"
        ).map { Triple(it[0], it[1], it[2] == "1") }

        fun close() {
            db.close()
            context.deleteSharedPreferences("folders-$name")
        }
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String) = Device(name).also { devices += it }

    @After
    fun close() = devices.forEach { it.close() }

    @Test
    fun carpeta_cuaderno_y_estrella_llegan_al_otro_dispositivo() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val math = tablet.repo.createFolder("Matemáticas", 1)
        val algebra = tablet.repo.createNotebook("Álgebra", 0, PageTemplate.BLANK, folderId = math)
        tablet.repo.createNotebook("Diario", 0, PageTemplate.BLANK)
        tablet.repo.setFavorite(algebra, true)
        tablet.flush()
        tablet.sync()
        phone.sync()
        assertEquals(listOf("Matemáticas"), phone.folders())
        assertEquals(listOf(Triple("Diario", null, false), Triple("Álgebra", "Matemáticas", true)), phone.notebooks())

        // El celular saca el cuaderno de la carpeta y le quita la estrella; la tablet lo ve.
        val algebraPhone = phone.db.syncApplyDao().notebook(tablet.db.notebookDao().uidOf(algebra)!!)!!.id
        phone.repo.moveNotebook(algebraPhone, null)
        phone.repo.setFavorite(algebraPhone, false)
        phone.flush()
        phone.sync()
        tablet.sync()
        assertEquals(Triple("Álgebra", null, false), tablet.notebooks().first { it.first == "Álgebra" })
    }

    @Test
    fun borrar_carpeta_pasando_cuadernos_a_la_raiz() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val f = tablet.repo.createFolder("Física", 2)
        tablet.repo.createNotebook("Ondas", 0, PageTemplate.BLANK, folderId = f)
        tablet.flush()
        tablet.sync(); phone.sync()
        tablet.repo.deleteFolder(context, f, deleteNotebooks = false)
        tablet.flush()
        tablet.sync(); phone.sync()
        assertTrue(phone.folders().isEmpty())
        assertEquals(listOf(Triple("Ondas", null, false)), phone.notebooks())
        assertTrue(tablet.folders().isEmpty())
    }

    @Test
    fun borrar_carpeta_con_sus_cuadernos() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val f = tablet.repo.createFolder("Química", 3)
        tablet.repo.createNotebook("Tabla", 0, PageTemplate.BLANK, folderId = f)
        tablet.repo.createNotebook("Queda", 0, PageTemplate.BLANK)
        tablet.flush()
        tablet.sync(); phone.sync()
        tablet.repo.deleteFolder(context, f, deleteNotebooks = true)
        tablet.flush()
        tablet.sync(); phone.sync()
        assertTrue(phone.folders().isEmpty())
        assertEquals(listOf("Queda"), phone.notebooks().map { it.first })
    }

    @Test
    fun carpeta_borrada_en_otro_dispositivo_deja_el_cuaderno_en_la_raiz() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val f = tablet.repo.createFolder("Historia", 4)
        tablet.flush()
        tablet.sync(); phone.sync()
        // A la vez: el celular mete un cuaderno en la carpeta y la tablet la borra.
        val fPhone = phone.db.syncApplyDao().folder(phone.db.openHelper.readableDatabase
            .query("SELECT uid FROM folder").use { it.moveToFirst(); it.getString(0) })!!.id
        phone.repo.createNotebook("Roma", 0, PageTemplate.BLANK, folderId = fPhone)
        tablet.repo.deleteFolder(context, f, deleteNotebooks = false)
        tablet.flush(); phone.flush()
        tablet.sync(); phone.sync(); tablet.sync()
        assertEquals(listOf(Triple("Roma", null, false)), tablet.notebooks())
        assertEquals(listOf(Triple("Roma", null, false)), phone.notebooks())
    }

    @Test
    fun migra_8_a_9_sin_tocar_los_cuadernos() {
        val name = File(context.cacheDir, "m89.db").path
        helper.createDatabase(name, 8).apply {
            insert("notebook", SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                put("id", 1L); put("title", "Viejo"); put("coverColor", 0); put("sortOrder", 0)
                put("createdAt", 1L); put("updatedAt", 2L); put("uid", "n1")
            })
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 9, true)
        db.query("SELECT title, folderId, favorite FROM notebook").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Viejo", c.getString(0))
            assertTrue(c.isNull(1))
            assertEquals(0, c.getInt(2))
        }
        db.query("SELECT COUNT(*) FROM folder").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
        listOf("", "-wal", "-shm").forEach { File(name + it).delete() }
    }

    @Test
    fun la_nube_guarda_la_carpeta_del_cuaderno() = runBlocking {
        val tablet = device("tablet")
        val f = tablet.repo.createFolder("Arte", 5)
        tablet.repo.createNotebook("Dibujo", 0, PageTemplate.BLANK, folderId = f)
        tablet.flush()
        tablet.sync()
        val folderUid = cloud.folders.keys.single()
        val nb = cloud.notebooks.values.single().value
        assertEquals(folderUid, nb.folderUid)
        assertFalse(nb.favorite)
        assertNull(cloud.tombstones[folderUid])
    }
}
