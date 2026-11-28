package com.gabi.gabnote.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Etapa 25a: etiquetas para la búsqueda, con su cuaderno y el número de su hoja. En memoria. */
@RunWith(AndroidJUnit4::class)
class TagSearchTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repo = NoteRepository(db)

    @After
    fun close() = db.close()

    @Test
    fun cada_etiqueta_sabe_su_cuaderno_y_su_hoja() = runBlocking {
        val nb = repo.createNotebook("Física", 0, PageTemplate.BLANK)
        repo.insertPage(nb, 1, PageTemplate.BLANK)
        repo.insertPage(nb, 2, PageTemplate.BLANK)
        val pages = repo.pagesOf(nb)
        assertEquals(3, pages.size)
        repo.addTag(TagEntity(notebookId = nb, pageId = pages[2].id, name = "Ondas", left = 0f, top = 0f, right = 10f, bottom = 10f, thumbFile = null, createdAt = 1))
        repo.addTag(TagEntity(notebookId = nb, pageId = pages[0].id, name = "Índice", left = 0f, top = 0f, right = 10f, bottom = 10f, thumbFile = null, createdAt = 2))
        val rows = repo.observeAllTags().first()
        assertEquals(listOf("Índice" to 1, "Ondas" to 3), rows.map { it.tag.name to it.pageNumber }.sortedBy { it.second })
        assertEquals(setOf("Física"), rows.map { it.notebookTitle }.toSet())
    }
}
