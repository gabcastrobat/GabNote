package com.gabi.gabnote

import android.app.Application
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository

class GabNoteApp : Application() {
    /** La base se abre la primera vez que alguien la pide, no al arrancar. */
    val repository: NoteRepository by lazy { NoteRepository(GabNoteDatabase.create(this)) }

    override fun onCreate() {
        super.onCreate()
        // Copias de imágenes y miniaturas que ya no usa nadie (p. ej. de un cuaderno borrado).
        repository.cleanUpMedia(this)
    }
}
