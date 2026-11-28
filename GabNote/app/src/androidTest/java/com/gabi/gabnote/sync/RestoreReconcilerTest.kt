package com.gabi.gabnote.sync

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.db.MIGRATION_4_5
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 21: restaurar un backup con la nube activa. Dos dispositivos simulados (bases en la caché)
 * y una nube en memoria. No toca los cuadernos de verdad.
 */
@RunWith(AndroidJUnit4::class)
class RestoreReconcilerTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val cloud = FakeRemoteStore()
    private val dir = File(context.cacheDir, "restore-test").apply { deleteRecursively(); mkdirs() }

    inner class Device(private val name: String, file: File) {
        val db: GabNoteDatabase = Room.databaseBuilder(context, GabNoteDatabase::class.java, file.absolutePath)
            .addMigrations(MIGRATION_4_5).build()
        val repo = NoteRepository(db)
        private val prefs = SyncPrefs(context.getSharedPreferences("restore-$name", Context.MODE_PRIVATE))
        val engine = SyncEngine(db, cloud, prefs)
        val applier = SyncApplier(db, repo, cloud)

        suspend fun sync() {
            engine.pushAll()
            applier.pullAll()
        }

        private fun strings(sql: String): List<String> =
            db.openHelper.readableDatabase.query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

        fun elementUids() = strings("SELECT uid FROM element ORDER BY uid")
        fun notebookUids() = strings("SELECT uid FROM notebook ORDER BY uid")
        fun titles() = strings("SELECT title FROM notebook ORDER BY title")

        suspend fun notebookId(uid: String) = db.syncApplyDao().notebook(uid)!!.id
        suspend fun pageId(uid: String) = db.syncApplyDao().page(uid)!!.id

        suspend fun draw(nbUid: String, pageUid: String, n: Int) {
            repo.prepareIds()
            val items = List(n) { TapeItem(repo.newElementId(), 0, 0f, 0f, 10f, 10f, 2f, 0) }
            val nb = notebookId(nbUid)
            repo.persist(nb, pageId(pageUid), Change(emptyList(), items))
            repo.notebook(nb)
        }

        suspend fun erase(nbUid: String, uid: String) {
            val e = db.syncApplyDao().element(uid)!!
            val nb = notebookId(nbUid)
            repo.persist(nb, e.pageId, Change(listOf(TapeItem(e.id, 0, 0f, 0f, 1f, 1f, 1f, 0)), emptyList()))
            repo.notebook(nb)
        }

        /** Backup como el de la app: checkpoint y VACUUM INTO. */
        fun backup(target: File) {
            val sqlite = db.openHelper.writableDatabase
            sqlite.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            sqlite.execSQL("VACUUM INTO '${target.path}'")
        }

        fun close() {
            db.close()
            context.deleteSharedPreferences("restore-$name")
        }
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String, file: File) = Device(name, file).also { devices += it }

    @After
    fun close() {
        devices.forEach { runCatching { it.close() } }
        dir.deleteRecursively()
    }

    /** Tablet y celular sincronizados, con un cuaderno de una hoja y 3 cintas. */
    private suspend fun setUp(): Triple<Device, Device, Pair<String, String>> {
        val tablet = device("tablet", File(dir, "tablet.db"))
        val phone = device("phone", File(dir, "phone.db"))
        val nb = tablet.repo.createNotebook("Mate", 0, PageTemplate.BLANK)
        val nbUid = tablet.db.notebookDao().uidOf(nb)!!
        val pageUid = tablet.repo.pagesOf(nb).single().uid
        tablet.draw(nbUid, pageUid, 3)
        tablet.sync()
        phone.sync()
        assertEquals(3, phone.elementUids().size)
        return Triple(tablet, phone, nbUid to pageUid)
    }

    /** Restaura [backup] en la tablet: base nueva desde el archivo, reconciliar y sincronizar. */
    private suspend fun restore(old: Device, backup: File): Device {
        old.close()
        devices -= old
        val restored = device("tablet", File(dir, "tablet-restored.db").also { backup.copyTo(it, overwrite = true) })
        RestoreReconciler(restored.db, cloud).run()
        restored.sync()
        return restored
    }

    @Test
    fun cuaderno_borrado_despues_del_backup_vuelve_en_los_dos() = runBlocking {
        val (tablet, phone, ids) = setUp()
        val (nb, page) = ids
        val backup = File(dir, "backup.db")
        tablet.backup(backup)
        // Después del backup: el celular dibuja en el cuaderno y la tablet lo borra.
        phone.draw(nb, page, 2)
        phone.sync()
        tablet.sync()
        tablet.repo.deleteNotebook(context, tablet.notebookId(nb))
        tablet.repo.notebook(0)
        tablet.sync()
        phone.sync()
        assertTrue(phone.notebookUids().isEmpty())

        val restored = restore(tablet, backup)
        phone.sync()
        restored.sync()

        // Vuelve el cuaderno con sus 3 cintas (con uid nuevos) en los dos; las 2 de después no.
        assertEquals(listOf("Mate"), restored.titles())
        assertEquals(3, restored.elementUids().size)
        assertEquals(restored.notebookUids(), phone.notebookUids())
        assertEquals(restored.elementUids(), phone.elementUids())
        assertTrue(nb !in phone.notebookUids())
    }

    @Test
    fun cambios_despues_del_backup_se_deshacen_en_los_dos() = runBlocking {
        val (tablet, phone, ids) = setUp()
        val (nb, page) = ids
        val backup = File(dir, "backup.db")
        val before = tablet.elementUids()
        tablet.backup(backup)
        // Después del backup: la tablet borra una cinta, el celular dibuja 4 y crea otro cuaderno.
        tablet.erase(nb, before.first())
        tablet.sync()
        phone.draw(nb, page, 4)
        phone.repo.createNotebook("Nuevo", 0, PageTemplate.BLANK)
        phone.sync()
        tablet.sync()
        assertEquals(6, phone.elementUids().size)

        val restored = restore(tablet, backup)
        phone.sync()
        restored.sync()

        assertEquals(listOf("Mate"), restored.titles())
        assertEquals(listOf("Mate"), phone.titles())
        assertEquals(3, restored.elementUids().size)
        assertEquals(restored.elementUids(), phone.elementUids())
        // Las dos que no se borraron conservan su uid; la borrada vuelve con uno nuevo.
        assertTrue(restored.elementUids().containsAll(before.drop(1)))
        assertTrue(before.first() !in restored.elementUids())
        // El cuaderno no se borró en la nube: conserva su uid.
        assertEquals(listOf(nb), restored.notebookUids())
    }
}
