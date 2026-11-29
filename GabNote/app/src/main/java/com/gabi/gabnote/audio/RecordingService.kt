package com.gabi.gabnote.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.MainActivity
import com.gabi.gabnote.data.media.RecordingFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Grabación de audio (Etapa 30a). Hay una sola a la vez, de un cuaderno. La lleva
 * [RecordingService] (servicio en primer plano de tipo micrófono), así no se corta al apagar la
 * pantalla, al cambiar de hoja ni al salir del cuaderno.
 */
object Recorder {
    /** Tope de una grabación: 120 min. */
    const val MAX_MS = 120 * 60 * 1000

    /** La grabación en curso. [startedAt] es de [SystemClock.elapsedRealtime]. */
    data class Active(
        val notebookId: Long,
        val notebookTitle: String,
        val file: String,
        val startedAt: Long,
        val createdAt: Long,
        /** Etapa 30b: uid que tendrá la grabación (los trazos lo guardan mientras se graba). */
        val uid: String,
    )

    private val _active = MutableStateFlow<Active?>(null)
    val active: StateFlow<Active?> = _active

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Avisos para la pantalla ("Grabación guardada", "No se pudo grabar"…). */
    val events: SharedFlow<String> = _events

    internal fun set(active: Active?) { _active.value = active }
    internal fun say(message: String) { _events.tryEmit(message) }

    fun start(context: Context, notebookId: Long, title: String) {
        val intent = Intent(context, RecordingService::class.java)
            .setAction(RecordingService.ACTION_START)
            .putExtra(RecordingService.EXTRA_NOTEBOOK, notebookId)
            .putExtra(RecordingService.EXTRA_TITLE, title)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
        if (_active.value == null) return
        context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
    }

    /** "12:05" o "1:02:05". */
    fun format(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}

class RecordingService : Service() {

    private var recorder: MediaRecorder? = null
    private var current: Recorder.Active? = null
    private var finishing = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val notebookId = intent.getLongExtra(EXTRA_NOTEBOOK, -1)
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                // El servicio se pidió en primer plano: hay que mostrar el aviso sí o sí.
                goForeground(title)
                if (current == null && notebookId >= 0) begin(notebookId, title)
                else if (current == null) stopSelf()
            }
            ACTION_STOP -> finish(null)
            else -> if (current == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun goForeground(title: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Grabación de audio", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Aviso mientras GabNote graba audio"
                }
            )
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(title), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    private fun notification(title: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("🎙️ Grabando")
            .setContentText(title.ifBlank { "GabNote" })
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Detener", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun begin(notebookId: Long, title: String) {
        val name = RecordingFiles.newName()
        val file = RecordingFiles.file(this, name)
        val rec = MediaRecorder(this)
        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioChannels(1)
            rec.setAudioSamplingRate(SAMPLE_RATE)
            rec.setAudioEncodingBitRate(BIT_RATE)
            rec.setMaxDuration(Recorder.MAX_MS)
            rec.setOutputFile(file.path)
            rec.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) finish("Llegó al máximo de 120 min")
            }
            rec.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "Error del grabador: $what/$extra")
                finish("La grabación se cortó por un error")
            }
            rec.prepare()
            rec.start()
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo empezar a grabar", e)
            rec.release()
            file.delete()
            Recorder.say("No se pudo grabar: ¿otra app está usando el micrófono?")
            stopEverything()
            return
        }
        recorder = rec
        current = Recorder.Active(
            notebookId, title, name, SystemClock.elapsedRealtime(), System.currentTimeMillis(),
            uid = com.gabi.gabnote.data.entity.newUid(),
        )
        Recorder.set(current)
    }

    /** Detiene y guarda la grabación ([note]: por qué terminó, si no fue por "Detener"). */
    private fun finish(note: String?) {
        val rec = recorder
        val active = current
        if (rec == null || active == null || finishing) {
            if (rec == null && !finishing) stopEverything()
            return
        }
        finishing = true
        recorder = null
        val stopped = runCatching { rec.stop() }.isSuccess
        rec.release()
        val file = RecordingFiles.file(this, active.file)
        val elapsed = SystemClock.elapsedRealtime() - active.startedAt
        scope.launch {
            if (!stopped || !file.exists() || file.length() == 0L) {
                // Muy corta (MediaRecorder no alcanza a escribir nada): no se guarda.
                file.delete()
                Recorder.say("La grabación fue demasiado corta")
            } else {
                val duration = durationOf(file) ?: elapsed
                try {
                    (application as GabNoteApp).repository.addRecording(active.notebookId, active.file, duration, active.createdAt, active.uid)
                    Recorder.say(listOfNotNull(note, "🎙️ Grabación guardada (${Recorder.format(duration)})").joinToString(". "))
                } catch (e: Exception) {
                    // Por ejemplo, el cuaderno se borró mientras se grababa.
                    Log.e(TAG, "No se pudo guardar la grabación", e)
                    file.delete()
                    Recorder.say("No se pudo guardar la grabación")
                }
            }
            stopEverything()
        }
    }

    private fun durationOf(file: File): Long? = runCatching {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(file.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }
    }.getOrNull()

    private fun stopEverything() {
        current = null
        finishing = false
        Recorder.set(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // Si el sistema cierra el servicio a mitad, se suelta el micrófono (el archivo queda a medias).
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null
        if (current != null) Recorder.set(null)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.gabi.gabnote.GRABAR"
        const val ACTION_STOP = "com.gabi.gabnote.DETENER"
        const val EXTRA_NOTEBOOK = "notebookId"
        const val EXTRA_TITLE = "title"
        private const val CHANNEL = "grabacion"
        private const val NOTIFICATION_ID = 3001
        private const val SAMPLE_RATE = 44_100
        /** AAC mono a 64 kbps: unos 29 MB por hora. */
        private const val BIT_RATE = 64_000
        private const val TAG = "GabNoteAudio"
    }
}
