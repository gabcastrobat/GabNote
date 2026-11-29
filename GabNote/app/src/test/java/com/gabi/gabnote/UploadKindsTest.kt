package com.gabi.gabnote

import com.gabi.gabnote.sync.FileKind
import com.gabi.gabnote.sync.FileSync
import org.junit.Assert.assertEquals
import org.junit.Test

/** Cada tipo de archivo se sube en alguno de los dos trabajos (en la Etapa 26 faltaban las plantillas). */
class UploadKindsTest {
    @Test
    fun todos_los_tipos_se_suben() {
        val all = FileSync.uploadKinds(pdf = false) + FileSync.uploadKinds(pdf = true)
        assertEquals(FileKind.entries.toSet(), all.toSet())
        // Lo pesado solo con WiFi: PDF y, desde la Etapa 30a, las grabaciones.
        assertEquals(listOf(FileKind.PDF, FileKind.RECORDINGS), FileSync.uploadKinds(pdf = true))
    }
}
