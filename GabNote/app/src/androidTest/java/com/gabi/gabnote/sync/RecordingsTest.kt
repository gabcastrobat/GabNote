package com.gabi.gabnote.sync

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.audio.RecordingPlayer
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.RecordingEntity
import com.gabi.gabnote.data.media.RecordingFiles
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 30a: grabaciones. Bases en memoria, una nube en memoria y carpetas de prueba en la caché:
 * no toca los cuadernos. La prueba del micrófono graba 2 s en un archivo de prueba y lo borra.
 */
@RunWith(AndroidJUnit4::class)
class RecordingsTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cloud = FakeRemoteStore()
    private val dir = File(context.cacheDir, "recordings-test").apply { deleteRecursively(); mkdirs() }

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    inner class Device(private val name: String) {
        val db: GabNoteDatabase = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
        val repo = NoteRepository(db)
        val audioDir = File(dir, name).apply { mkdirs() }
        private val prefs = SyncPrefs(context.getSharedPreferences("rec-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        private val engine = SyncEngine(db, cloud, prefs)
        private val applier = SyncApplier(db, repo, cloud)
        val files = FileSync(context, db, cloud) { if (it == FileKind.RECORDINGS) audioDir else File(dir, "otros") }
        suspend fun sync() { engine.pushAll(); applier.pullAll() }
        suspend fun flush() = repo.notebook(0)
        fun close() { db.close(); context.deleteSharedPreferences("rec-$name") }
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String) = Device(name).also { devices += it }

    @After
    fun close() {
        devices.forEach { it.close() }
        dir.deleteRecursively()
    }

    @Test
    fun la_grabacion_y_su_audio_llegan_al_otro_y_se_borran_en_los_dos() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val nb = tablet.repo.createNotebook("Historia", 0, PageTemplate.BLANK)
        val name = RecordingFiles.newName()
        File(tablet.audioDir, name).writeBytes(ByteArray(3000) { it.toByte() })
        tablet.repo.addRecording(nb, name, 61_000, 1_700_000_000_000)
        tablet.sync()
        // El audio sube solo con WiFi (mismo trabajo que los PDF).
        assertEquals(1, tablet.files.uploadPending(FileSync.uploadKinds(pdf = true)))
        assertTrue("recordings/$name" in cloud.files)

        phone.sync()
        val phoneNb = phone.db.syncApplyDao().notebook(tablet.repo.notebook(nb)!!.uid)!!
        val rec = phone.db.recordingDao().observeForNotebook(phoneNb.id).first().single()
        assertEquals(name, rec.file)
        assertEquals(61_000L, rec.durationMs)
        assertTrue(phone.files.download(FileKind.RECORDINGS, name))
        assertEquals(3000L, File(phone.audioDir, name).length())

        // Borrar en el celular llega a la tablet.
        assertEquals(name, phone.repo.deleteRecording(rec.id))
        phone.sync(); tablet.sync()
        assertTrue(tablet.db.recordingDao().observeForNotebook(nb).first().isEmpty())
        assertEquals(0, tablet.db.syncDao().fileReferences(name))
    }

    @Test
    fun borrar_el_cuaderno_se_lleva_sus_grabaciones() = runBlocking {
        val tablet = device("tablet2")
        val phone = device("phone2")
        val nb = tablet.repo.createNotebook("Química", 0, PageTemplate.BLANK)
        tablet.repo.addRecording(nb, RecordingFiles.newName(), 5_000, 1L)
        tablet.repo.addRecording(nb, RecordingFiles.newName(), 9_000, 2L)
        tablet.sync(); phone.sync()
        val uid = tablet.repo.notebook(nb)!!.uid
        val phoneNb = phone.db.syncApplyDao().notebook(uid)!!
        assertEquals(listOf(9_000L, 5_000L), phone.db.recordingDao().observeForNotebook(phoneNb.id).first().map { it.durationMs })

        tablet.repo.deleteNotebook(context, nb)
        tablet.flush()
        tablet.sync(); phone.sync()
        assertTrue(cloud.recordings.isEmpty())
        assertNull(phone.db.syncApplyDao().notebook(uid))
        assertTrue(phone.db.recordingDao().allFiles().isEmpty())
    }

    @Test
    fun graba_aac_y_se_escucha_mas_rapido() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        val name = "prueba-${System.nanoTime()}.m4a"
        val file = RecordingFiles.file(context, name)
        try {
            // Los mismos ajustes que RecordingService.
            val rec = MediaRecorder(context).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioChannels(1)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(64_000)
                setOutputFile(file.path)
                prepare()
                start()
            }
            Thread.sleep(2_000)
            rec.stop()
            rec.release()
            val duration = MediaMetadataRetriever().use {
                it.setDataSource(file.path)
                assertEquals("audio/mp4", it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE))
                it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            }
            assertTrue("dura unos 2 s: $duration", duration in 1_500..2_600)
            // ~64 kbps: 2 s son unos 16 KB.
            assertTrue("tamaño ${file.length()}", file.length() in 8_000..40_000)

            // Reproductor: abre, avanza a 1.5× y ⏩ 10 s llega al final sin pasarse.
            runBlocking {
                withContext(Dispatchers.Main) {
                    val scope = CoroutineScope(Dispatchers.Main)
                    val player = RecordingPlayer(context, scope)
                    player.nextSpeed(); player.nextSpeed()
                    assertEquals(1.5f, player.speed)
                    assertNull(player.toggle(RecordingEntity(id = 1, notebookId = 1, file = name, durationMs = duration, createdAt = 0)))
                    assertTrue(player.playing)
                    assertEquals(1L, player.currentId)
                    // Etapa 30b: tocar un trazo hecho en el segundo 1.5 empieza 1 s antes.
                    val rec = RecordingEntity(id = 1, notebookId = 1, file = name, durationMs = duration, createdAt = 0)
                    assertNull(player.playAt(rec, 1_500))
                    assertEquals(500L, player.positionMs)
                    assertTrue(player.playing)
                    player.forward()
                    assertEquals(player.durationMs, player.positionMs)
                    player.release()
                    scope.cancel()
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun migra_14_a_15_con_la_tabla_de_grabaciones() {
        val name = File(dir, "m1415.db").path
        helper.createDatabase(name, 14).apply {
            insert("notebook", SQLiteDatabase.CONFLICT_ABORT, ContentValues().apply {
                put("id", 1L); put("title", "A"); put("coverColor", 0); put("sortOrder", 0)
                put("createdAt", 1L); put("updatedAt", 1L); put("uid", "n1")
            })
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 15, true)
        db.query("SELECT COUNT(*) FROM recording").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
        db.close()
    }
}
