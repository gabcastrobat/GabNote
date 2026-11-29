package com.gabi.gabnote.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.data.media.PdfFiles
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit

/**
 * Archivos (Etapa 17): fotos y stickers (media), miniaturas de etiquetas (tags) y PDF.
 *
 * - Subida: lo que está en file_outbox, por bloques y sin pasar por JSON. Si ya estaba en la
 *   nube (mismo nombre: los PDF se llaman por su hash) no se vuelve a subir.
 * - Bajada perezosa: un archivo baja solo cuando hace falta para dibujar; mientras tanto se
 *   dibuja un marcador gris. Al llegar se avisa a quien lo pidió para redibujar.
 * - Los PDF solo viajan por WiFi (red sin límite de datos); lo demás, con cualquier red.
 */
class FileSync(
    private val context: Context,
    private val db: GabNoteDatabase,
    private val remote: RemoteStore,
    /** Carpeta de cada tipo (las pruebas usan carpetas de la caché). */
    private val dirOf: (FileKind) -> File = { defaultDir(context, it) },
) {
    private fun localFile(kind: FileKind, name: String) = File(dirOf(kind), name)

    /** Sube lo pendiente de esos tipos. Lanza [RemoteException] si la nube no responde. */
    suspend fun uploadPending(kinds: List<FileKind>): Int {
        val dao = db.syncDao()
        var uploaded = 0
        while (true) {
            val rows = dao.pendingFiles(kinds, 20)
            if (rows.isEmpty()) return uploaded
            for (row in rows) {
                val file = localFile(row.kind, row.name)
                if (dao.fileReferences(row.name) == 0) {
                    // Nadie lo usa ya (p. ej. su cuaderno se borró en otro dispositivo): no se sube.
                } else if (file.exists()) {
                    try {
                        if (remote.uploadFile(row.kind, row.name, file)) uploaded++
                    } catch (e: RemoteException.Server) {
                        // Rechazo definitivo (p. ej. nombre no válido): no debe trabar la cola.
                        if (e.retryable) throw e
                        Log.e(TAG, "La nube rechazó ${row.kind}/${row.name}: ${e.message}")
                    }
                } else {
                    // Ya no está en el dispositivo (p. ej. se borró el cuaderno): nada que subir.
                    Log.w(TAG, "No está ${row.kind}/${row.name}; se quita de la cola")
                }
                dao.deleteFile(row.kind, row.name)
            }
        }
    }

    /**
     * Baja un archivo que falta. Devuelve true si quedó en el dispositivo, false si la nube no
     * lo tiene (todavía: el otro dispositivo quizá no lo ha subido).
     */
    suspend fun download(kind: FileKind, name: String): Boolean {
        val target = localFile(kind, name)
        if (target.exists()) return true
        target.parentFile?.mkdirs()
        return remote.downloadFile(kind, name, target)
    }

    companion object {
        const val TAG = "GabNoteFiles"

        fun defaultDir(context: Context, kind: FileKind): File = when (kind) {
            FileKind.MEDIA -> MediaFiles.mediaDir(context)
            FileKind.TAGS -> MediaFiles.tagsDir(context)
            FileKind.PDF -> PdfFiles.file(context, "x").parentFile!!
            FileKind.TEMPLATES -> MediaFiles.templatesDir(context)
            FileKind.RECORDINGS -> com.gabi.gabnote.data.media.RecordingFiles.dir(context)
        }

        /** Lo pesado (PDF y, desde la Etapa 30a, las grabaciones de audio) solo viaja por WiFi. */
        private val WIFI_ONLY = setOf(FileKind.PDF, FileKind.RECORDINGS)

        /**
         * Qué sube cada trabajo: el de WiFi, los PDF y las grabaciones; el otro, todo lo demás
         * (fotos, miniaturas de etiquetas y las imágenes de las plantillas). Cada tipo nuevo de
         * archivo tiene que estar en uno de los dos.
         */
        fun uploadKinds(pdf: Boolean): List<FileKind> =
            FileKind.entries.filter { (it in WIFI_ONLY) == pdf }

        /** Imágenes y miniaturas con cualquier red; PDF y grabaciones solo con WiFi. */
        fun networkFor(kind: FileKind): NetworkType =
            if (kind in WIFI_ONLY) NetworkType.UNMETERED else NetworkType.CONNECTED
    }
}

/**
 * Pedidos de bajada desde la interfaz. Cada archivo se pide una sola vez mientras esté en
 * camino; cuando llega se avisa (en el hilo principal) a los que esperan.
 */
object FileFetcher {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<WeakReference<(FileKind, String) -> Unit>>()
    private val requested = HashSet<String>()

    /**
     * Quien dibuja se anota aquí. Se guarda con referencia débil: quien escucha debe guardar su
     * propia referencia a [listener] mientras le interese.
     */
    @Synchronized
    fun addListener(listener: (FileKind, String) -> Unit) {
        listeners.removeAll { it.get() == null }
        listeners += WeakReference(listener)
    }

    /** Falta [name] para dibujar: se pide (si hay sesión). */
    fun need(context: Context, kind: FileKind, name: String) {
        val app = context.applicationContext as GabNoteApp
        if (app.sync.session.value == null) return
        synchronized(this) { if (!requested.add("$kind/$name")) return }
        val request = OneTimeWorkRequestBuilder<FileDownloadWorker>()
            .setInputData(workDataOf("kind" to kind.name, "name" to name))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(FileSync.networkFor(kind)).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("dl-$kind-$name", ExistingWorkPolicy.KEEP, request)
    }

    /** Terminó el pedido (llegó o se rindió): se puede volver a pedir más adelante. */
    internal fun finished(kind: FileKind, name: String, arrived: Boolean) {
        synchronized(this) { requested.remove("$kind/$name") }
        if (!arrived) return
        main.post {
            val alive = synchronized(this) { listeners.mapNotNull { it.get() } }
            alive.forEach { it(kind, name) }
        }
    }
}

/** Baja un archivo pedido por la interfaz. Si la nube aún no lo tiene, reintenta más tarde. */
class FileDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = FileKind.valueOf(inputData.getString("kind") ?: return Result.failure())
        val name = inputData.getString("name") ?: return Result.failure()
        val sync = (applicationContext as GabNoteApp).sync
        return try {
            if (sync.files.download(kind, name)) {
                FileFetcher.finished(kind, name, arrived = true)
                Result.success()
            } else if (runAttemptCount < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                FileFetcher.finished(kind, name, arrived = false)
                Result.failure()
            }
        } catch (e: RemoteException.SignedOut) {
            FileFetcher.finished(kind, name, arrived = false)
            Result.failure()
        } catch (e: RemoteException) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry()
            else Result.failure().also { FileFetcher.finished(kind, name, arrived = false) }
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 8
    }
}

/** Sube los archivos pendientes: imágenes y miniaturas, o PDF (este trabajo solo corre con WiFi). */
class FileUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as GabNoteApp).sync
        if (sync.session.value == null || sync.engine.paused.value) return Result.success()
        val kinds = FileSync.uploadKinds(pdf = inputData.getBoolean("pdf", false))
        return try {
            sync.files.uploadPending(kinds)
            Result.success()
        } catch (e: RemoteException.SignedOut) {
            Result.success()
        } catch (e: RemoteException.Network) {
            Result.retry()
        } catch (e: RemoteException.Server) {
            Log.w(FileSync.TAG, "Subida de archivo rechazada: ${e.message}")
            if (e.retryable) Result.retry() else Result.failure()
        }
    }
}
