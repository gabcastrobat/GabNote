package com.gabi.gabnote.audio

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gabi.gabnote.data.entity.RecordingEntity
import com.gabi.gabnote.data.media.RecordingFiles
import com.gabi.gabnote.sync.FileFetcher
import com.gabi.gabnote.sync.FileKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Reproductor de las grabaciones del cuaderno (Etapa 30a): una a la vez, con pausa, adelantar
 * 10 s y velocidad (sin cambiar el tono). Si el audio viene de otro dispositivo y todavía no está
 * aquí, se pide (con WiFi) y empieza solo cuando llega. Solo desde el hilo principal.
 */
class RecordingPlayer(private val context: Context, private val scope: CoroutineScope) {

    /** Grabación abierta en el reproductor (null = ninguna). */
    var currentId by mutableStateOf<Long?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var speed by mutableFloatStateOf(1f)
        private set

    /** Grabación que se está bajando para escucharla. */
    var downloadingId by mutableStateOf<Long?>(null)
        private set

    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var waiting: RecordingEntity? = null

    /** Se guarda aquí: [FileFetcher] solo tiene una referencia débil. */
    private val arrived: (FileKind, String) -> Unit = { kind, name ->
        val rec = waiting
        if (kind == FileKind.RECORDINGS && rec != null && rec.file == name) {
            waiting = null
            downloadingId = null
            open(rec)
        }
    }

    init {
        FileFetcher.addListener(arrived)
    }

    /** ▶️ / ⏸ de [rec]. Devuelve un aviso para mostrar, si hace falta. */
    fun toggle(rec: RecordingEntity): String? {
        if (currentId == rec.id && player != null) {
            if (playing) pause() else resume()
            return null
        }
        return open(rec)
    }

    private fun open(rec: RecordingEntity): String? {
        release()
        val file = RecordingFiles.file(context, rec.file)
        if (!file.exists()) {
            waiting = rec
            downloadingId = rec.id
            FileFetcher.need(context, FileKind.RECORDINGS, rec.file)
            return "Bajando la grabación (necesita WiFi)…"
        }
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.path)
            mp.prepare()
        } catch (e: Exception) {
            Log.e("GabNoteAudio", "No se pudo abrir ${rec.file}", e)
            mp.release()
            return "No se pudo abrir la grabación"
        }
        mp.setOnCompletionListener {
            playing = false
            ticker?.cancel()
            positionMs = durationMs
        }
        player = mp
        currentId = rec.id
        durationMs = mp.duration.toLong().coerceAtLeast(0)
        positionMs = 0
        resume()
        return null
    }

    private fun resume() {
        val mp = player ?: return
        if (positionMs >= durationMs) {
            mp.seekTo(0)
            positionMs = 0
        }
        mp.playbackParams = mp.playbackParams.setSpeed(speed)
        mp.start()
        playing = true
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                positionMs = player?.currentPosition?.toLong() ?: break
                delay(250)
            }
        }
    }

    fun pause() {
        val mp = player ?: return
        if (playing) mp.pause()
        playing = false
        ticker?.cancel()
        positionMs = mp.currentPosition.toLong()
    }

    /** ⏩ 10 s (sin pasar del final). */
    fun forward() {
        val mp = player ?: return
        val target = (mp.currentPosition + SKIP_MS).coerceAtMost(mp.duration)
        mp.seekTo(target)
        positionMs = target.toLong()
    }

    /** Pasa a la velocidad siguiente: 1× → 1.25× → 1.5× → 2× → 0.75× → 1×. */
    fun nextSpeed() {
        speed = SPEEDS[(SPEEDS.indexOf(speed) + 1).mod(SPEEDS.size)]
        // En pausa se aplica al seguir (cambiarla en pausa haría que empiece a sonar).
        if (playing) player?.let { it.playbackParams = it.playbackParams.setSpeed(speed) }
    }

    /** Si [id] está abierta o bajándose, se cierra (p. ej. antes de borrarla). */
    fun closeIf(id: Long) {
        if (currentId == id || downloadingId == id) release()
    }

    fun release() {
        ticker?.cancel()
        player?.release()
        player = null
        currentId = null
        playing = false
        positionMs = 0
        durationMs = 0
        waiting = null
        downloadingId = null
    }

    companion object {
        const val SKIP_MS = 10_000
        val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)

        fun speedLabel(speed: Float): String =
            (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString().trimEnd('0')) + "×"
    }
}
