package com.gabi.gabnote.sync

import com.gabi.gabnote.data.dao.PageTextCloudRow
import org.junit.Assert.assertEquals
import org.junit.Test

/** Etapa 50: qué texto se sube y en qué lotes. */
class PageTextUploadTest {

    private fun row(uid: String, updatedAt: Long, text: String = "texto") =
        PageTextCloudRow(pageUid = uid, notebookUid = "nb", text = text, updatedAt = updatedAt)

    @Test
    fun soloSubeLoQueLaNubeNoTieneOTieneDistinto() {
        val local = listOf(row("a", 10), row("b", 20), row("c", 30))
        val cloud = mapOf("a" to 10L, "b" to 15L)
        assertEquals(listOf("b", "c"), PageTextUpload.changed(local, cloud).map { it.pageUid })
    }

    @Test
    fun comparaUidSinImportarMayusculas() {
        // Postgres devuelve los uuid en minúscula.
        val local = listOf(row("ABC-1", 10))
        assertEquals(0, PageTextUpload.changed(local, mapOf("abc-1" to 10L)).size)
    }

    @Test
    fun nadaQueSubirNoArmaLotes() {
        assertEquals(0, PageTextUpload.batches(emptyList()).size)
    }

    @Test
    fun partePorCantidadDeFilas() {
        val rows = (1..250).map { PageTextDto("p$it", "nb", "x", 1) }
        assertEquals(listOf(100, 100, 50), PageTextUpload.batches(rows).map { it.size })
    }

    @Test
    fun parteEnLotesSinPasarseDeCaracteres() {
        val big = "x".repeat(1000)
        val rows = (1..5).map { PageTextDto("p$it", "nb", big, 1) }
        val batches = PageTextUpload.batches(rows, maxRows = 100, maxChars = 2500)
        assertEquals(listOf(2, 2, 1), batches.map { it.size })
    }

    @Test
    fun unaHojaEnormeVaSola() {
        val rows = listOf(PageTextDto("big", "nb", "x".repeat(10_000), 1), PageTextDto("small", "nb", "y", 1))
        val batches = PageTextUpload.batches(rows, maxChars = 1000)
        assertEquals(listOf(listOf("big"), listOf("small")), batches.map { b -> b.map { it.pageUid } })
    }
}
