package com.gabi.gabnote.sync

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Dos dispositivos simulados (cada uno con su base en memoria) contra la misma nube en memoria.
 * Prueba las reglas de conflicto de la Etapa 18. No toca los cuadernos de verdad.
 */
@RunWith(AndroidJUnit4::class)
class TwoDevicesTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val cloud = FakeRemoteStore()

    inner class Device(name: String, remote: RemoteStore = cloud) {
        val db: GabNoteDatabase = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
        val repo = NoteRepository(db)
        private val prefs = SyncPrefs(context.getSharedPreferences("two-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        val engine = SyncEngine(db, remote, prefs)
        val applier = SyncApplier(db, repo, remote)

        suspend fun sync(pageSize: Int = SyncApplier.PAGE_SIZE): RemoteChanges {
            engine.pushAll()
            return applier.pullAll(pageSize)
        }

        private fun strings(sql: String): List<String> =
            db.openHelper.readableDatabase.query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

        fun elementUids() = strings("SELECT uid FROM element ORDER BY uid")
        fun pageUidsInOrder(notebookUid: String) =
            strings("SELECT p.uid FROM page p JOIN notebook n ON n.id = p.notebookId WHERE n.uid = '$notebookUid' ORDER BY p.position, p.uid")
        fun notebookUids() = strings("SELECT uid FROM notebook ORDER BY uid")
        fun title(uid: String) = strings("SELECT title FROM notebook WHERE uid = '$uid'").singleOrNull()

        suspend fun notebookId(uid: String) = db.syncApplyDao().notebook(uid)!!.id
        suspend fun pageId(uid: String) = db.syncApplyDao().page(uid)!!.id

        /** Dibuja [n] cintas en la hoja y espera a que se guarden. */
        suspend fun draw(notebookUid: String, pageUid: String, n: Int) {
            repo.prepareIds()
            val items = List(n) { TapeItem(repo.newElementId(), 0, 0f, 0f, 10f, 10f, 2f, 0) }
            val nb = notebookId(notebookUid)
            repo.persist(nb, pageId(pageUid), Change(emptyList(), items))
            repo.notebook(nb)
        }

        /** Borra el elemento [uid] como lo haría el borrador. */
        suspend fun erase(notebookUid: String, uid: String) {
            val e = db.syncApplyDao().element(uid)!!
            val nb = notebookId(notebookUid)
            repo.persist(nb, e.pageId, Change(listOf(TapeItem(e.id, 0, 0f, 0f, 1f, 1f, 1f, 0)), emptyList()))
            repo.notebook(nb)
        }

        fun close() {
            db.close()
            context.deleteSharedPreferences("two-$name")
        }

        private val name = name
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String, remote: RemoteStore = cloud) = Device(name, remote).also { devices += it }

    @After
    fun close() = devices.forEach { it.close() }

    /** Tablet con un cuaderno de una hoja, y celular ya sincronizado con ella. */
    private suspend fun pair(): Triple<Device, Device, Pair<String, String>> {
        val tablet = device("tablet")
        val phone = device("phone")
        val nb = tablet.repo.createNotebook("Mate", 0, PageTemplate.BLANK)
        val nbUid = tablet.db.notebookDao().uidOf(nb)!!
        val pageUid = tablet.repo.pagesOf(nb).single().uid
        tablet.sync()
        phone.sync()
        assertEquals(listOf(nbUid), phone.notebookUids())
        return Triple(tablet, phone, nbUid to pageUid)
    }

    @Test
    fun los_dos_dibujan_en_la_misma_hoja() = runBlocking {
        val (tablet, phone, ids) = pair()
        val (nb, page) = ids
        tablet.draw(nb, page, 3)
        phone.draw(nb, page, 4)
        tablet.sync(); phone.sync(); tablet.sync()
        assertEquals(7, tablet.elementUids().size)
        assertEquals(tablet.elementUids(), phone.elementUids())
    }

    @Test
    fun uno_borra_mientras_el_otro_dibuja() = runBlocking {
        val (tablet, phone, ids) = pair()
        val (nb, page) = ids
        phone.draw(nb, page, 3)
        phone.sync(); tablet.sync()
        val victim = tablet.elementUids().first()
        // A la vez: la tablet borra un trazo del celular y el celular dibuja dos más.
        tablet.erase(nb, victim)
        phone.draw(nb, page, 2)
        phone.sync(); tablet.sync(); phone.sync()
        assertEquals(4, tablet.elementUids().size)
        assertEquals(tablet.elementUids(), phone.elementUids())
        assertTrue(victim !in phone.elementUids())
    }

    @Test
    fun borrar_el_cuaderno_gana() = runBlocking {
        val (tablet, phone, ids) = pair()
        val (nb, page) = ids
        // La tablet borra el cuaderno mientras el celular sigue dibujando en él.
        tablet.repo.deleteNotebook(context, tablet.notebookId(nb))
        tablet.repo.notebook(0)
        phone.draw(nb, page, 5)
        tablet.sync()
        val changes = phone.sync()
        assertTrue(changes.deletedNotebooks.isNotEmpty())
        assertTrue(phone.notebookUids().isEmpty())
        assertTrue(phone.elementUids().isEmpty())
        tablet.sync()
        assertTrue(tablet.notebookUids().isEmpty())
        assertTrue("la nube no guarda nada del cuaderno borrado", cloud.elements.isEmpty() && cloud.pages.isEmpty())
    }

    @Test
    fun los_dos_agregan_hoja_en_la_misma_posicion() = runBlocking {
        val (tablet, phone, ids) = pair()
        val (nb, _) = ids
        tablet.repo.addPage(tablet.notebookId(nb), PageTemplate.BLANK)
        phone.repo.addPage(phone.notebookId(nb), PageTemplate.BLANK) // misma posición: 1.0
        tablet.sync(); phone.sync(); tablet.sync()
        val order = tablet.pageUidsInOrder(nb)
        assertEquals(3, order.size)
        assertEquals("el mismo orden en los dos (empate: decide el uid)", order, phone.pageUidsInOrder(nb))
    }

    @Test
    fun uno_pasa_tres_dias_sin_conexion() = runBlocking {
        val (tablet, phone, ids) = pair()
        val (nb, page) = ids
        // El celular, sin red: dibuja mucho, agrega hojas y renombra (antes que la tablet).
        phone.draw(nb, page, 40)
        repeat(3) { phone.repo.addPage(phone.notebookId(nb), PageTemplate.BLANK) }
        phone.repo.renameNotebook(phone.notebookId(nb), "Nombre viejo del celular")
        phone.repo.notebook(0)
        Thread.sleep(5)
        // Mientras, la tablet sí sincroniza: dibuja y renombra después.
        tablet.draw(nb, page, 10)
        tablet.repo.renameNotebook(tablet.notebookId(nb), "Nombre nuevo de la tablet")
        tablet.repo.notebook(0)
        tablet.sync()
        // Vuelve el celular.
        phone.sync(); tablet.sync()
        assertEquals(50, phone.elementUids().size)
        assertEquals(phone.elementUids(), tablet.elementUids())
        assertEquals(4, tablet.pageUidsInOrder(nb).size)
        assertEquals(tablet.pageUidsInOrder(nb), phone.pageUidsInOrder(nb))
        assertEquals("gana el cambio más reciente", "Nombre nuevo de la tablet", phone.title(nb))
        assertEquals("Nombre nuevo de la tablet", tablet.title(nb))
    }

    @Test
    fun se_corta_la_red_a_mitad_de_un_lote() = runBlocking {
        val (tablet, _, ids) = pair()
        val (nb, page) = ids
        tablet.draw(nb, page, 30)
        // Subida: la nube guarda, pero la respuesta se pierde.
        cloud.failAfterApply = 1
        try { tablet.sync(); fail("debía cortarse") } catch (e: RemoteException.Network) { }
        tablet.sync()
        assertEquals(30, cloud.elements.size)
        // Bajada: un celular nuevo baja de a 7 filas y la red se corta en la 3ª página.
        var calls = 0
        val flaky = object : RemoteStore by cloud {
            override suspend fun pullSince(cursor: SyncCursor, limit: Int): PullPage {
                if (++calls == 3) throw RemoteException.Network(IOException("corte"))
                return cloud.pullSince(cursor, limit)
            }
        }
        val phone = device("phone2", flaky)
        try { phone.sync(pageSize = 7); fail("debía cortarse") } catch (e: RemoteException.Network) { }
        val partial = phone.elementUids().size
        assertTrue("bajó algo antes del corte: $partial", partial in 1 until 30)
        phone.sync(pageSize = 7)
        assertEquals(tablet.elementUids(), phone.elementUids())
    }

    @Test
    fun hijos_que_llegan_antes_que_su_cuaderno() = runBlocking {
        val (tablet, _, ids) = pair()
        val (nb, page) = ids
        tablet.draw(nb, page, 5)
        // Renombrar después hace que el cuaderno llegue al final de la bajada (seq mayor).
        tablet.repo.renameNotebook(tablet.notebookId(nb), "Renombrado")
        tablet.repo.notebook(0)
        tablet.sync()
        val fresh = device("fresh")
        fresh.sync(pageSize = 1) // de a una fila: la hoja y los trazos esperan al cuaderno
        assertEquals(5, fresh.elementUids().size)
        assertEquals("Renombrado", fresh.title(nb))
        assertEquals(0, fresh.db.syncApplyDao().inboxCount())
        assertNull(fresh.db.syncApplyDao().state("nada"))
    }

    @Test
    fun acciones_de_hojas_llegan_igual_al_otro_dispositivo() = runBlocking {
        // Etapa 20b: insertar, duplicar, mover y borrar en la tablet; el celular dibuja a la vez
        // en la hoja que se borra (borrar gana).
        val (tablet, phone, ids) = pair()
        val (nb, first) = ids
        val nbId = tablet.notebookId(nb)
        val second = tablet.repo.addPage(nbId, PageTemplate.BLANK).uid
        tablet.draw(nb, first, 2)
        tablet.sync(); phone.sync()

        val inserted = tablet.repo.insertPage(nbId, 0, PageTemplate.LINED).uid
        val copy = tablet.repo.duplicatePage(nbId, tablet.pageId(first))!!.uid
        tablet.repo.movePage(nbId, tablet.pageId(second), 1)
        phone.draw(nb, second, 3)
        tablet.repo.deletePage(nbId, tablet.pageId(second))

        tablet.sync(); phone.sync(); tablet.sync()
        val order = listOf(inserted, first, copy)
        assertEquals(order, tablet.pageUidsInOrder(nb))
        assertEquals(order, phone.pageUidsInOrder(nb))
        // 2 cintas en la original y 2 en la copia; las 3 del celular se fueron con la hoja borrada.
        assertEquals(4, tablet.elementUids().size)
        assertEquals(tablet.elementUids(), phone.elementUids())
    }
}
