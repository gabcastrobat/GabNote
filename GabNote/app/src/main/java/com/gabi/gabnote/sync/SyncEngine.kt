package com.gabi.gabnote.sync

import android.content.Context
import android.content.SharedPreferences
import com.gabi.gabnote.data.db.GabNoteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Ajustes de la sincronización que no son secretos. */
class SyncPrefs(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("sync", Context.MODE_PRIVATE))

    /** Ya se mostró la pantalla de inicio de sesión (sale una sola vez). */
    var signInPrompted: Boolean
        get() = prefs.getBoolean("signInPrompted", false)
        set(v) = prefs.edit().putBoolean("signInPrompted", v).apply()

    /** Usuario para el que ya se hizo la carga inicial. */
    var bootstrappedUser: String?
        get() = prefs.getString("bootstrappedUser", null)
        set(v) = prefs.edit().putString("bootstrappedUser", v).apply()

    /** Filas en el outbox cuando empezó la carga inicial (0 = no hay carga inicial en curso). */
    var bootstrapTotal: Int
        get() = prefs.getInt("bootstrapTotal", 0)
        set(v) = prefs.edit().putInt("bootstrapTotal", v).apply()

    /** Usuario para el que ya se anotaron los archivos existentes (Etapa 17). */
    var filesBootstrappedUser: String?
        get() = prefs.getString("filesBootstrappedUser", null)
        set(v) = prefs.edit().putString("filesBootstrappedUser", v).apply()

    /** Última limpieza de archivos sin usar (ms). */
    var lastCleanUp: Long
        get() = prefs.getLong("lastCleanUp", 0)
        set(v) = prefs.edit().putLong("lastCleanUp", v).apply()

    /** Etapa 44: última limpieza de lápidas viejas (ms). */
    var lastTombstonePurge: Long
        get() = prefs.getLong("lastTombstonePurge", 0)
        set(v) = prefs.edit().putLong("lastTombstonePurge", v).apply()

    /**
     * Se restauró un backup (Etapa 21): antes de la próxima subida hay que dejar la nube igual que
     * el backup ([RestoreReconciler]). Se guarda con commit: se escribe justo al arrancar.
     */
    var restoreReconcile: Boolean
        get() = prefs.getBoolean("restoreReconcile", false)
        set(v) { prefs.edit().putBoolean("restoreReconcile", v).commit() }

    /** La persona pausó la subida. */
    var paused: Boolean
        get() = prefs.getBoolean("paused", false)
        set(v) = prefs.edit().putBoolean("paused", v).apply()

    /** Etapa 50: el índice leyó hojas nuevas y hay texto por subir. */
    var pageTextDirty: Boolean
        get() = prefs.getBoolean("pageTextDirty", true)
        set(v) = prefs.edit().putBoolean("pageTextDirty", v).apply()

    /** Etapa 50: última vez que se comparó el texto local con la nube (ms). */
    var pageTextLastCheck: Long
        get() = prefs.getLong("pageTextLastCheck", 0)
        set(v) = prefs.edit().putLong("pageTextLastCheck", v).apply()
}

/**
 * Vacía el outbox hacia la nube en lotes. Una sola subida a la vez (en este proceso); si se corta
 * a mitad, lo que no se confirmó sigue en el outbox y se vuelve a mandar (la nube no duplica).
 */
class SyncEngine(
    private val db: GabNoteDatabase,
    private val remote: RemoteStore,
    private val prefs: SyncPrefs,
) {
    private val mutex = Mutex()
    private val builder = PushBatchBuilder(db.syncDao())

    private val _paused = MutableStateFlow(prefs.paused)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _bootstrapTotal = MutableStateFlow(prefs.bootstrapTotal)

    /** Total de la carga inicial en curso, o 0. */
    val bootstrapTotal: StateFlow<Int> = _bootstrapTotal.asStateFlow()

    val outboxCount: Flow<Int> = db.syncDao().observeOutboxCount()

    enum class Outcome { DONE, PAUSED }

    /**
     * La primera vez que [userId] inicia sesión en este dispositivo, todo lo que ya existe entra
     * al outbox para subirse (las filas pendientes no se tocan).
     */
    suspend fun bootstrapIfNeeded(userId: String) {
        if (prefs.bootstrappedUser == userId) return
        db.syncDao().seedAll(System.currentTimeMillis())
        val total = db.syncDao().outboxCount()
        prefs.bootstrappedUser = userId
        prefs.bootstrapTotal = total
        _bootstrapTotal.value = total
    }

    /**
     * Los archivos que ya existían (fotos, stickers, miniaturas, PDF) entran a la cola de subida
     * una vez por cuenta. Los nuevos se anotan solos al crearse.
     */
    suspend fun bootstrapFilesIfNeeded(userId: String) {
        if (prefs.filesBootstrappedUser == userId) return
        db.syncDao().seedAllFiles(System.currentTimeMillis())
        prefs.filesBootstrappedUser = userId
    }

    fun setPaused(value: Boolean) {
        prefs.paused = value
        _paused.value = value
    }

    /** Sube todo lo pendiente. Lanza [RemoteException] si la nube no responde o no hay sesión. */
    suspend fun pushAll(): Outcome = mutex.withLock {
        val dao = db.syncDao()
        while (true) {
            if (prefs.paused) return Outcome.PAUSED
            val rows = dao.pendingOutbox(SyncConfig.BATCH_ROWS)
            if (rows.isEmpty()) {
                finishBootstrap()
                return Outcome.DONE
            }
            val built = builder.build(rows)
            if (!built.batch.isEmpty()) remote.push(built.batch)
            dao.deleteOutbox(built.outboxIds)
        }
        @Suppress("UNREACHABLE_CODE")
        error("inalcanzable")
    }

    private fun finishBootstrap() {
        if (prefs.bootstrapTotal != 0) {
            prefs.bootstrapTotal = 0
            _bootstrapTotal.value = 0
        }
    }

    /** Al cerrar sesión se deja de mostrar la carga inicial (si vuelve la misma cuenta, no se repite). */
    fun stopBootstrap() = finishBootstrap()
}
