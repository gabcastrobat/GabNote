package com.gabi.gabnote

import android.app.Application
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.sync.SyncManager

class GabNoteApp : Application() {
    /** La base se abre la primera vez que alguien la pide, no al arrancar. */
    val database: GabNoteDatabase by lazy { GabNoteDatabase.create(this) }
    val repository: NoteRepository by lazy { NoteRepository(database) }

    /** Sincronización con la nube (Etapa 16). Sin sesión no hace nada. */
    val sync: SyncManager by lazy { SyncManager(this, database) }

    override fun onCreate() {
        super.onCreate()
        // Copias de imágenes y miniaturas que ya no usa nadie (p. ej. de un cuaderno borrado).
        // Con sesión (Etapa 17) esto solo pasa después de una bajada exitosa: otro dispositivo
        // puede haber agregado algo que use esos archivos.
        if (sync.session.value == null) repository.cleanUpMedia(this)
        sync.start()
    }
}
