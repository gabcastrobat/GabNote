package com.gabi.gabnote.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Backup automático (Etapa 21): una vez al día, con WorkManager, en la carpeta que se eligió con
 * el selector de Android. Se guardan los últimos [KEEP]; los más viejos se borran (solo los
 * automáticos: un backup hecho a mano en esa carpeta nunca se toca).
 *
 * Etapa 48: los archivos grandes van una sola vez a la subcarpeta [SharedFiles.FOLDER]; cada
 * .zip trae la base y lo chico. Al borrar los viejos se quitan los archivos que ya no usa ninguno.
 */
object AutoBackup {

    const val KEEP = 7
    private const val WORK = "backup-daily"
    private const val WORK_NOW = "backup-now"
    private const val PREFIX = "GabNote-auto-"
    private const val MIME = "application/zip"

    /** Nombre de un backup: con fecha y hora, así ordenar por nombre es ordenar por fecha. */
    fun fileName(prefix: String = "GabNote-backup-", at: Long = System.currentTimeMillis()): String =
        prefix + SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date(at)) + ".zip"

    /** Programa (o quita) el trabajo diario según haya carpeta elegida. */
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        if (BackupPrefs(context).autoFolder == null) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .setRequiresStorageNotLow(true)
                    .build()
            )
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Un backup automático ya (al elegir la carpeta, para que no haya que esperar un día). */
    fun runSoon(context: Context) {
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<AutoBackupWorker>().build())
    }

    /** Hace el backup en la carpeta y borra los viejos. Lanza la excepción si falla. */
    suspend fun runNow(context: Context): Backup.Made {
        val prefs = BackupPrefs(context)
        val tree = Uri.parse(prefs.autoFolder ?: error("No hay carpeta"))
        val resolver = context.contentResolver
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        // Etapa 48: la subcarpeta de los archivos grandes (se crea la primera vez).
        val shared = SafSharedFolder.find(resolver, tree, create = true)
            ?: error("No se pudo crear la carpeta ${SharedFiles.FOLDER}")
        // Primero con nombre temporal: si se corta, no queda un .zip a medias con nombre de backup.
        val temp = DocumentsContract.createDocument(resolver, folder, MIME, ".$PREFIX-escribiendo.zip")
            ?: error("No se pudo crear el archivo en la carpeta")
        try {
            var made = resolver.openOutputStream(temp, "wt")!!.use { Backup.export(context, it, shared) }
            val finalName = fileName(PREFIX, made.manifest.createdAt)
            // Si ya hay uno con ese nombre (dos en el mismo minuto), el proveedor le agrega un número.
            val renamed = runCatching { DocumentsContract.renameDocument(resolver, temp, finalName) }.getOrNull()
            if (renamed == null) {
                // Hay carpetas (algunas en la nube) que no dejan renombrar: se escribe directo con su nombre.
                runCatching { DocumentsContract.deleteDocument(resolver, temp) }
                val direct = DocumentsContract.createDocument(resolver, folder, MIME, finalName)
                    ?: error("No se pudo crear el archivo en la carpeta")
                made = resolver.openOutputStream(direct, "wt")!!.use { Backup.export(context, it, shared) }
            }
            val kept = prune(context, folder, tree)
            cleanShared(context, tree, kept, shared)
            prefs.recordSuccess(made, auto = true)
            return made
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, temp) }
            throw e
        }
    }

    /** Deja solo los [KEEP] backups automáticos más nuevos de la carpeta. Devuelve los ids que quedan. */
    private fun prune(context: Context, folder: Uri, tree: Uri): List<String> {
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(folder))
        val found = mutableListOf<Pair<String, String>>() // nombre, id
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                if (name.startsWith(PREFIX) && name.endsWith(".zip")) found += name to id
            }
        }
        val sorted = found.sortedByDescending { it.first }
        val kept = sorted.take(KEEP).map { it.second }.toMutableList()
        sorted.drop(KEEP).forEach { (name, id) ->
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
                .onFailure {
                    Log.w(Backup.TAG, "No se pudo borrar el backup viejo $name", it)
                    // Sigue ahí: sus archivos todavía se usan.
                    kept += id
                }
        }
        return kept
    }

    /**
     * Etapa 48: quita de la subcarpeta lo que ya no usa ningún backup automático que quede. Si no
     * se puede leer alguno de esos backups, no se quita nada (mejor que sobre a que falte).
     */
    private fun cleanShared(context: Context, tree: Uri, kept: List<String>, shared: SafSharedFolder) {
        val resolver = context.contentResolver
        val referenced = HashSet<String>()
        for (id in kept) {
            val manifest = runCatching {
                resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { Backup.readManifest(it) }
            }.getOrNull()
            if (manifest == null) {
                Log.w(Backup.TAG, "No se pudo leer un backup de la carpeta: no se limpia ${SharedFiles.FOLDER}")
                return
            }
            manifest.external.forEach { referenced += SharedFiles.nameFor(it.entry) }
        }
        val extra = SharedFiles.toDelete(shared.files.keys.toList(), referenced)
        extra.forEach { shared.delete(it) }
        if (extra.isNotEmpty()) Log.i(Backup.TAG, "Archivos compartidos que ya no usa ningún backup: ${extra.size}")
    }
}

class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = BackupPrefs(applicationContext)
        if (prefs.autoFolder == null) return Result.success()
        return try {
            AutoBackup.runNow(applicationContext)
            Result.success()
        } catch (e: SecurityException) {
            // Se perdió el permiso de la carpeta (p. ej. se borró): hay que elegirla otra vez.
            Log.e(Backup.TAG, "Sin permiso para la carpeta del backup", e)
            prefs.autoError = "No se puede escribir en la carpeta. Elígela otra vez en Ajustes."
            Result.failure()
        } catch (e: Exception) {
            Log.e(Backup.TAG, "Falló el backup automático", e)
            prefs.autoError = "Falló el último backup automático (${e.message ?: e.javaClass.simpleName}). Se reintenta mañana."
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
