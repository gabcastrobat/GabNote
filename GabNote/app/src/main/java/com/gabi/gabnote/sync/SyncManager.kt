package com.gabi.gabnote.sync

import android.content.Context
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
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.data.db.GabNoteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Todo lo de sincronizar, en un lugar. Sin sesión no hace nada: la app queda en modo local.
 *
 * Cuándo sube: al abrir la app, al pasar a segundo plano, unos segundos después de cada cambio,
 * cada ~30 s mientras la app está a la vista, y con un Worker periódico de WorkManager.
 */
class SyncManager(private val context: Context, private val db: GabNoteDatabase) {

    private val http = NeonRemoteStore.httpClient()
    private val prefs = SyncPrefs(context)
    val auth = NeonAuth(http, SessionStore(context))
    private val remote: RemoteStore = NeonRemoteStore(auth, http)
    val engine = SyncEngine(db, remote, prefs)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ticker: Job? = null

    val session: StateFlow<StoredSession?> get() = auth.session

    /** Mostrar la pantalla de inicio de sesión: solo la primera vez, y solo si hay nube configurada. */
    val shouldPromptSignIn: Boolean get() = SyncConfig.enabled && !prefs.signInPrompted && auth.session.value == null

    fun markSignInPrompted() {
        prefs.signInPrompted = true
    }

    fun start() {
        if (!SyncConfig.enabled) return
        // Debounce: cada cambio local suma al outbox; se sube unos segundos después del último.
        scope.launch {
            engine.outboxCount.distinctUntilChanged().drop(1).collect { count ->
                if (count > 0) requestPush(delaySeconds = DEBOUNCE_SECONDS)
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                requestPush()
                startTicker()
            }

            override fun onStop(owner: LifecycleOwner) {
                ticker?.cancel()
                requestPush()
            }
        })
        schedulePeriodic()
    }

    /** Tras iniciar sesión: la carga inicial (si hace falta) y la primera subida. */
    suspend fun onSignedIn() {
        val session = auth.session.value ?: return
        prefs.signInPrompted = true
        engine.bootstrapIfNeeded(session.userId)
        schedulePeriodic()
        requestPush()
    }

    fun signOut() {
        auth.signOut()
        engine.stopBootstrap()
        WorkManager.getInstance(context).cancelUniqueWork(PUSH_WORK)
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK)
    }

    fun setPaused(paused: Boolean) {
        engine.setPaused(paused)
        if (!paused) requestPush()
    }

    /** Programa una subida (reemplaza la que estaba esperando: así funciona el debounce). */
    fun requestPush(delaySeconds: Long = 0) {
        if (!SyncConfig.enabled || auth.session.value == null || engine.paused.value) return
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(PUSH_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    private fun schedulePeriodic() {
        if (auth.session.value == null) return
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Mientras la app está a la vista: cada ~30 s, si hay algo pendiente. */
    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                if (auth.session.value == null || engine.paused.value) continue
                if (db.syncDao().outboxCount() == 0) continue
                runCatching { engine.pushAll() }
                    .onFailure { Log.i(TAG, "Subida en primer plano: ${it.message}") }
            }
        }
    }

    companion object {
        const val TAG = "GabNoteSync"
        const val PUSH_WORK = "sync-push"
        const val PERIODIC_WORK = "sync-push-periodic"
        const val DEBOUNCE_SECONDS = 4L
        const val TICK_MS = 30_000L
    }
}

/** Sube el outbox. Sin red o con error del servidor: WorkManager reintenta con espera exponencial. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as GabNoteApp).sync
        if (sync.session.value == null) return Result.success()
        return try {
            sync.engine.pushAll()
            Result.success()
        } catch (e: RemoteException.SignedOut) {
            Log.w(SyncManager.TAG, "La sesión venció: modo local hasta volver a entrar")
            Result.success()
        } catch (e: RemoteException.Network) {
            Result.retry()
        } catch (e: RemoteException.Server) {
            Log.w(SyncManager.TAG, "Subida rechazada: ${e.message}")
            if (e.retryable) Result.retry() else Result.failure()
        }
    }
}
