package com.gabi.gabnote.sync

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.AudioStamp
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.Erasers
import com.gabi.gabnote.canvas.InkItem
import com.gabi.gabnote.canvas.PageDocument
import com.gabi.gabnote.canvas.durationMs
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.Pens
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Etapa 30b: trazos con el momento de la grabación. Bases en memoria: no toca los cuadernos. */
@RunWith(AndroidJUnit4::class)
class StrokeAudioTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cloud = FakeRemoteStore()
    private val dir = File(context.cacheDir, "stroke-audio-test").apply { deleteRecursively(); mkdirs() }

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    inner class Device(private val name: String) {
        val db: GabNoteDatabase = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
        val repo = NoteRepository(db)
        private val prefs = SyncPrefs(context.getSharedPreferences("sa-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        private val engine = SyncEngine(db, cloud, prefs)
        private val applier = SyncApplier(db, repo, cloud)
        suspend fun sync() { engine.pushAll(); applier.pullAll() }
        suspend fun flush() = repo.notebook(0)
        fun close() { db.close(); context.deleteSharedPreferences("sa-$name") }
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String) = Device(name).also { devices += it }

    @After
    fun close() {
        devices.forEach { it.close() }
        dir.deleteRecursively()
    }

    private var nextId = 5000L

    /** Trazo horizontal de [x0] a [x1] que tarda [ms] en dibujarse. */
    private fun ink(x0: Float, x1: Float, y: Float = 300f, ms: Long = 800): InkItem {
        val batch = MutableStrokeInputBatch()
        val input = StrokeInput()
        val n = 30
        for (i in 0 until n) {
            val t = i / (n - 1f)
            input.update(x = x0 + (x1 - x0) * t, y = y, elapsedTimeMillis = (ms * t).toLong(), toolType = InputToolType.STYLUS, pressure = 0.6f)
            batch.add(input)
        }
        return InkItem(nextId++, 0, PenType.BALLPOINT, Stroke(Pens.brush(PenType.BALLPOINT, 6f), batch))
    }

    @Test
    fun el_trazo_guarda_cuando_bajo_el_lapiz_y_los_pedazos_lo_heredan() {
        val doc = PageDocument(emptyList(), { nextId++ }, {})
        val sinGrabar = ink(100f, 400f)
        doc.commit(Change(emptyList(), listOf(sinGrabar)))
        assertNull("sin grabar: nada", doc.audioOf[sinGrabar.id])

        doc.audioClock = { AudioStamp("grab-1", 65_000) }
        val a = ink(100f, 900f, ms = 800)
        assertEquals(800L, a.durationMs())
        doc.commit(Change(emptyList(), listOf(a)))
        // Se terminó en 65 s y duró 0.8 s: se empezó en 64.2 s.
        assertEquals(AudioStamp("grab-1", 64_200), doc.audioOf[a.id])

        // Otro trazo, más tarde, en otra fila.
        doc.audioClock = { AudioStamp("grab-1", 90_000) }
        val b = ink(100f, 900f, y = 600f, ms = 500)
        doc.commit(Change(emptyList(), listOf(b)))

        // El borrador por área corta los dos en un mismo gesto (dos tramos cortos, como los del
        // lápiz): cada pedazo conserva el momento del trazo del que salió.
        doc.audioClock = { AudioStamp("grab-1", 120_000) }
        val (r1, a1) = Erasers.cut(listOf(a), 500f, 290f, 500f, 310f, 30f) { nextId++ }
        val (r2, a2) = Erasers.cut(listOf(b), 500f, 590f, 500f, 610f, 30f) { nextId++ }
        val removed = r1 + r2
        val added = a1 + a2
        assertEquals(2, removed.size)
        assertEquals(4, added.size)
        doc.commit(Change(removed, added))
        for (piece in added) {
            val expected = if (piece.bounds!!.yMin < 450f) 64_200L else 89_500L
            assertEquals(AudioStamp("grab-1", expected), doc.audioOf[piece.id])
        }
        // Mover (mismos ids) no cambia nada; deshacer y rehacer tampoco lo pierden.
        doc.undo()
        assertEquals(AudioStamp("grab-1", 64_200), doc.audioOf[a.id])
        doc.redo()
        assertTrue(added.all { doc.audioOf.containsKey(it.id) })
    }

    @Test
    fun el_momento_se_guarda_y_llega_al_otro_dispositivo() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val nb = tablet.repo.createNotebook("Física", 0, PageTemplate.BLANK)
        val page = tablet.repo.pagesOf(nb).single()
        lateinit var doc: PageDocument
        doc = PageDocument(emptyList(), { nextId++ }) { tablet.repo.persist(nb, page.id, it, doc.layerOf, doc.audioOf) }
        doc.audioClock = { AudioStamp("8f1c5a0e-1b2c-4d3e-9f00-000000000030", 12_000) }
        val a = ink(100f, 500f, ms = 1_000)
        doc.commit(Change(emptyList(), listOf(a)))
        doc.audioClock = { null }
        val b = ink(100f, 500f, y = 700f)
        doc.commit(Change(emptyList(), listOf(b)))
        tablet.flush()
        assertEquals(mapOf(a.id to AudioStamp("8f1c5a0e-1b2c-4d3e-9f00-000000000030", 11_000)), tablet.repo.elementAudio(page.id))

        tablet.sync(); phone.sync()
        val phonePage = phone.db.syncApplyDao().page(page.uid)!!
        assertEquals(
            listOf(AudioStamp("8f1c5a0e-1b2c-4d3e-9f00-000000000030", 11_000)),
            phone.repo.elementAudio(phonePage.id).values.toList(),
        )
    }

    @Test
    fun migra_15_a_16_lo_de_antes_queda_sin_audio() {
        val name = File(dir, "m1516.db").path
        helper.createDatabase(name, 15).apply {
            fun put(table: String, vararg v: Pair<String, Any>) = insert(table, SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                for ((k, value) in v) when (value) {
                    is Int -> put(k, value); is Long -> put(k, value); is Float -> put(k, value); is String -> put(k, value)
                }
            })
            put("notebook", "id" to 1L, "title" to "A", "coverColor" to 0, "sortOrder" to 0, "createdAt" to 1L, "updatedAt" to 1L, "uid" to "n1")
            put("page", "id" to 1L, "notebookId" to 1L, "position" to 1f, "widthPt" to 1920f, "heightPt" to 2715f, "updatedAt" to 1L, "uid" to "p1")
            put("element", "id" to 1L, "pageId" to 1L, "type" to "STROKE", "zIndex" to 0, "left" to 0f, "top" to 0f,
                "right" to 10f, "bottom" to 10f, "createdAt" to 1L, "uid" to "e1")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 16, true)
        db.query("SELECT audioUid, audioMs FROM element").use { c ->
            assertTrue(c.moveToFirst()); assertTrue(c.isNull(0)); assertTrue(c.isNull(1))
        }
        db.close()
    }
}
