package com.gabi.gabnote.backup

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Etapa 48: archivos grandes una sola vez para los backups automáticos. */
class SharedFilesTest {

    @Test
    fun nombreEnLaSubcarpeta() {
        assertEquals("recordings_abc.m4a", SharedFiles.nameFor("recordings/abc.m4a"))
        assertEquals("pdf_3f2a.pdf", SharedFiles.nameFor("pdf/3f2a.pdf"))
    }

    @Test
    fun soloSeCopiaLoQueFaltaOQuedoCortado() {
        val wanted = mapOf("a" to 100L, "b" to 200L, "c" to 300L)
        val existing = mapOf("a" to 100L, "b" to 50L) // b quedó cortado, c falta
        assertEquals(setOf("b", "c"), SharedFiles.toCopy(wanted, existing).toSet())
        assertTrue(SharedFiles.toCopy(wanted, wanted).isEmpty())
    }

    @Test
    fun seBorraSoloLoQueNingunBackupUsa() {
        val existing = listOf("a", "b", "c")
        assertEquals(listOf("c"), SharedFiles.toDelete(existing, setOf("a", "b")))
        assertTrue(SharedFiles.toDelete(existing, setOf("a", "b", "c")).isEmpty())
    }

    @Test
    fun unManifestViejoSeLeeComoCompleto() {
        // Backup de antes de la etapa 48: sin "external".
        val old = """{"app":"GabNote","format":1,"schemaVersion":20,"createdAt":1,"notebooks":2,"files":5}"""
        val m = Json { ignoreUnknownKeys = true }.decodeFromString(Backup.Manifest.serializer(), old)
        assertEquals(Backup.FORMAT_COMPLETE, m.format)
        assertTrue(m.external.isEmpty())
    }

    @Test
    fun elManifestSeLeeSinDescomprimirElResto() {
        val m = Backup.Manifest(
            schemaVersion = 20, createdAt = 5, format = Backup.FORMAT_SHARED,
            external = listOf(Backup.External("recordings/abc.m4a", 1234)),
        )
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(Json.encodeToString(Backup.Manifest.serializer(), m).encodeToByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("db/gabnote.db"))
                zip.write(ByteArray(10))
                zip.closeEntry()
            }
        }.toByteArray()
        val read = Backup.readManifest(ByteArrayInputStream(bytes))
        assertNotNull(read)
        assertEquals(listOf(Backup.External("recordings/abc.m4a", 1234)), read!!.external)
        assertEquals(Backup.FORMAT_SHARED, read.format)
        // Algo que no es un backup.
        assertNull(Backup.readManifest(ByteArrayInputStream("hola".encodeToByteArray())))
    }
}
