package com.gabi.gabnote.canvas

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.pdf.PdfRenderer
import android.os.Build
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
import com.gabi.gabnote.tools.TextBoxStyle
import com.gabi.gabnote.tools.TextFonts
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
 * Etapa 22: cuadros de texto. Migración 7→8, guardar y leer, sincronizar y PDF con texto de
 * verdad. Todo en la caché o en memoria: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class TextBoxTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dir = File(context.cacheDir, "textbox-test").apply { deleteRecursively(); mkdirs() }

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    private fun box(id: Long, text: String) = TextItem(
        id = id, z = 0, text = text, font = TextFonts.SYSTEM, color = 0xFF1565C0.toInt(),
        cx = 600f, cy = 400f, size = TextBoxStyle(TextFonts.SYSTEM, 16f, true).pageSize, rotation = 0f,
        w = 700f, h = 120f, boxWidth = 700f, bold = true,
    )

    @Test
    fun migra_7_a_8_sin_tocar_los_textos_bonitos() {
        val name = File(dir, "m78.db").path
        helper.createDatabase(name, 7).apply {
            fun put(table: String, vararg v: Pair<String, Any>) = insert(table, SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                for ((k, value) in v) when (value) {
                    is Int -> put(k, value); is Long -> put(k, value); is Float -> put(k, value); is String -> put(k, value)
                }
            })
            put("notebook", "id" to 1L, "title" to "A", "coverColor" to 0, "sortOrder" to 0, "createdAt" to 1L, "updatedAt" to 1L, "uid" to "n1")
            put("page", "id" to 1L, "notebookId" to 1L, "position" to 1f, "widthPt" to 1920f, "heightPt" to 2715f, "updatedAt" to 1L, "uid" to "p1")
            put("element", "id" to 1L, "pageId" to 1L, "type" to "TEXT", "zIndex" to 0, "left" to 0f, "top" to 0f,
                "right" to 10f, "bottom" to 10f, "createdAt" to 1L, "uid" to "e1")
            put("text_data", "elementId" to 1L, "text" to "Hola bonita", "font" to 0, "colorArgb" to -16777216,
                "centerX" to 5f, "centerY" to 5f, "size" to 40f, "rotation" to 0f, "width" to 10f, "height" to 10f)
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 8, true)
        db.query("SELECT text, font, boxWidth, bold FROM text_data").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Hola bonita", c.getString(0))
            assertEquals(0, c.getInt(1))
            assertEquals(0f, c.getFloat(2))
            assertEquals(0, c.getInt(3))
        }
        db.close()
    }

    @Test
    fun se_guarda_se_lee_y_se_sincroniza() = runBlocking {
        val cloud = FakeRemoteStore()
        fun device(name: String): Triple<GabNoteDatabase, NoteRepository, Pair<SyncEngine, SyncApplier>> {
            val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
            val repo = NoteRepository(db)
            val prefs = SyncPrefs(context.getSharedPreferences("textbox-$name", 0).also { it.edit().clear().commit() })
            return Triple(db, repo, SyncEngine(db, cloud, prefs) to SyncApplier(db, repo, cloud))
        }
        val (dbA, repoA, syncA) = device("a")
        val (dbB, repoB, syncB) = device("b")
        try {
            val nb = repoA.createNotebook("T", 0, PageTemplate.BLANK)
            val page = repoA.pagesOf(nb).single()
            repoA.prepareIds()
            val item = box(repoA.newElementId(), "Primera línea\ny una segunda más larga que se parte")
            repoA.persist(nb, page.id, Change(emptyList(), listOf(item)))
            val back = repoA.itemsForPage(page.id).single() as TextItem
            assertEquals(item.text, back.text)
            assertEquals(700f, back.boxWidth)
            assertTrue(back.bold)
            assertEquals(TextFonts.SYSTEM, back.font)

            syncA.first.pushAll()
            syncB.second.pullAll()
            val pageB = repoB.pagesOf(dbB.syncApplyDao().notebook(dbA.notebookDao().uidOf(nb)!!)!!.id).single()
            val other = repoB.itemsForPage(pageB.id).single() as TextItem
            assertEquals(item.text, other.text)
            assertEquals(700f, other.boxWidth)
            assertTrue(other.bold)
            assertEquals(item.color, other.color)
        } finally {
            dbA.close(); dbB.close()
            context.deleteSharedPreferences("textbox-a"); context.deleteSharedPreferences("textbox-b")
        }
    }

    @Test
    fun el_alto_crece_con_las_lineas() {
        val size = TextBoxStyle(0, 16f, false).pageSize
        val one = TextRender.boxHeight(context, "Hola", TextFonts.SYSTEM, false, size, 600f)
        val three = TextRender.boxHeight(context, "Hola\nmundo\notra", TextFonts.SYSTEM, false, size, 600f)
        val wrapped = TextRender.boxHeight(context, "palabra ".repeat(40), TextFonts.SYSTEM, false, size, 600f)
        assertTrue(three > one * 2.5f)
        assertTrue(wrapped > one * 3f)
        // Letra más grande: más alto.
        assertTrue(TextRender.boxHeight(context, "Hola", TextFonts.SYSTEM, false, size * 2, 600f) > one * 1.8f)
    }

    @Test
    fun en_el_pdf_sale_como_texto_de_verdad() {
        assumeTrue("Leer texto de un PDF necesita Android 15", Build.VERSION.SDK_INT >= 35)
        TextFonts.fonts.indices.forEach { TextFonts.typeface(context, it) }
        val items = listOf(
            box(1, "Cuaderno de física: tarea"),
            box(2, "Caveat también").let { TextItem(it.id, 1, it.text, 0, it.color, 600f, 900f, it.size, 0f, 700f, 120f, 700f, false) },
            // Una cinta encima de todo, como en pantalla.
            TapeItem(3, 2, 100f, 1500f, 900f, 1500f, 60f, 0),
        )
        val out = File(dir, "texto.pdf")
        out.outputStream().use {
            PdfExporter(context).export(listOf(PdfExporter.Page(items, PageTemplate.BLANK, null)), null, true, it) {}
        }
        val text = ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r -> r.openPage(0).use { p -> p.textContents.joinToString(" ") { it.text } } }
        }
        android.util.Log.i("GabNoteTextTest", "Texto del PDF: $text")
        assertTrue(text, text.contains("física"))
        assertTrue(text, text.contains("Caveat"))
    }
}
