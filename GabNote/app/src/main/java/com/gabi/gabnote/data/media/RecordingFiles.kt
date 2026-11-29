package com.gabi.gabnote.data.media

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * Archivos de las grabaciones de audio (Etapa 30a): AAC en contenedor MPEG-4 (.m4a), con nombre
 * UUID, en filesDir/recordings. El mismo nombre se usa en la nube (tipo "recordings").
 */
object RecordingFiles {
    fun dir(context: Context): File = File(context.filesDir, "recordings").apply { mkdirs() }

    fun file(context: Context, name: String): File = File(dir(context), name)

    fun newName(): String = "${UUID.randomUUID()}.m4a"
}
