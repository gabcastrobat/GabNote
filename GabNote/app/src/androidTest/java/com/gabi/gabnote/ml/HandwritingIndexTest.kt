package com.gabi.gabnote.ml

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.InkItem
import com.gabi.gabnote.canvas.Selection
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.PageTextEntity
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.ui.library.TitleSearch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 25b: índice de lo escrito a mano. Las bases son de prueba (caché o memoria); de los
 * cuadernos de verdad solo se LEE una hoja para medir con escritura real.
 */
@RunWith(AndroidJUnit4::class)
class HandwritingIndexTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repo = NoteRepository(db)

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    @After
    fun close() = db.close()

    @Test
    fun migra_9_a_10_y_busca_sin_tildes() {
        val name = File(context.cacheDir, "m910.db").path
        helper.createDatabase(name, 9).close()
        val m = helper.runMigrationsAndValidate(name, 10, true)
        m.execSQL("INSERT INTO page_text (rowid, text, updatedAt, segments) VALUES (7, 'Física cuántica', 1, '[]')")
        m.query("SELECT rowid FROM page_text WHERE page_text MATCH 'fisica* CUANT*'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(7L, c.getLong(0))
        }
        m.close()
        listOf("", "-wal", "-shm").forEach { File(name + it).delete() }
    }

    @Test
    fun busca_con_fragmento_y_hoja() = runBlocking {
        val nb = repo.createNotebook("Física", 0, PageTemplate.BLANK)
        val page = repo.pagesOf(nb).single()
        db.pageTextDao().put(PageTextEntity(page.id, "Ley de Ohm\nla corriente eléctrica", page.updatedAt, "[]"))
        val rows = db.pageTextDao().search("electr*")
        assertEquals(1, rows.size)
        assertEquals("Física", rows[0].notebookTitle)
        assertEquals(1, rows[0].pageNumber)
        assertTrue(rows[0].snippet, rows[0].snippet.contains("«eléctrica»"))
    }

    @Test
    fun la_zona_queda_sobre_la_palabra() {
        val seg = listOf(TextSegment("hola mundo", 100f, 200f, 300f, 240f))
        val zone = HandwritingIndex.zoneOf(seg, listOf("mundo"), TitleSearch::normalize)!!
        assertTrue(zone.left > 180f && zone.right > 290f && zone.top < 200f)
    }

    /** Mide cuánto tarda en leer 50 hojas con la escritura de la hoja más llena de la tablet. */
    @Test
    fun mide_50_hojas() = runBlocking {
        assumeTrue("Falta el modelo de español", Handwriting.isModelReady())
        val app = context.applicationContext as GabNoteApp
        val busiest = app.database.openHelper.readableDatabase.query(
            "SELECT e.pageId, COUNT(*) c FROM element e WHERE e.type = 'STROKE' GROUP BY e.pageId ORDER BY c DESC LIMIT 1"
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
        assumeTrue("No hay escritura en la tablet", busiest != null)
        val strokes = app.repository.itemsForPage(busiest!!).filterIsInstance<InkItem>()

        val nb = repo.createNotebook("Medición", 0, PageTemplate.BLANK)
        repo.prepareIds()
        repeat(49) { repo.insertPage(nb, it + 1, PageTemplate.BLANK) }
        val pages = repo.pagesOf(nb)
        assertEquals(50, pages.size)
        for (p in pages) {
            val copies = Selection.duplicate(strokes, 0f, 0f, repo::newElementId, 0)
            repo.persist(nb, p.id, Change(emptyList(), copies))
        }
        repo.notebook(nb) // espera a que se guarde todo

        val start = System.currentTimeMillis()
        val n = HandwritingIndex.runPending(db, repo, canContinue = { true })
        val ms = System.currentTimeMillis() - start
        val first = db.pageTextDao().search("*".let { "a*" }).firstOrNull()
        android.util.Log.i(
            "GabNoteIndexTest",
            "50 hojas con ${strokes.size} trazos cada una: $ms ms (${ms / 50} ms por hoja). " +
                "Texto de la hoja: ${db.openHelper.readableDatabase.query("SELECT text FROM page_text LIMIT 1").use { it.moveToFirst(); it.getString(0) }.replace('\n', '|')}"
        )
        assertEquals(50, n)
        assertTrue(first != null || strokes.isEmpty())
    }
}
