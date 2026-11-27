package com.gabi.gabnote.canvas

import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.ImmutableStrokeInputBatch
import androidx.ink.strokes.StrokeInputBatch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Convierte los puntos de un trazo (x, y, tiempo, presión, inclinación) en bytes y de vuelta.
 * El formato es el de ink-storage: proto binario comprimido con gzip.
 * La forma del trazo no se guarda; se recalcula a partir de los puntos y el pincel.
 *
 * Llamar fuera del hilo principal cuando son muchos trazos.
 */
object StrokeCodec {
    fun encode(inputs: StrokeInputBatch): ByteArray =
        ByteArrayOutputStream().use { out ->
            inputs.encode(out)
            out.toByteArray()
        }

    fun decode(bytes: ByteArray): ImmutableStrokeInputBatch =
        ByteArrayInputStream(bytes).use { StrokeInputBatch.decode(it) }
}
