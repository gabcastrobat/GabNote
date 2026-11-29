package com.gabi.gabnote.sync

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.canvas.TextItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Subida del outbox contra la nube en memoria. Base en memoria: no toca los cuadernos. */
@RunWith(AndroidJUnit4::class)
class SyncPushTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repo = NoteRepository(db)
    private val remote = FakeRemoteStore()
    private val prefs = SyncPrefs(context.getSharedPreferences("sync-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
    private val engine = SyncEngine(db, remote, prefs)

    @After
    fun close() {
        db.close()
        context.deleteSharedPreferences("sync-test")
    }

    private fun tape(id: Long) = TapeItem(id, z = 0, x0 = 0f, y0 = 0f, x1 = 10f, y1 = 10f, width = 2f, design = 1)

    /** Cuaderno con hoja, [n] cintas, un texto y una etiqueta. Devuelve (cuaderno, hoja). */
    private suspend fun seed(n: Int): Pair<Long, Long> {
        val nb = repo.createNotebook("Mate", 0xFF3366CC.toInt(), PageTemplate.BLANK)
        val page = repo.pagesOf(nb).single()
        repo.prepareIds()
        val items = List(n) { tape(repo.newElementId()) } +
            TextItem(repo.newElementId(), 0, "Hola", 0, -1, 10f, 10f, 20f, 0f, 50f, 20f)
        repo.persist(nb, page.id, Change(removed = emptyList(), added = items))
        repo.addTag(TagEntity(notebookId = nb, pageId = page.id, name = "Tema", left = 0f, top = 0f, right = 1f, bottom = 1f, thumbFile = null, createdAt = 1))
        repo.notebook(nb) // espera la cola
        return nb to page.id
    }

    @Test
    fun sube_todo_y_vacia_el_outbox() = runBlocking {
        seed(5)
        assertEquals(SyncEngine.Outcome.DONE, engine.pushAll())
        assertEquals(0, db.syncDao().outboxCount())
        assertEquals(1, remote.notebooks.size)
        assertEquals(1, remote.pages.size)
        assertEquals(6, remote.elements.size)
        assertEquals(1, remote.tags.size)
        val text = remote.elements.values.single { it.value.type == "TEXT" }.value
        assertEquals("Hola", text.data["text"].toString().trim('"'))
        val tapeRow = remote.elements.values.first { it.value.type == "TAPE" }.value
        assertEquals(remote.pages.keys.single(), tapeRow.pageUid)
        assertEquals(remote.notebooks.keys.single(), tapeRow.notebookUid)
    }

    @Test
    fun lotes_chicos_y_corte_de_red_a_mitad() = runBlocking {
        seed(450) // más que un lote de 200
        remote.failBeforeApply = 0
        // El 2º lote no llega: lo ya subido sale del outbox, el resto se queda.
        var calls = 0
        val flaky = object : RemoteStore by remote {
            override suspend fun push(batch: PushBatch): PushResult {
                calls++
                if (calls == 2) throw RemoteException.Network(java.io.IOException("corte"))
                return remote.push(batch)
            }
        }
        val e1 = SyncEngine(db, flaky, prefs)
        try {
            e1.pushAll(); fail("debía cortarse")
        } catch (e: RemoteException.Network) { /* esperado */ }
        val left = db.syncDao().outboxCount()
        assertTrue("quedó pendiente: $left", left in 1 until 454)
        assertTrue(remote.elements.isNotEmpty())
        // Vuelve la red: termina sin duplicar.
        assertEquals(SyncEngine.Outcome.DONE, e1.pushAll())
        assertEquals(0, db.syncDao().outboxCount())
        assertEquals(451, remote.elements.size)
    }

    @Test
    fun respuesta_perdida_no_duplica() = runBlocking {
        seed(3)
        remote.failAfterApply = 1 // la nube guarda, pero la app no se entera
        try {
            engine.pushAll(); fail("debía fallar")
        } catch (e: RemoteException.Network) { /* esperado */ }
        val seqAfterFirst = remote.seq
        assertTrue(db.syncDao().outboxCount() > 0)
        assertEquals(SyncEngine.Outcome.DONE, engine.pushAll()) // reintenta el mismo lote
        assertEquals(4, remote.elements.size)
        assertEquals(seqAfterFirst, remote.seq) // nada se volvió a escribir
    }

    @Test
    fun borrados_y_cuaderno_borrado() = runBlocking {
        val (nb, page) = seed(2)
        engine.pushAll()
        val oneTape = remote.elements.values.first { it.value.type == "TAPE" }.value
        val localId = db.elementDao().strokesForPage(page).size // (sin trazos: solo verifica que la hoja existe)
        assertEquals(0, localId)
        // Borrar un elemento: viaja su lápida.
        val ids = db.elementDao().tapesForPage(page).map { it.id }
        repo.persist(nb, page, Change(removed = listOf(tape(ids.first())), added = emptyList()))
        repo.notebook(nb)
        engine.pushAll()
        assertEquals(2, remote.elements.size) // 1 cinta + texto
        assertEquals(1, remote.tombstones.size)
        assertNotNull(oneTape)
        // Borrar el cuaderno: se lleva todo en la nube.
        repo.deleteNotebook(context, nb)
        repo.notebook(nb)
        engine.pushAll()
        assertTrue(remote.notebooks.isEmpty() && remote.pages.isEmpty() && remote.elements.isEmpty() && remote.tags.isEmpty())
        assertEquals(0, db.syncDao().outboxCount())
    }

    @Test
    fun carga_inicial_y_pausa() = runBlocking {
        seed(10)
        // Datos previos a la sincronización: se simula vaciando el outbox (como tras la migración).
        db.syncDao().deleteOutbox(db.syncDao().pendingOutbox(1000).map { it.id })
        assertEquals(0, db.syncDao().outboxCount())

        engine.bootstrapIfNeeded("usuario-1")
        val total = engine.bootstrapTotal.value
        assertEquals(1 + 1 + 11 + 1, total)
        engine.setPaused(true)
        assertEquals(SyncEngine.Outcome.PAUSED, engine.pushAll())
        assertEquals(0, remote.pushCalls)
        engine.setPaused(false)
        assertEquals(SyncEngine.Outcome.DONE, engine.pushAll())
        assertEquals(11, remote.elements.size)
        assertEquals(0, engine.bootstrapTotal.value) // la tarjeta desaparece al terminar
        // La misma cuenta no repite la carga inicial.
        engine.bootstrapIfNeeded("usuario-1")
        assertEquals(0, db.syncDao().outboxCount())
        assertFalse(engine.paused.value)
    }
}
