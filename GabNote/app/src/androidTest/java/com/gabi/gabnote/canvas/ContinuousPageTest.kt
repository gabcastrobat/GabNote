package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.sync.FakeRemoteStore
import com.gabi.gabnote.sync.SyncApplier
import com.gabi.gabnote.sync.SyncEngine
import com.gabi.gabnote.sync.SyncPrefs
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Etapa 27: hoja que se alarga. Lienzo, PDF y bases de prueba: no toca los cuadernos. */
@RunWith(AndroidJUnit4::class)
class ContinuousPageTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val viewContext = context.createDisplayContext(
        context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)
    )
    private val dir = File(context.cacheDir, "continuous-test").apply { deleteRecursively(); mkdirs() }
    private val H = PageSize.HEIGHT

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    private var nextId = 1L
    private fun tapeAt(y: Float) = TapeItem(nextId++, 0, 200f, y, 600f, y, 30f, 0)

    @Test
    fun crece_media_hoja_solo_cerca_del_borde_y_solo_en_hoja_continua() {
        val grown = mutableListOf<Float>()
        instrumentation.runOnMainSync {
            val canvas = NoteCanvasView(viewContext)
            canvas.layout(0, 0, 1200, 1700)
            val doc = PageDocument(emptyList(), { nextId++ }, {})
            canvas.document = doc
            canvas.onGrow = { grown += it }

            canvas.continuous = false
            doc.commit(Change(emptyList(), listOf(tapeAt(H - 100f))))
            assertTrue("hojas normales: no crece", grown.isEmpty())

            canvas.continuous = true
            doc.commit(Change(emptyList(), listOf(tapeAt(H / 2))))
            assertTrue("lejos del borde: no crece", grown.isEmpty())
            doc.commit(Change(emptyList(), listOf(tapeAt(H - H / 5))))
            assertEquals(listOf(H * 1.5f), grown)

            canvas.pageHeight = H * 1.5f
            doc.commit(Change(emptyList(), listOf(tapeAt(H * 1.5f - 100f))))
            assertEquals(H * 2f, grown.last())
        }
    }

    @Test
    fun el_pdf_parte_la_hoja_larga_en_paginas_normales() {
        val out = File(dir, "larga.pdf")
        val items = listOf(tapeAt(300f), tapeAt(H + 300f), tapeAt(2 * H + 300f))
        out.outputStream().use {
            PdfExporter(context).export(
                listOf(
                    PdfExporter.Page(items, PageTemplate.LINED, null, heightPt = H * 2.5f),
                    PdfExporter.Page(emptyList(), PageTemplate.BLANK, null),
                ),
                null, true, it,
            ) {}
        }
        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                // 2.5 altos → 3 páginas, más la hoja normal.
                assertEquals(4, r.pageCount)
                r.openPage(0).use { first -> r.openPage(1).use { second -> assertEquals(first.height, second.height) } }
            }
        }
    }

    @Test
    fun el_modo_y_el_alto_llegan_al_otro_dispositivo() = runBlocking {
        val cloud = FakeRemoteStore()
        fun device(name: String): Triple<GabNoteDatabase, NoteRepository, Pair<SyncEngine, SyncApplier>> {
            val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
            val repo = NoteRepository(db)
            val prefs = SyncPrefs(context.getSharedPreferences("cont-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
            return Triple(db, repo, SyncEngine(db, cloud, prefs) to SyncApplier(db, repo, cloud))
        }
        val (dbA, repoA, a) = device("a")
        val (dbB, repoB, b) = device("b")
        try {
            val nb = repoA.createNotebook("Larga", 0, PageTemplate.LINED.id, continuous = true)
            val page = repoA.pagesOf(nb).single()
            repoA.growPage(nb, page.id, H * 1.5f)
            repoA.notebook(0)
            a.first.pushAll(); b.second.pullAll()
            val nbB = dbB.syncApplyDao().notebook(dbA.notebookDao().uidOf(nb)!!)!!
            assertTrue(nbB.continuous)
            assertEquals(H * 1.5f, repoB.pagesOf(nbB.id).single().heightPt)

            // Crece otra vez: llega el alto nuevo.
            repoA.growPage(nb, page.id, H * 2f)
            repoA.notebook(0)
            a.first.pushAll(); b.second.pullAll()
            assertEquals(H * 2f, repoB.pagesOf(nbB.id).single().heightPt)
        } finally {
            dbA.close(); dbB.close()
            context.deleteSharedPreferences("cont-a"); context.deleteSharedPreferences("cont-b")
        }
    }

    @Test
    fun migra_11_a_12() {
        val name = File(dir, "m1112.db").path
        helper.createDatabase(name, 11).close()
        val db = helper.runMigrationsAndValidate(name, 12, true)
        db.query("SELECT COUNT(*) FROM notebook WHERE continuous = 1").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
        assertNull(null)
    }
}
