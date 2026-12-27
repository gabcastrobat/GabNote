package com.gabi.gabnote.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.data.db.GabNoteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** Estado para el indicador de la biblioteca (Etapa 18). */
sealed interface SyncStatus {
    /** Sin sesión: todo vive solo en este dispositivo. */
    data object LocalOnly : SyncStatus
    data object Synced : SyncStatus
    data class Pending(val count: Int) : SyncStatus
    data class Offline(val pending: Int) : SyncStatus
    data class Error(val message: String, val pending: Int) : SyncStatus
}

/**
 * Todo lo de sincronizar, en un lugar. Sin sesión no hace nada: la app queda en modo local.
 *
 * Cuándo sincroniza (sube y luego baja): al abrir la app, al pasar a segundo plano, unos
 * segundos después de cada cambio, cada ~30 s mientras la app está a la vista, y con un Worker
 * periódico de WorkManager.
 */
class SyncManager(private val context: Context, private val db: GabNoteDatabase) {

    private val http = NeonRemoteStore.httpClient()
    private val prefs = SyncPrefs(context)
    val auth = NeonAuth(http, SessionStore(context))
    private val remote: RemoteStore = NeonRemoteStore(auth, http)
    val engine = SyncEngine(db, remote, prefs)
    val files = FileSync(context, db, remote)
    private val pageText = PageTextUpload(db, remote, prefs)
    private val applier by lazy { SyncApplier(db, (context.applicationContext as GabNoteApp).repository, remote) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ticker: Job? = null
    private val runMutex = Mutex()

    val session: StateFlow<StoredSession?> get() = auth.session

    /** Cambios que llegaron de otro dispositivo: el editor los usa para redibujar la hoja abierta. */
    private val _remoteChanges = MutableSharedFlow<RemoteChanges>(extraBufferCapacity = 32)
    val remoteChanges: SharedFlow<RemoteChanges> = _remoteChanges.asSharedFlow()

    private val online = MutableStateFlow(true)
    private val lastError = MutableStateFlow<String?>(null)
    private val _lastSync = MutableStateFlow(0L)

    /** Última sincronización completa (subida y bajada), en ms; 0 si todavía no hubo. */
    val lastSync: StateFlow<Long> = _lastSync.asStateFlow()

    private val pending = combine(engine.outboxCount, db.syncDao().observeFileCount()) { rows, files -> rows + files }

    /** Para el indicador: sincronizado, pendiente (con cantidad), sin conexión o error. */
    val status: StateFlow<SyncStatus> =
        combine(auth.session, online, pending, lastError) { session, isOnline, count, error ->
            when {
                session == null -> SyncStatus.LocalOnly
                !isOnline -> SyncStatus.Offline(count)
                error != null -> SyncStatus.Error(error, count)
                count > 0 -> SyncStatus.Pending(count)
                else -> SyncStatus.Synced
            }
        }.stateIn(scope, SharingStarted.Eagerly, SyncStatus.LocalOnly)

    /** Mostrar la pantalla de inicio de sesión: solo la primera vez, y solo si hay nube configurada. */
    val shouldPromptSignIn: Boolean get() = SyncConfig.enabled && !prefs.signInPrompted && auth.session.value == null

    fun markSignInPrompted() {
        prefs.signInPrompted = true
    }

    fun start() {
        if (!SyncConfig.enabled) return
        watchNetwork()
        // Debounce: cada cambio local suma al outbox; se sincroniza unos segundos después del
        // último. Solo cuando la cola crece: cuando baja es porque se está subiendo, y reprogramar
        // cancelaría la subida en curso.
        scope.launch {
            var last = -1
            engine.outboxCount.distinctUntilChanged().collect { count ->
                if (last in 0 until count) requestSync(delaySeconds = DEBOUNCE_SECONDS)
                last = count
            }
        }
        // Archivos nuevos (Etapa 17): se suben aparte, los PDF solo con WiFi.
        scope.launch {
            var last = -1
            db.syncDao().observeFileCount().distinctUntilChanged().collect { count ->
                if (last in 0 until count) requestFileUpload(delaySeconds = DEBOUNCE_SECONDS)
                last = count
            }
        }
        auth.session.value?.let { s -> scope.launch { engine.bootstrapFilesIfNeeded(s.userId) } }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                requestSync()
                requestFileUpload()
                startTicker()
            }

            override fun onStop(owner: LifecycleOwner) {
                ticker?.cancel()
                requestSync()
            }
        })
        schedulePeriodic()
    }

    /** Tras iniciar sesión: la carga inicial (si hace falta) y la primera sincronización. */
    suspend fun onSignedIn() {
        val session = auth.session.value ?: return
        prefs.signInPrompted = true
        lastError.value = null
        engine.bootstrapIfNeeded(session.userId)
        engine.bootstrapFilesIfNeeded(session.userId)
        schedulePeriodic()
        requestSync()
        requestFileUpload()
    }

    /**
     * Una pasada completa: sube lo pendiente y baja lo nuevo. Una sola a la vez. Lanza
     * [RemoteException] (después de anotarla para el indicador) si la nube no responde.
     */
    suspend fun runOnce() = runMutex.withLock {
        if (auth.session.value == null) return
        try {
            // Etapa 21: después de restaurar un backup, primero la nube queda igual que el backup.
            if (prefs.restoreReconcile) {
                RestoreReconciler(db, remote).run()
                prefs.restoreReconcile = false
                requestFileUpload()
            }
            if (!engine.paused.value) engine.pushAll()
            applier.pullAll { changes -> _remoteChanges.tryEmit(changes) }
            lastError.value = null
            _lastSync.value = System.currentTimeMillis()
            onPullSucceeded()
            purgeTombstones()
            uploadPageText()
        } catch (e: RemoteException) {
            lastError.value = when (e) {
                is RemoteException.SignedOut -> "La sesión venció. Vuelve a iniciar sesión desde ☁️ Cuenta."
                is RemoteException.Network -> if (online.value) "No se pudo conectar con la nube. Se reintentará solo." else null
                is RemoteException.Server -> "La nube respondió con un error (${e.code}). Se reintentará solo."
            }
            throw e
        }
    }

    /**
     * Etapa 44: lápidas viejas ya subidas, después de subir y bajar bien. Es una limpieza: si
     * falla, la sincronización sigue igual y se reintenta en otra pasada.
     */
    private suspend fun purgeTombstones() {
        try {
            TombstonePurge(db.syncDao(), prefs).runIfDue()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No se pudieron limpiar las lápidas (se reintenta luego): ${e.message}")
        }
    }

    /**
     * Etapa 50: el texto leído de las hojas, para SyntaxStudy. Es un extra: si falla (sin red, o
     * la nube todavía no tiene la migración 013) se reintenta en otra pasada y la sincronización
     * de los cuadernos sigue como si nada.
     */
    private suspend fun uploadPageText() {
        if (engine.paused.value) return
        try {
            val n = pageText.run()
            if (n > 0) Log.i(TAG, "Texto de hojas subido: $n")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Cualquier falla (red, nube sin la migración 013, respuesta rara): espera y reintenta.
            pageText.backOff()
            Log.w(TAG, "No se pudo subir el texto de las hojas (se reintenta luego): ${e.message}")
        }
    }

    /**
     * Después de una bajada exitosa es el único momento en que, con sesión, se borran copias de
     * archivos que ya nadie usa (Etapa 17). Como mucho una vez cada 6 horas.
     */
    private fun onPullSucceeded() {
        val now = System.currentTimeMillis()
        if (now - prefs.lastCleanUp < CLEANUP_EVERY_MS) return
        prefs.lastCleanUp = now
        (context.applicationContext as GabNoteApp).repository.cleanUpMedia(context)
    }

    fun signOut() {
        auth.signOut()
        engine.stopBootstrap()
        lastError.value = null
        val wm = WorkManager.getInstance(context)
        listOf(PUSH_WORK, PERIODIC_WORK, FILES_WORK, PDF_WORK).forEach { wm.cancelUniqueWork(it) }
    }

    fun setPaused(paused: Boolean) {
        engine.setPaused(paused)
        if (!paused) {
            requestSync()
            requestFileUpload()
        }
    }

    /**
     * Limpia pronto las copias que ya nadie usa (Etapa 20b, al borrar una hoja), con las reglas de
     * la Etapa 17: sin sesión, ahora; con sesión, después de la próxima bajada exitosa (sin esperar
     * las 6 h), porque otro dispositivo puede haber agregado algo que use esos archivos.
     */
    fun cleanUpMediaSoon() {
        if (auth.session.value == null) {
            (context.applicationContext as GabNoteApp).repository.cleanUpMedia(context)
            return
        }
        prefs.lastCleanUp = 0
        requestSync(delaySeconds = DEBOUNCE_SECONDS)
    }

    /** Programa una sincronización (reemplaza la que estaba esperando: así funciona el debounce). */
    fun requestSync(delaySeconds: Long = 0) {
        if (!SyncConfig.enabled || auth.session.value == null) return
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(PUSH_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /** Sube los archivos pendientes: imágenes y miniaturas con cualquier red, PDF solo con WiFi. */
    fun requestFileUpload(delaySeconds: Long = 0) {
        if (!SyncConfig.enabled || auth.session.value == null || engine.paused.value) return
        val wm = WorkManager.getInstance(context)
        for ((name, pdf) in listOf(FILES_WORK to false, PDF_WORK to true)) {
            val request = OneTimeWorkRequestBuilder<FileUploadWorker>()
                .setInputData(workDataOf("pdf" to pdf))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (pdf) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build()
                )
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            // KEEP: si ya hay una subida corriendo (un PDF grande, por ejemplo) no se interrumpe;
            // esa subida sigue hasta vaciar la cola, incluidos los archivos que lleguen mientras.
            wm.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
        }
    }

    private fun schedulePeriodic() {
        if (auth.session.value == null) return
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Mientras la app está a la vista: cada ~30 s sube lo pendiente y baja lo nuevo. */
    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                if (auth.session.value == null || !online.value) continue
                runCatching { runOnce() }
                    .onFailure { Log.i(TAG, "Sincronización en primer plano: ${it.message}") }
            }
        }
    }

    private fun watchNetwork() {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        online.value = cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                online.value = true
                requestSync()
                requestFileUpload()
            }

            override fun onLost(network: Network) {
                online.value = false
            }
        })
    }

    companion object {
        const val TAG = "GabNoteSync"
        const val PUSH_WORK = "sync-push"
        const val PERIODIC_WORK = "sync-push-periodic"
        const val FILES_WORK = "sync-files"
        const val PDF_WORK = "sync-files-pdf"
        const val DEBOUNCE_SECONDS = 4L
        const val TICK_MS = 30_000L
        const val CLEANUP_EVERY_MS = 6L * 60 * 60 * 1000
    }
}

/** Sube y baja. Sin red o con error del servidor: WorkManager reintenta con espera exponencial. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as GabNoteApp).sync
        if (sync.session.value == null) return Result.success()
        return try {
            sync.runOnce()
            // El Worker periódico también revisa si quedaron archivos por subir.
            sync.requestFileUpload()
            Result.success()
        } catch (e: RemoteException.SignedOut) {
            Log.w(SyncManager.TAG, "La sesión venció: modo local hasta volver a entrar")
            Result.success()
        } catch (e: RemoteException.Network) {
            Result.retry()
        } catch (e: RemoteException.Server) {
            Log.w(SyncManager.TAG, "Sincronización rechazada: ${e.message}")
            if (e.retryable) Result.retry() else Result.failure()
        }
    }
}
