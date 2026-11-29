package com.gabi.gabnote.backup

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Etapa 21. Exporta la base de verdad a la caché y la revisa como si se fuera a restaurar, pero
 * nunca confirma: no cambia nada de lo guardado (lo preparado se descarta al terminar).
 */
@RunWith(AndroidJUnit4::class)
class BackupTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "backup-test").apply { deleteRecursively(); mkdirs() }

    @After
    fun clean() {
        Backup.discardStaged(context)
        dir.deleteRecursively()
    }

    @Test
    fun exporta_y_revisa_la_base_real() = runBlocking {
        val zipFile = File(dir, "real.zip")
        val start = System.currentTimeMillis()
        val made = zipFile.outputStream().use { Backup.export(context, it) }
        val ms = System.currentTimeMillis() - start
        android.util.Log.i("GabNoteBackupTest", "backup: ${made.bytes} bytes en $ms ms, ${made.manifest}")
        assertEquals(made.bytes, zipFile.length())
        ZipFile(zipFile).use { z ->
            assertTrue(z.getEntry("manifest.json") != null)
            assertTrue(z.getEntry("db/gabnote.db") != null)
            val media = z.entries().toList().count { !it.name.startsWith("db/") && it.name != "manifest.json" && !it.name.startsWith("page-thumbs/") }
            assertEquals(made.manifest.files, media)
        }
        val staged = Backup.stageRestore(context, Uri.fromFile(zipFile))
        assertTrue((staged as? Backup.Staged.Failed)?.message ?: "", staged is Backup.Staged.Ok)
        staged as Backup.Staged.Ok
        assertEquals(made.manifest.notebooks, staged.manifest.notebooks)
        assertEquals(made.manifest.elements, staged.manifest.elements)
        assertEquals(null, staged.migratedFrom)
    }

    @Test
    fun rechaza_un_backup_de_una_version_mas_nueva() {
        val db = File(dir, "nuevo.db")
        SQLiteDatabase.openOrCreateDatabase(db, null).use { it.version = 99 }
        val zipFile = File(dir, "nuevo.zip")
        ZipOutputStream(zipFile.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("manifest.json"))
            z.write("""{"schemaVersion":99,"createdAt":1}""".encodeToByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("db/gabnote.db"))
            z.write(db.readBytes())
            z.closeEntry()
        }
        val staged = Backup.stageRestore(context, Uri.fromFile(zipFile))
        assertTrue(staged is Backup.Staged.Failed)
        assertTrue((staged as Backup.Staged.Failed).message.contains("más nueva"))
    }

    @Test
    fun rechaza_un_zip_que_no_es_backup() {
        val zipFile = File(dir, "otro.zip")
        ZipOutputStream(zipFile.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("../../escapar.txt"))
            z.write(1)
            z.closeEntry()
        }
        val staged = Backup.stageRestore(context, Uri.fromFile(zipFile))
        assertTrue(staged is Backup.Staged.Failed)
        assertTrue(!File(context.filesDir, "escapar.txt").exists())
    }
}
