package com.gabi.gabnote.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.SyncInboxEntity
import com.gabi.gabnote.data.entity.SyncKind
import com.gabi.gabnote.data.entity.SyncOp
import com.gabi.gabnote.data.entity.SyncOutboxEntity
import com.gabi.gabnote.data.entity.TombstoneEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Etapa 44: qué lápidas se quitan. Base en memoria: no toca los cuadernos. */
@RunWith(AndroidJUnit4::class)
class TombstonePurgeDaoTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()

    @After
    fun close() = db.close()

    @Test
    fun onlyOldAndAlreadyUploadedTombstonesGo() = runBlocking {
        val day = 24L * 60 * 60 * 1000
        val now = 1_000 * day
        val old = now - 90 * day
        val sync = db.syncDao()
        sync.insertTombstones(
            listOf(
                TombstoneEntity("vieja-subida", SyncKind.ELEMENT, old),
                TombstoneEntity("vieja-sin-subir", SyncKind.ELEMENT, old),
                TombstoneEntity("vieja-en-inbox", SyncKind.PAGE, old),
                TombstoneEntity("nueva", SyncKind.ELEMENT, now - 10 * day),
            )
        )
        // Su borrado todavía no subió.
        sync.insertOutbox(listOf(SyncOutboxEntity(kind = SyncKind.ELEMENT, uid = "vieja-sin-subir", op = SyncOp.DELETE, createdAt = old)))
        // Algo bajado que espera aplicarse la menciona.
        db.syncApplyDao().insertInbox(listOf(SyncInboxEntity(kind = "ELEMENT", body = "{\"uid\":\"x\",\"page_uid\":\"vieja-en-inbox\"}")))

        val before = TombstonePurge.cutoff(now)
        assertEquals(4, sync.tombstoneCount())
        assertEquals(1, sync.purgeableTombstones(before))
        assertEquals(1, sync.purgeTombstones(before))

        assertNull(sync.tombstone("vieja-subida"))
        assertNotNull(sync.tombstone("vieja-sin-subir"))
        assertNotNull(sync.tombstone("vieja-en-inbox"))
        assertNotNull(sync.tombstone("nueva"))
    }
}
