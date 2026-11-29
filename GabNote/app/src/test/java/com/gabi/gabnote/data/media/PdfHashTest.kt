package com.gabi.gabnote.data.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

/** El nombre de los PDF nuevos es el SHA-256 del archivo, calculado al copiarlo por bloques. */
class PdfHashTest {

    @Test
    fun hash_conocido() {
        val out = File.createTempFile("hash", ".tmp").apply { deleteOnExit() }
        val hash = PdfFiles.copyWithSha256(ByteArrayInputStream("abc".toByteArray()), out)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash)
        assertEquals("abc", out.readText())
    }

    @Test
    fun archivo_grande_varios_bloques() {
        // 1 MB + algo: obliga a leer en muchos bloques de 64 KB.
        val data = ByteArray(1_048_576 + 12_345) { (it * 31 + 7).toByte() }
        val out = File.createTempFile("hash", ".tmp").apply { deleteOnExit() }
        val hash = PdfFiles.copyWithSha256(ByteArrayInputStream(data), out)
        val expected = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        assertEquals(expected, hash)
        assertArrayEquals(data, out.readBytes())
    }
}
