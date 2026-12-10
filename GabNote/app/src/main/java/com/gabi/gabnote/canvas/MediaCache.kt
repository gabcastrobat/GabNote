package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.sync.FileFetcher
import com.gabi.gabnote.sync.FileKind
import java.io.File
import java.util.concurrent.Executors

/**
 * Fotos y stickers ya cargados en memoria. Si una imagen no está, se carga en segundo plano y
 * se avisa con [onLoaded] para redibujar. El tamaño total se limita a 1/6 de la memoria de la app.
 */
class MediaCache(private val context: Context) {

    private companion object {
        /**
         * Arreglo: antes cada lienzo (el de la hoja, el material al lado…) creaba su propio hilo y
         * nunca lo cerraba; al abrir y cerrar cuadernos se acumulaban hilos dormidos. Ahora
         * todas las cachés comparten uno solo, de prioridad baja.
         */
        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "GabNote-Media").apply { priority = Thread.NORM_PRIORITY - 1 }
        }
    }

    private val maxBytes = (Runtime.getRuntime().maxMemory() / 6).toInt()
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val loading = HashSet<String>()
    private val main = Handler(Looper.getMainLooper())

    /** Archivos que existen pero no se pudieron leer (dañados): no se reintenta en cada cuadro. */
    private val failed = HashSet<String>()

    var onLoaded: (() -> Unit)? = null

    /** Imágenes que no están en este dispositivo y se pidieron a la nube (Etapa 17). */
    private val missing = HashSet<String>()

    /** Se guarda aquí: FileFetcher solo tiene una referencia débil. */
    private val arrival: (FileKind, String) -> Unit = { kind, name ->
        if (kind == FileKind.MEDIA && missing.remove(name)) onLoaded?.invoke()
    }

    init {
        FileFetcher.addListener(arrival)
    }

    /** true mientras la imagen baja de la nube: se dibuja el marcador gris. */
    fun isDownloading(file: String): Boolean = file in missing

    /** Devuelve la imagen si está lista; si no, la pide y devuelve null por ahora. */
    fun get(file: String): Bitmap? {
        cache.get(file)?.let { return it }
        if (file in missing || file in failed) return null
        if (loading.add(file)) {
            executor.execute {
                val exists = File(MediaFiles.mediaDir(context), file).exists()
                // Una foto enorme puede no caber en memoria: mejor sin foto que cerrar la app.
                val bitmap = if (exists) runCatching { MediaFiles.load(context, file) }.getOrNull() else null
                main.post {
                    loading.remove(file)
                    if (bitmap != null) {
                        cache.put(file, bitmap)
                        onLoaded?.invoke()
                    } else if (exists) {
                        failed.add(file)
                    } else {
                        // Falta en este dispositivo: se baja cuando haga falta (descarga perezosa).
                        missing.add(file)
                        FileFetcher.need(context, FileKind.MEDIA, file)
                        onLoaded?.invoke()
                    }
                }
            }
        }
        return null
    }
}
