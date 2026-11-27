package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.gabi.gabnote.data.media.MediaFiles
import java.util.concurrent.Executors

/**
 * Fotos y stickers ya cargados en memoria. Si una imagen no está, se carga en segundo plano y
 * se avisa con [onLoaded] para redibujar. El tamaño total se limita a 1/6 de la memoria de la app.
 */
class MediaCache(private val context: Context) {

    private val maxBytes = (Runtime.getRuntime().maxMemory() / 6).toInt()
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val loading = HashSet<String>()
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    var onLoaded: (() -> Unit)? = null

    /** Devuelve la imagen si está lista; si no, la pide y devuelve null por ahora. */
    fun get(file: String): Bitmap? {
        cache.get(file)?.let { return it }
        if (loading.add(file)) {
            executor.execute {
                val bitmap = MediaFiles.load(context, file)
                main.post {
                    loading.remove(file)
                    if (bitmap != null) {
                        cache.put(file, bitmap)
                        onLoaded?.invoke()
                    }
                }
            }
        }
        return null
    }
}
