package com.gabi.gabnote.backup

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.StatFs
import android.util.Log
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.db.MIGRATION_4_5
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.data.media.PdfFiles
import com.gabi.gabnote.sync.FileKind
import com.gabi.gabnote.sync.SyncPrefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup y restaurar (Etapa 21).
 *
 * Un backup es un .zip con:
 * - `manifest.json`: versión del formato, versión del esquema de la base, fecha y cuántas cosas trae.
 * - `db/gabnote.db`: copia de la base hecha con `VACUUM INTO` después de un checkpoint del WAL.
 *   Es una foto coherente aunque se esté escribiendo, y es un solo archivo (sin -wal ni -shm).
 * - `media/`, `tags/`, `pdf/`: las fotos y stickers, las miniaturas de etiquetas y los PDF que usa la base.
 * - `page-thumbs/`: las miniaturas de hojas (se pueden rehacer, pero así el panel abre al instante).
 * - `covers/`: las portadas propias de los cuadernos (<uid>.webp).
 *
 * Restaurar se hace en dos pasos para no tocar la base abierta:
 * 1. [stageRestore] descomprime el .zip en filesDir/restore-staging, abre esa copia con Room (corre
 *    las migraciones si es de una versión vieja) y revisa que esté sana. Nada cambia todavía.
 * 2. [commitRestore] marca la copia como lista y la app se reinicia; al arrancar, antes de abrir la
 *    base, [applyPendingRestore] reemplaza la base y las carpetas.
 */
object Backup {

    const val TAG = "GabNoteBackup"
    const val FORMAT = 1
    private const val DB_NAME = "gabnote.db"
    private const val MANIFEST = "manifest.json"
    private const val DB_ENTRY = "db/$DB_NAME"
    // "covers": portadas propias de los cuadernos (solo de este dispositivo, no van a la nube).
    // "summaries": resúmenes con IA de las grabaciones (Etapa 33; solo de este dispositivo).
    private val FOLDERS = listOf("media", "tags", "pdf", "templates", "recordings", "page-thumbs", "covers", "summaries")

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    @Serializable
    data class Manifest(
        val app: String = "GabNote",
        val format: Int = FORMAT,
        val schemaVersion: Int,
        val createdAt: Long,
        val appVersion: String = "",
        val notebooks: Int = 0,
        val pages: Int = 0,
        val elements: Int = 0,
        val files: Int = 0,
        /** Archivos que usa la base pero no estaban en el dispositivo (solo en la nube). */
        val missingFiles: Int = 0,
    )

    /** Resultado de hacer un backup. */
    class Made(val manifest: Manifest, val bytes: Long)

    // ---- Exportar ---------------------------------------------------------------------------

