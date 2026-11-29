package com.gabi.gabnote.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncOp
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cada cambio local deja su fila en el outbox, y cada borrado su lápida, en la misma operación.
 * Base en memoria: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class SyncRecordTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repo = NoteRepository(db)
    private val sync = db.syncDao()

    @After
    fun close() = db.close()

    private fun tape(id: Long) = TapeItem(id, z = 0, x0 = 0f, y0 = 0f, x1 = 10f, y1 = 10f, width = 2f, design = 0)

    @Test
    fun crear_cuaderno_y_hojas() = runBlocking {
        val id = repo.createNotebook("A", 0, PageTemplate.BLANK)
        val nb = db.notebookDao().get(id)!!
        val first = repo.pagesOf(id).single()
        assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.NOTEBOOK, nb.uid)!!.op)
        assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.PAGE, first.uid)!!.op)

        // Hojas al final con posición fraccional creciente.
        val p2 = repo.addPage(id, PageTemplate.BLANK)
        val p3 = repo.addPage(id, PageTemplate.BLANK)
        assertEquals(listOf(0.0, 1.0, 2.0), repo.pagesOf(id).map { it.position })
        assertEquals(listOf(first.id, p2.id, p3.id), repo.pagesOf(id).map { it.id })
        assertNotNull(sync.outboxFor(SyncKind.PAGE, p3.uid))

        // Renombrar no duplica: sigue una sola fila por cuaderno.
        val before = sync.outboxCount()
        repo.renameNotebook(id, "B")
        repo.notebook(id) // espera a que la cola termine
        assertEquals(before, sync.outboxCount())
    }

    @Test
    fun elementos_agregados_y_borrados() = runBlocking {
        val nb = repo.createNotebook("A", 0, PageTemplate.BLANK)
        val page = repo.pagesOf(nb).single()
        repo.prepareIds()
        val a = repo.newElementId()
        val b = repo.newElementId()
        repo.persist(nb, page.id, Change(removed = emptyList(), added = listOf(tape(a), tape(b))))
        repo.notebook(nb)
        val uids = db.elementDao().uidsOf(listOf(a, b))
        assertEquals(2, uids.toSet().size)
        uids.forEach { assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.ELEMENT, it)!!.op) }

        // Borrar a: lápida + DELETE en el outbox (reemplaza al UPSERT pendiente).
        repo.persist(nb, page.id, Change(removed = listOf(tape(a)), added = emptyList()))
        repo.notebook(nb)
        val gone = uids.first { it !in db.elementDao().uidsOf(listOf(b)) }
        assertEquals(SyncKind.ELEMENT, sync.tombstone(gone)!!.kind)
        assertEquals(SyncOp.DELETE, sync.outboxFor(SyncKind.ELEMENT, gone)!!.op)
        assertNull(sync.tombstone(db.elementDao().uidsOf(listOf(b)).single()))
    }

    @Test
    fun borrar_cuaderno_y_etiqueta() = runBlocking {
        val nb = repo.createNotebook("A", 0, PageTemplate.BLANK)
        val page = repo.pagesOf(nb).single()
        val tagId = repo.addTag(TagEntity(notebookId = nb, pageId = page.id, name = "t", left = 0f, top = 0f,
            right = 1f, bottom = 1f, thumbFile = null, createdAt = 0))
        val tagUid = db.tagDao().uidOf(tagId)!!
        assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.TAG, tagUid)!!.op)

        repo.deleteTag(tagId)
        repo.notebook(nb)
        assertNotNull(sync.tombstone(tagUid))
        assertEquals(SyncOp.DELETE, sync.outboxFor(SyncKind.TAG, tagUid)!!.op)

        val nbUid = db.notebookDao().uidOf(nb)!!
        repo.deleteNotebook(context, nb)
        assertNull(repo.notebook(nb))
        assertEquals(SyncKind.NOTEBOOK, sync.tombstone(nbUid)!!.kind)
        assertEquals(SyncOp.DELETE, sync.outboxFor(SyncKind.NOTEBOOK, nbUid)!!.op)
        assertTrue(db.pageDao().pagesOf(nb).isEmpty())
    }
}
