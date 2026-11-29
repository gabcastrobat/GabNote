package com.gabi.gabnote.ml

import android.graphics.RectF
import androidx.ink.strokes.StrokeInput
import com.gabi.gabnote.canvas.InkItem
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Reconocimiento de escritura a mano con ML Kit Digital Ink, en español.
 * El modelo se descarga una sola vez; después todo funciona sin internet, en la tablet.
 */
object Handwriting {

    private val model: DigitalInkRecognitionModel by lazy {
        DigitalInkRecognitionModel.builder(DigitalInkRecognitionModelIdentifier.ES).build()
    }
    private val manager get() = RemoteModelManager.getInstance()
    private var recognizer: DigitalInkRecognizer? = null

    suspend fun isModelReady(): Boolean = manager.isModelDownloaded(model).await()

    /** Descarga el modelo de español (necesita internet solo esta vez). */
    suspend fun download() {
        manager.download(model, DownloadConditions.Builder().build()).await()
    }

    /**
     * Reconoce los trazos (en el orden en que se escribieron) y devuelve hasta [max] opciones,
     * de la más probable a la menos.
     */
    suspend fun recognize(strokes: List<InkItem>, area: RectF, max: Int = 3, preContext: String = ""): List<String> {
        val client = client()

        val ink = Ink.builder()
        val input = StrokeInput()
        for (item in strokes.sortedBy { it.id }) {
            val inputs = item.stroke.inputs
            val stroke = Ink.Stroke.builder()
            for (i in 0 until inputs.size) {
                inputs.populate(i, input)
                stroke.addPoint(Ink.Point.create(input.x - area.left, input.y - area.top, item.id * 100_000 + input.elapsedTimeMillis))
            }
            ink.addStroke(stroke.build())
        }
        val context = RecognitionContext.builder()
            // Lo escrito justo antes (la línea anterior, al indexar): mejora el reconocimiento.
            .setPreContext(preContext)
            .setWritingArea(WritingArea(area.width().coerceAtLeast(1f), area.height().coerceAtLeast(1f)))
            .build()
        val result = client.recognize(ink.build(), context).await()
        return result.candidates.map { it.text.trim() }.filter { it.isNotEmpty() }.distinct().take(max)
    }

    /** Uno solo para la app (lo usan ✨ y el índice de búsqueda, Etapa 25b). */
    @Synchronized
    private fun client(): DigitalInkRecognizer = recognizer ?: DigitalInkRecognition.getClient(
        DigitalInkRecognizerOptions.builder(model).setMaxResultCount(3).build()
    ).also { recognizer = it }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }
}