    /**
     * Escribe el backup completo en [out] (no lo cierra). Llamar fuera del hilo principal.
     * Si hay sesión, antes intenta bajar las fotos y PDF que solo están en la nube.
     */
    suspend fun export(context: Context, out: OutputStream): Made {
        val app = context.applicationContext as GabNoteApp
        val snapshot = File(app.cacheDir, "backup-snapshot.db")
        snapshot.delete()
        try {
            val sqlite = app.database.openHelper.writableDatabase
            // Lo que el usuario pidió: checkpoint del WAL antes de copiar. VACUUM INTO después hace
            // una copia coherente de un solo archivo, aunque alguien escriba mientras tanto.
            sqlite.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            sqlite.execSQL("VACUUM INTO '${snapshot.path.replace("'", "''")}'")

            val info = readSnapshot(snapshot)
            // Fotos o PDF que todavía no bajaron de la nube (Etapa 17): se intenta traerlos.
            if (app.sync.session.value != null) {
                for ((kind, name) in info.files) {
                    if (!fileFor(app, kind, name).exists()) {
                        runCatching { app.sync.files.download(kind, name) }
                            .onFailure { Log.i(TAG, "No se pudo bajar $name para el backup: ${it.message}") }
                    }
                }
            }
            val present = info.files.filter { (kind, name) -> fileFor(app, kind, name).exists() }
            val thumbs = File(app.cacheDir, "page-thumbs").listFiles()?.filter { it.isFile }.orEmpty()
            val covers = File(app.filesDir, "covers").listFiles()?.filter { it.isFile && it.name.endsWith(".webp") }.orEmpty()
            val summaries = File(app.filesDir, "summaries").listFiles()?.filter { it.isFile && it.name.endsWith(".txt") }.orEmpty()

            val manifest = Manifest(
                schemaVersion = info.version,
                createdAt = System.currentTimeMillis(),
                appVersion = runCatching {
                    app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
                }.getOrDefault(""),
                notebooks = info.notebooks,
                pages = info.pages,
                elements = info.elements,
                files = present.size,
                missingFiles = info.files.size - present.size,
            )

            val counting = CountingStream(out)
            val zip = ZipOutputStream(counting)
            zip.setLevel(Deflater.DEFAULT_COMPRESSION)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(json.encodeToString(Manifest.serializer(), manifest).encodeToByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(DB_ENTRY))
            snapshot.inputStream().use { it.copyTo(zip, BLOCK) }
            zip.closeEntry()
            // Fotos, PDF y miniaturas ya vienen comprimidos: se guardan sin volver a comprimir (más rápido).
            zip.setLevel(Deflater.NO_COMPRESSION)
            for ((kind, name) in present) addFile(zip, folderOf(kind) + "/" + name, fileFor(app, kind, name))
            for (f in thumbs) addFile(zip, "page-thumbs/" + f.name, f)
            for (f in covers) addFile(zip, "covers/" + f.name, f)
            for (f in summaries) addFile(zip, "summaries/" + f.name, f)
            zip.finish()
            zip.flush()
            return Made(manifest, counting.count)
        } finally {
            snapshot.delete()
        }
    }

    private fun addFile(zip: ZipOutputStream, entry: String, file: File) {
        // Un archivo que se borró justo ahora (limpieza) no debe tumbar el backup.
        val input = runCatching { file.inputStream() }.getOrNull() ?: return
        input.use {
            zip.putNextEntry(ZipEntry(entry))
            it.copyTo(zip, BLOCK)
            zip.closeEntry()
        }
    }

    private class SnapshotInfo(
        val version: Int,
        val notebooks: Int,
        val pages: Int,
        val elements: Int,
        val files: List<Pair<FileKind, String>>,
    )

    /** Lee de una copia de la base su versión, cuántas cosas tiene y qué archivos usa. */
    private fun readSnapshot(file: File): SnapshotInfo =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            fun count(table: String) = db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> c.moveToFirst(); c.getInt(0) }
            fun names(sql: String) = db.rawQuery(sql, null).use { c ->
                buildList { while (c.moveToNext()) c.getString(0)?.let { add(it) } }
            }
            val files = names("SELECT DISTINCT file FROM image_data").map { FileKind.MEDIA to it } +
                names("SELECT DISTINCT thumbFile FROM tag WHERE thumbFile IS NOT NULL").map { FileKind.TAGS to it } +
                names("SELECT DISTINCT pdfFile FROM notebook WHERE pdfFile IS NOT NULL").map { FileKind.PDF to it } +
                // Etapa 26 (un backup de antes no tiene la tabla).
                runCatching { names("SELECT DISTINCT file FROM template").map { FileKind.TEMPLATES to it } }.getOrDefault(emptyList()) +
                // Etapa 30a.
                runCatching { names("SELECT DISTINCT file FROM recording").map { FileKind.RECORDINGS to it } }.getOrDefault(emptyList())
            SnapshotInfo(db.version, count("notebook"), count("page"), count("element"), files.filter { safeName(it.second) })
        }

    private fun folderOf(kind: FileKind) = when (kind) {
        FileKind.MEDIA -> "media"
        FileKind.TAGS -> "tags"
        FileKind.PDF -> "pdf"
        FileKind.TEMPLATES -> "templates"
        FileKind.RECORDINGS -> "recordings"
    }

    private fun fileFor(context: Context, kind: FileKind, name: String): File = when (kind) {
        FileKind.MEDIA -> File(MediaFiles.mediaDir(context), name)
        FileKind.TAGS -> MediaFiles.tagThumb(context, name)
        FileKind.PDF -> PdfFiles.file(context, name)
        FileKind.TEMPLATES -> File(MediaFiles.templatesDir(context), name)
        FileKind.RECORDINGS -> com.gabi.gabnote.data.media.RecordingFiles.file(context, name)
    }

    // ---- Restaurar: paso 1, preparar --------------------------------------------------------

    sealed interface Staged {
        class Ok(val manifest: Manifest, val migratedFrom: Int?) : Staged
        class Failed(val message: String) : Staged
    }

    private fun stagingDir(context: Context) = File(context.filesDir, "restore-staging")
    private fun readyMarker(context: Context) = File(stagingDir(context), "READY")

    /**
     * Descomprime y revisa el backup de [uri] sin tocar nada de lo actual. Llamar fuera del hilo
     * principal. Si algo falla, borra lo descomprimido y devuelve un mensaje claro.
     */
    fun stageRestore(context: Context, uri: Uri): Staged {
        val dir = stagingDir(context)
        dir.deleteRecursively()
        dir.mkdirs()
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return Staged.Failed("No se pudo leer el archivo.")
            val total = runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            }.getOrNull() ?: -1L
            // Hace falta espacio para lo descomprimido (más o menos lo que pesa el .zip) y un margen.
            if (total > 0 && StatFs(context.filesDir.path).availableBytes < total * 2 + 50L * 1024 * 1024) {
                dir.deleteRecursively()
                return Staged.Failed("No hay espacio libre suficiente en la tablet para restaurar este backup.")
            }
            val manifestText = input.use { unzip(it, dir) }
                ?: return fail(dir, "Este archivo no es un backup de GabNote (no tiene manifest.json).")
            val manifest = runCatching { json.decodeFromString(Manifest.serializer(), manifestText) }.getOrNull()
                ?: return fail(dir, "El backup está dañado (no se pudo leer su descripción).")
            if (manifest.app != "GabNote") return fail(dir, "Este archivo no es un backup de GabNote.")
            if (manifest.format > FORMAT) return fail(dir, "Este backup es de una versión más nueva de GabNote. Actualiza la app primero.")
            val dbFile = File(dir, DB_NAME)
            if (!dbFile.exists()) return fail(dir, "El backup está incompleto: no trae la base de datos.")

            // Versión del esquema: la del archivo manda (el manifest es solo informativo).
            val version = runCatching {
                SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
            }.getOrNull() ?: return fail(dir, "La base de datos del backup está dañada.")
            val current = currentSchemaVersion()
            if (version > current) {
                return fail(dir, "Este backup es de una versión más nueva de GabNote (base v$version; esta app usa v$current). Actualiza la app primero.")
            }
            if (version < 1) return fail(dir, "La base de datos del backup está dañada.")

            // Abrir con Room: corre las migraciones (si es vieja) y comprueba que el esquema sea el esperado.
            val error = runCatching { openAndCheck(context, dbFile) }.exceptionOrNull()
            if (error != null) {
                Log.e(TAG, "El backup no pasó la revisión", error)
                return fail(dir, "La base de datos del backup está dañada o no se pudo actualizar.")
            }
            return Staged.Ok(manifest, migratedFrom = version.takeIf { it < current })
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo preparar el backup", e)
            return fail(dir, "No se pudo abrir el backup (¿está dañado o hay poco espacio?).")
        }
    }

    private fun fail(dir: File, message: String): Staged.Failed {
        dir.deleteRecursively()
        return Staged.Failed(message)
    }

    private fun currentSchemaVersion(): Int = GabNoteDatabase.VERSION

    /** Abre la copia con Room (migrando si hace falta), revisa su integridad y la deja en un solo archivo. */
    private fun openAndCheck(context: Context, dbFile: File) {
        val room = androidx.room.Room.databaseBuilder(context, GabNoteDatabase::class.java, dbFile.absolutePath)
            .addMigrations(MIGRATION_4_5)
            .build()
        try {
            val sqlite = room.openHelper.writableDatabase
            val ok = sqlite.query("PRAGMA integrity_check").use { c -> c.moveToFirst() && c.getString(0) == "ok" }
            check(ok) { "integrity_check falló" }
            sqlite.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        } finally {
            room.close()
        }
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
        File(dbFile.path + "-journal").delete()
    }

    /**
     * Descomprime [input] en [dir] y devuelve el texto de manifest.json (o null si no está).
     * Solo acepta las entradas conocidas, con nombres simples: nada puede escribir fuera de [dir].
     */
    private fun unzip(input: InputStream, dir: File): String? {
        var manifest: String? = null
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name
                when {
                    name == MANIFEST -> manifest = zip.readBytes().decodeToString()
                    name == DB_ENTRY -> File(dir, DB_NAME).outputStream().use { zip.copyTo(it, BLOCK) }
                    else -> {
                        val slash = name.indexOf('/')
                        val folder = if (slash > 0) name.substring(0, slash) else null
                        val file = if (slash > 0) name.substring(slash + 1) else name
                        if (folder in FOLDERS && safeName(file)) {
                            File(dir, folder!!).apply { mkdirs() }.let { d ->
                                File(d, file).outputStream().use { zip.copyTo(it, BLOCK) }
                            }
                        } else {
                            Log.w(TAG, "Se ignora en el backup: $name")
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        return manifest
    }

    /** Un nombre de archivo sin carpetas ni "..". */
    private fun safeName(name: String) =
        name.isNotEmpty() && name.length < 200 && !name.contains('/') && !name.contains('\\') && name != "." && name != ".."

    /** Descarta lo preparado (la persona canceló). */
    fun discardStaged(context: Context) {
        stagingDir(context).deleteRecursively()
    }

    // ---- Restaurar: paso 2, reemplazar ------------------------------------------------------

    /** Marca lo preparado como listo. Después hay que reiniciar la app ([restartApp]). */
    fun commitRestore(context: Context) {
        readyMarker(context).writeText(System.currentTimeMillis().toString())
    }

    /**
     * Si hay un backup listo, reemplaza la base y las carpetas. Se llama al arrancar el proceso,
     * antes de que nadie abra la base. Si se corta a mitad, la próxima vez se termina: cada paso
     * se puede repetir.
     */
    fun applyPendingRestore(context: Context) {
        val dir = stagingDir(context)
        val marker = readyMarker(context)
        if (!marker.exists()) {
            // Restos de una preparación que no se confirmó (p. ej. se cerró la app en el aviso).
            if (dir.exists()) dir.deleteRecursively()
            return
        }
        try {
            val staged = File(dir, DB_NAME)
            val target = context.getDatabasePath(DB_NAME)
            if (staged.exists()) {
                target.parentFile?.mkdirs()
                // Primero el WAL y el SHM viejos: con la base nueva, un WAL viejo la dañaría.
                File(target.path + "-wal").delete()
                File(target.path + "-shm").delete()
                File(target.path + "-journal").delete()
                target.delete()
                check(staged.renameTo(target)) { "No se pudo mover la base restaurada" }
            }
            for (folder in FOLDERS) {
                val src = File(dir, folder)
                val dst = if (folder == "page-thumbs") File(context.cacheDir, folder) else File(context.filesDir, folder)
                // Si ya se movió en un intento anterior, src no existe y dst ya es la nueva.
                if (!src.exists()) {
                    if (folder != "page-thumbs") dst.mkdirs()
                    continue
                }
                dst.deleteRecursively()
                if (!src.renameTo(dst)) {
                    // Otra partición (la caché): copiar y borrar.
                    src.copyRecursively(dst, overwrite = true)
                    src.deleteRecursively()
                }
            }
            val prefs = BackupPrefs(context)
            prefs.restoredAt = System.currentTimeMillis()
            // Con la nube: la próxima sincronización deja la nube igual que el backup (ver RestoreReconciler).
            val syncPrefs = SyncPrefs(context)
            val hadCloud = syncPrefs.bootstrappedUser != null || File(context.noBackupFilesDir, "session.bin").exists()
            if (hadCloud) syncPrefs.restoreReconcile = true
            dir.deleteRecursively()
            Log.i(TAG, "Backup restaurado")
        } catch (e: Exception) {
            // La marca queda: se reintenta en el próximo arranque.
            Log.e(TAG, "No se pudo terminar de restaurar", e)
        }
    }

    /** Reinicia la app (para que abra la base restaurada). */
    fun restartApp(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        val restart = android.content.Intent.makeRestartActivityTask(launch.component)
        context.startActivity(restart)
        Runtime.getRuntime().exit(0)
    }

    private const val BLOCK = 64 * 1024

    private class CountingStream(private val out: OutputStream) : OutputStream() {
        var count = 0L
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }
}

/** Ajustes y estado del backup. */
class BackupPrefs(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("backup", Context.MODE_PRIVATE))

    /** Último backup que salió bien (ms), y si fue automático. */
    var lastAt: Long
        get() = prefs.getLong("lastAt", 0)
        set(v) = prefs.edit().putLong("lastAt", v).apply()
    var lastAuto: Boolean
        get() = prefs.getBoolean("lastAuto", false)
        set(v) = prefs.edit().putBoolean("lastAuto", v).apply()
    var lastBytes: Long
        get() = prefs.getLong("lastBytes", 0)
        set(v) = prefs.edit().putLong("lastBytes", v).apply()
    var lastMissing: Int
        get() = prefs.getInt("lastMissing", 0)
        set(v) = prefs.edit().putInt("lastMissing", v).apply()

    /** Carpeta del backup automático (uri de árbol con permiso guardado), o null si está apagado. */
    var autoFolder: String?
        get() = prefs.getString("autoFolder", null)
        set(v) = prefs.edit().putString("autoFolder", v).apply()

    /** Error del último backup automático (null si salió bien). */
    var autoError: String?
        get() = prefs.getString("autoError", null)
        set(v) = prefs.edit().putString("autoError", v).apply()

    /** Cuándo se restauró un backup (para avisarlo una vez al abrir). 0 = nada que avisar. */
    var restoredAt: Long
        get() = prefs.getLong("restoredAt", 0)
        set(v) { prefs.edit().putLong("restoredAt", v).commit() }

    fun recordSuccess(made: Backup.Made, auto: Boolean) {
        lastAt = made.manifest.createdAt
        lastAuto = auto
        lastBytes = made.bytes
        lastMissing = made.manifest.missingFiles
        if (auto) autoError = null
    }
}
