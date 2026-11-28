package com.gabi.gabnote.data

import android.graphics.Color
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.ImageItem
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.canvas.TextItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncOp
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Acciones del panel de hojas (Etapa 20b): insertar, duplicar, mover y borrar, con su registro
 * para sincronizar. Base en memoria: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class PageActionsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repo = NoteRepository(db)
    private val sync = db.syncDao()

    @After
    fun close() = db.close()

    private suspend fun notebookWith(pages: Int): Long {
        val nb = repo.createNotebook("A", 0, PageTemplate.BLANK)
        repo.pagesOf(nb)
        repeat(pages - 1) { repo.addPage(nb, PageTemplate.BLANK) }
        return nb
    }

    private suspend fun ids(nb: Long) = repo.pagesOf(nb).map { it.id }

    private suspend fun tag(nb: Long, pageId: Long): Long = repo.addTag(
        TagEntity(notebookId = nb, pageId = pageId, name = "t", left = 0f, top = 0f, right = 1f, bottom = 1f,
            thumbFile = null, createdAt = 0)
    )

    /** Una cinta, una foto y un texto en la hoja. */
    private suspend fun fill(nb: Long, pageId: Long) {
        repo.prepareIds()
        val items = listOf(
            TapeItem(repo.newElementId(), 0, 0f, 0f, 100f, 0f, 20f, 1),
            ImageItem(repo.newElementId(), 1, "foto.webp", sticker = false, cx = 50f, cy = 50f, w = 40f, h = 30f, rotation = 0f),
            TextItem(repo.newElementId(), 2, "hola", 0, Color.BLUE, 10f, 10f, 30f, 0f, 60f, 30f),
        )
        repo.persist(nb, pageId, Change(removed = emptyList(), added = items))
        repo.notebook(nb) // espera a que la cola termine
    }

    @Test
    fun insertar_antes_y_despues_sin_tocar_las_demas() = runBlocking {
        val nb = notebookWith(3)
        val before = repo.pagesOf(nb)
        val outbox = sync.outboxCount()

        val mid = repo.insertPage(nb, 1, PageTemplate.LINED)
        val first = repo.insertPage(nb, 0, PageTemplate.GRID)
        val pages = repo.pagesOf(nb)
        assertEquals(listOf(first.id, before[0].id, mid.id, before[1].id, before[2].id), pages.map { it.id })
        assertEquals(PageTemplate.LINED.id, pages[2].templateId)
        assertEquals(0.5, pages[2].position, 0.0)
        assertEquals(-1.0, pages[0].position, 0.0)
        // Las demás conservan su posición: solo se suben las dos nuevas.
        assertEquals(before.map { it.position }, listOf(pages[1], pages[3], pages[4]).map { it.position })
        assertEquals(outbox + 2, sync.outboxCount())
        assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.PAGE, mid.uid)!!.op)
    }

    @Test
    fun duplicar_copia_todo_y_conserva_la_pagina_del_pdf() = runBlocking {
        val nb = repo.createPdfNotebook("PDF", 0, "libro.pdf", 3)
        val source = repo.pagesOf(nb)[1]
        fill(nb, source.id)
        val tagId = tag(nb, source.id)

        val copy = repo.duplicatePage(nb, source.id)!!
        val pages = repo.pagesOf(nb)
        assertEquals(copy.id, pages[2].id) // justo después de la original
        assertEquals(1, pages[2].pdfPage)
        assertNotEquals(source.uid, copy.uid)

        val original = db.elementDao().elementsOfPage(source.id)
        val copied = db.elementDao().elementsOfPage(copy.id)
        assertEquals(3, copied.size)
        assertTrue(copied.map { it.id }.none { it in original.map { o -> o.id } })
        assertTrue(copied.map { it.uid }.none { it in original.map { o -> o.uid } })
        assertEquals(original.map { it.type }.sorted(), copied.map { it.type }.sorted())
        assertEquals("foto.webp", db.elementDao().imageDataOfPage(copy.id).single().file)
        assertEquals("hola", db.elementDao().textDataOfPage(copy.id).single().text)
        assertEquals(1, db.elementDao().tapeDataOfPage(copy.id).single().design)
        copied.forEach { assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.ELEMENT, it.uid)!!.op) }
        assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.PAGE, copy.uid)!!.op)

        // La etiqueta se queda en la original.
        assertEquals(source.id, db.tagDao().get(tagId)!!.pageId)
    }

    @Test
    fun mover_lleva_sus_etiquetas_y_renumera_si_hay_empate() = runBlocking {
        val nb = notebookWith(4)
        val (a, b, c, d) = ids(nb)
        val tagId = tag(nb, a)

        repo.movePage(nb, a, 2)
        assertEquals(listOf(b, c, a, d), ids(nb))
        repo.movePage(nb, a, 3)
        assertEquals(listOf(b, c, d, a), ids(nb))
        repo.movePage(nb, a, 0)
        assertEquals(listOf(a, b, c, d), ids(nb))
        assertEquals(a, db.tagDao().get(tagId)!!.pageId)
        assertEquals(SyncOp.UPSERT, sync.outboxFor(SyncKind.PAGE, db.pageDao().get(a)!!.uid)!!.op)

        // Empate (como si b y c llegaran de dos dispositivos con la misma posición).
        db.pageDao().setPosition(c, db.pageDao().get(b)!!.position, 0)
        val order = ids(nb)
        repo.movePage(nb, d, 2) // entre las dos empatadas
        val after = repo.pagesOf(nb)
        assertEquals(order.filter { it != d }.toMutableList().apply { add(2, d) }, after.map { it.id })
        assertEquals(after.size, after.map { it.position }.toSet().size) // ya no hay empates
    }

    @Test
    fun borrar_deja_una_lapida_y_se_lleva_elementos_y_etiquetas() = runBlocking {
        val nb = notebookWith(2)
        val (a, b) = ids(nb)
        fill(nb, a)
        val tagId = tag(nb, a)
        val uid = db.pageDao().get(a)!!.uid

        assertTrue(repo.deletePage(nb, a))
        assertEquals(listOf(b), ids(nb))
        assertTrue(db.elementDao().elementsOfPage(a).isEmpty())
        assertNull(db.tagDao().get(tagId))
        assertEquals(SyncKind.PAGE, sync.tombstone(uid)!!.kind)
        assertEquals(SyncOp.DELETE, sync.outboxFor(SyncKind.PAGE, uid)!!.op)

        // La última hoja no se borra.
        assertFalse(repo.deletePage(nb, b))
        assertNotNull(db.pageDao().get(b))
    }
}
