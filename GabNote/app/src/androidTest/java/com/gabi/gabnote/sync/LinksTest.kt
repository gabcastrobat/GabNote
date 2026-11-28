package com.gabi.gabnote.sync

import android.content.Context
import android.graphics.RectF
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.LinkType
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Etapa 28: enlaces, en la base y entre dos dispositivos (nube en memoria). No toca los cuadernos. */
@RunWith(AndroidJUnit4::class)
class LinksTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cloud = FakeRemoteStore()

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    inner class Device(private val name: String) {
        val db: GabNoteDatabase = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
        val repo = NoteRepository(db)
        private val prefs = SyncPrefs(context.getSharedPreferences("links-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        private val engine = SyncEngine(db, cloud, prefs)
        private val applier = SyncApplier(db, repo, cloud)
        suspend fun sync() { engine.pushAll(); applier.pullAll() }
        suspend fun flush() = repo.notebook(0)
        fun close() { db.close(); context.deleteSharedPreferences("links-$name") }
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String) = Device(name).also { devices += it }

    @After
    fun close() = devices.forEach { it.close() }

    @Test
    fun el_enlace_llega_se_edita_y_se_borra_en_el_otro_dispositivo() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val nb = tablet.repo.createNotebook("Física", 0, PageTemplate.BLANK)
        val second = tablet.repo.insertPage(nb, 1, PageTemplate.BLANK)
        val first = tablet.repo.pagesOf(nb).first()
        tablet.repo.addLink(nb, first.id, RectF(10f, 20f, 300f, 80f), LinkType.PAGE, second.uid)
        tablet.flush()
        tablet.sync(); phone.sync()

        val phoneFirst = phone.db.syncApplyDao().page(first.uid)!!
        val link = phone.repo.observeLinks(phoneFirst.id).first().single()
        assertEquals(LinkType.PAGE, link.type)
        assertEquals(second.uid, link.target)
        // El destino se resuelve en el otro dispositivo.
        assertEquals(second.uid, phone.repo.pageByUid(link.target)!!.uid)

        // El celular lo cambia a una web; la tablet lo ve.
        phone.repo.updateLink(link.id, LinkType.URL, "https://es.wikipedia.org")
        phone.flush()
        phone.sync(); tablet.sync()
        val onTablet = tablet.repo.observeLinks(first.id).first().single()
        assertEquals(LinkType.URL, onTablet.type)
        assertEquals("https://es.wikipedia.org", onTablet.target)

        tablet.repo.deleteLink(onTablet.id)
        tablet.flush()
        tablet.sync(); phone.sync()
        assertTrue(phone.repo.observeLinks(phoneFirst.id).first().isEmpty())
    }

    @Test
    fun borrar_la_hoja_se_lleva_sus_enlaces() = runBlocking {
        val tablet = device("tablet")
        val nb = tablet.repo.createNotebook("Química", 0, PageTemplate.BLANK)
        tablet.repo.insertPage(nb, 1, PageTemplate.BLANK)
        val pages = tablet.repo.pagesOf(nb)
        tablet.repo.addLink(nb, pages[1].id, RectF(0f, 0f, 10f, 10f), LinkType.URL, "https://example.com")
        tablet.flush()
        assertEquals(1, tablet.repo.observeLinks(pages[1].id).first().size)
        tablet.repo.deletePageQueued(nb, pages[1].id) {}
        tablet.flush()
        tablet.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM link").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
    }

    @Test
    fun migra_12_a_13() {
        val name = File(context.cacheDir, "m1213.db").path
        helper.createDatabase(name, 12).close()
        val db = helper.runMigrationsAndValidate(name, 13, true)
        db.query("SELECT COUNT(*) FROM link").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
        listOf("", "-wal", "-shm").forEach { File(name + it).delete() }
    }
}
