package com.gabi.gabnote.sync

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.LayerInfo
import com.gabi.gabnote.canvas.PageDocument
import com.gabi.gabnote.canvas.PdfExporter
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.LayerEntity
import com.gabi.gabnote.data.repository.NoteRepository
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

/** Etapa 29a: capas. Bases en memoria o en la caché y una nube en memoria: no toca los cuadernos. */
@RunWith(AndroidJUnit4::class)
class LayersTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cloud = FakeRemoteStore()
    private val dir = File(context.cacheDir, "layers-test").apply { deleteRecursively(); mkdirs() }

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    inner class Device(private val name: String) {
        val db: GabNoteDatabase = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
        val repo = NoteRepository(db)
        private val prefs = SyncPrefs(context.getSharedPreferences("layers-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        private val engine = SyncEngine(db, cloud, prefs)
        private val applier = SyncApplier(db, repo, cloud)
        suspend fun sync() { engine.pushAll(); applier.pullAll() }
        suspend fun flush() = repo.notebook(0)
        fun close() { db.close(); context.deleteSharedPreferences("layers-$name") }
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String) = Device(name).also { devices += it }

    @After
    fun close() {
        devices.forEach { it.close() }
        dir.deleteRecursively()
    }

    private var nextId = 1000L
    private fun tape(y: Float = 100f) = TapeItem(nextId++, 0, 100f, y, 500f, y, 40f, 0)

    @Test
    fun lo_nuevo_va_a_la_capa_activa_y_lo_bloqueado_no_se_toca() {
        val doc = PageDocument(emptyList(), { nextId++ }, {})
        val a = tape()
        doc.commit(Change(emptyList(), listOf(a)))
        assertNull("sin capa activa: Principal", doc.layerKey(a))
        doc.activeLayer = 7L
        val b = tape()
        doc.commit(Change(emptyList(), listOf(b)))
        assertEquals(7L, doc.layerKey(b))
        // Reemplazar algo de una capa (borrar por área, letra bonita) deja lo nuevo en esa capa.
        doc.activeLayer = 9L
        val c = tape()
        doc.commit(Change(listOf(b), listOf(c)))
        assertEquals(7L, doc.layerKey(c))
        // Capa 7 bloqueada: no se puede seleccionar ni borrar.
        doc.editable = { doc.layerKey(it) != 7L }
        assertEquals(listOf(a.id), doc.editableItems.map { it.id })
    }

    @Test
    fun se_dibujan_por_capas_y_sin_las_ocultas() {
        val principal = LayerInfo(null, null, "Principal", 0, visible = true, locked = false)
        val arriba = LayerInfo(5, 5, "Arriba", 2, visible = true, locked = false)
        val oculta = LayerInfo(6, 6, "Oculta", 1, visible = false, locked = false)
        val items = listOf(tape(), tape(), tape(), tape())
        val keys = mapOf(items[0].id to 5L, items[1].id to null, items[2].id to 6L, items[3].id to 99L) // 99: capa que ya no está
        val groups = LayerInfo.visibleGroups(items, listOf(principal, oculta, arriba).sortedBy { it.order }) { keys[it.id] }
        assertEquals(listOf(listOf(items[1].id, items[3].id), listOf(items[0].id)), groups.map { g -> g.map { it.id } })
    }

    @Test
    fun capas_y_capa_de_cada_trazo_llegan_al_otro_dispositivo_sin_duplicar_la_principal() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val nb = tablet.repo.createNotebook("Química", 0, PageTemplate.BLANK)
        val page = tablet.repo.pagesOf(nb).single()
        val layer = tablet.repo.addLayer(nb, page.id, "Dibujos", 1)
        val t = tape()
        tablet.repo.persist(nb, page.id, Change(emptyList(), listOf(t)), mapOf(t.id to layer))
        // Los dos tocan la Principal a la vez (se crea su fila en cada uno): mismo uid, una sola.
        tablet.repo.updateLayer(page.id, null, "Texto", 0, visible = true, locked = false)
        tablet.flush()
        phone.sync() // todavía vacío
        tablet.sync(); phone.sync()
        val phonePage = phone.db.syncApplyDao().page(page.uid)!!
        phone.repo.updateLayer(phonePage.id, null, "Texto", 0, visible = true, locked = true)
        phone.flush()
        phone.sync(); tablet.sync()

        val rows = phone.repo.layersOf(phonePage.id)
        assertEquals(listOf("Texto", "Dibujos"), rows.map { it.name })
        assertEquals(1, rows.count { it.uid == LayerEntity.principalUid(page.uid) })
        assertTrue(tablet.repo.layersOf(page.id).first { it.uid == LayerEntity.principalUid(page.uid) }.locked)
        // El trazo quedó en "Dibujos" también en el celular.
        val dibujos = rows.first { it.name == "Dibujos" }
        assertEquals(listOf(dibujos.id), phone.repo.elementLayers(phonePage.id).values.toList())

        // Borrar la capa (con lo que tiene) llega al otro.
        tablet.repo.persist(nb, page.id, Change(listOf(t), emptyList()))
        tablet.repo.deleteLayer(layer)
        tablet.flush()
        tablet.sync(); phone.sync()
        assertEquals(listOf("Texto"), phone.repo.layersOf(phonePage.id).map { it.name })
        assertTrue(phone.repo.elementLayers(phonePage.id).isEmpty())
    }

    @Test
    fun mover_a_capa_es_un_paso_de_deshacer_se_guarda_y_llega_al_otro() = runBlocking {
        val tablet = device("tablet-mover")
        val phone = device("phone-mover")
        val nb = tablet.repo.createNotebook("Biología", 0, PageTemplate.BLANK)
        val page = tablet.repo.pagesOf(nb).single()
        val capa = tablet.repo.addLayer(nb, page.id, "Dibujos", 1)
        lateinit var doc: PageDocument
        doc = PageDocument(emptyList(), { nextId++ }) { tablet.repo.persist(nb, page.id, it, doc.layerOf) }
        val a = tape()
        val b = tape(300f)
        doc.commit(Change(emptyList(), listOf(a, b)))

        assertEquals(2, doc.moveToLayer(listOf(a, b), capa))
        assertEquals("ya estaban ahí: nada que hacer", 0, doc.moveToLayer(listOf(a), capa))
        assertEquals(listOf(a.id, b.id), doc.items.map { it.id })
        tablet.flush()
        assertEquals(mapOf(a.id to capa, b.id to capa), tablet.repo.elementLayers(page.id))

        // Llega al otro dispositivo en su capa.
        tablet.sync(); phone.sync()
        val phonePage = phone.db.syncApplyDao().page(page.uid)!!
        val phoneCapa = phone.repo.layersOf(phonePage.id).first { it.name == "Dibujos" }.id
        assertEquals(listOf(phoneCapa, phoneCapa), phone.repo.elementLayers(phonePage.id).values.toList())

        // Un solo deshacer los devuelve a la Principal; rehacer los vuelve a pasar.
        doc.undo()
        assertNull(doc.layerKey(a))
        assertNull(doc.layerKey(b))
        assertEquals(2, doc.items.size)
        tablet.flush()
        assertEquals(mapOf(a.id to null, b.id to null), tablet.repo.elementLayers(page.id))
        doc.redo()
        assertEquals(capa, doc.layerKey(b))
        tablet.flush()
        assertEquals(mapOf(a.id to capa, b.id to capa), tablet.repo.elementLayers(page.id))

        // Capas ocultas del cuaderno (para la pregunta de exportar).
        assertEquals(0, tablet.repo.hiddenLayers(nb))
        tablet.repo.updateLayer(page.id, capa, "Dibujos", 1, visible = false, locked = false)
        tablet.flush()
        assertEquals(1, tablet.repo.hiddenLayers(nb))
    }

    @Test
    fun el_pdf_no_lleva_las_capas_ocultas() {
        fun darkPixels(hidden: Boolean): Int {
            val t = TapeItem(1, 0, 200f, 1000f, 1700f, 1000f, 300f, 0)
            val layers = listOf(LayerInfo.DEFAULT_PRINCIPAL, LayerInfo(3, 3, "Capa", 1, visible = !hidden, locked = false))
            val out = File(dir, "capas-$hidden.pdf")
            out.outputStream().use {
                PdfExporter(context).export(
                    listOf(PdfExporter.Page(listOf(t), PageTemplate.BLANK, null, layers = layers, itemLayers = mapOf(1L to 3L))),
                    null, true, it,
                ) {}
            }
            return ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r ->
                    r.openPage(0).use { p ->
                        val bmp = Bitmap.createBitmap(p.width / 2, p.height / 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        var n = 0
                        // Cualquier pixel que no sea blanco (las cintas son de colores claros).
                        for (x in 0 until bmp.width step 4) for (y in 0 until bmp.height step 4) {
                            val c = bmp.getPixel(x, y)
                            if (minOf(Color.red(c), Color.green(c), Color.blue(c)) < 245) n++
                        }
                        n
                    }
                }
            }
        }
        assertTrue("visible: la cinta sale", darkPixels(hidden = false) > 50)
        assertEquals("oculta: no sale", 0, darkPixels(hidden = true))
    }

    @Test
    fun migra_13_a_14_todo_queda_en_la_principal() {
        val name = File(dir, "m1314.db").path
        helper.createDatabase(name, 13).apply {
            fun put(table: String, vararg v: Pair<String, Any>) = insert(table, SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                for ((k, value) in v) when (value) {
                    is Int -> put(k, value); is Long -> put(k, value); is Float -> put(k, value); is String -> put(k, value)
                }
            })
            put("notebook", "id" to 1L, "title" to "A", "coverColor" to 0, "sortOrder" to 0, "createdAt" to 1L, "updatedAt" to 1L, "uid" to "n1")
            put("page", "id" to 1L, "notebookId" to 1L, "position" to 1f, "widthPt" to 1920f, "heightPt" to 2715f, "updatedAt" to 1L, "uid" to "p1")
            put("element", "id" to 1L, "pageId" to 1L, "type" to "TAPE", "zIndex" to 0, "left" to 0f, "top" to 0f,
                "right" to 10f, "bottom" to 10f, "createdAt" to 1L, "uid" to "e1")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 14, true)
        db.query("SELECT layerId FROM element").use { c -> assertTrue(c.moveToFirst()); assertTrue(c.isNull(0)) }
        db.close()
    }
}
