package com.gabi.gabnote

import android.app.Application
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.canvas.PageThumbnails
import com.gabi.gabnote.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class GabNoteApp : Application() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        // Etapa 21: si se confirmó restaurar un backup, se reemplaza la base antes de que nadie
        // (ni WorkManager) la abra. Es lo primero que corre en el proceso.
        com.gabi.gabnote.backup.Backup.applyPendingRestore(this)
    }

    /** La base se abre la primera vez que alguien la pide, no al arrancar. */
    val database: GabNoteDatabase by lazy { GabNoteDatabase.create(this) }
    val repository: NoteRepository by lazy { NoteRepository(database) }

    /** Sincronización con la nube (Etapa 16). Sin sesión no hace nada. */
    val sync: SyncManager by lazy { SyncManager(this, database) }

    /** Portapapeles de GabNote: copiar con el lazo y pegar en otra hoja o cuaderno (Etapa 23). */
    val clipboard: com.gabi.gabnote.canvas.PageClipboard by lazy { com.gabi.gabnote.canvas.PageClipboard(this) }

    /** Miniaturas del panel de hojas (Etapa 20a). */
    val thumbnails: PageThumbnails by lazy { PageThumbnails(this, repository) }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // Copias de imágenes y miniaturas que ya no usa nadie (p. ej. de un cuaderno borrado).
        // Con sesión (Etapa 17) esto solo pasa después de una bajada exitosa: otro dispositivo
        // puede haber agregado algo que use esos archivos.
        if (sync.session.value == null) repository.cleanUpMedia(this)
        // Etapa 20a: lo que baja de la nube cambia hojas sin subir su updatedAt; esas miniaturas
        // se rehacen. Se escucha antes de arrancar la sincronización para no perder la primera bajada.
        appScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sync.remoteChanges.collect {
                val pages = it.added.keys + it.removed.keys
                thumbnails.invalidate(pages)
                // Etapa 25b: lo que llegó de otro dispositivo no cambia updatedAt: se vuelve a leer.
                if (pages.isNotEmpty()) database.pageTextDao().invalidate(pages.toList())
            }
        }
        sync.start()
        // Etapa 25b: leer lo escrito a mano para buscarlo, solo en segundo plano o cargando.
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                com.gabi.gabnote.ml.HandwritingIndex.appVisible = true
                com.gabi.gabnote.ml.HandwritingIndex.scheduleCharging(this@GabNoteApp)
            }

            override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                com.gabi.gabnote.ml.HandwritingIndex.appVisible = false
                com.gabi.gabnote.ml.HandwritingIndex.scheduleBackground(this@GabNoteApp)
            }
        })
        // Etapa 21: backup diario (si hay carpeta elegida).
        com.gabi.gabnote.backup.AutoBackup.schedule(this)
        // Miniaturas de hojas que ya no existen (cuadernos borrados).
        appScope.launch { thumbnails.prune(repository.allPageIds()) }
    }
}
