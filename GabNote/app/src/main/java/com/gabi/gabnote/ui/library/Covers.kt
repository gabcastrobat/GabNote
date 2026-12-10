package com.gabi.gabnote.ui.library

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.gabi.gabnote.data.media.CoverFiles

/**
 * Portadas propias en la biblioteca: carga en segundo plano, caché en memoria y un número de
 * versión que sube al cambiar o quitar una portada (así solo se recarga la tarjeta que cambió).
 */
class CoverStore(private val context: Context) {

    /** Sube con cada cambio de portada: las tarjetas lo leen para recargarse. */
    var version by mutableIntStateOf(0)
        private set

    /** uid → portada (o nada: se recuerda que no tiene, para no ir al disco en cada tarjeta). */
    private val memory = object : LruCache<String, Entry>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Entry) = value.bitmap?.let { it.width * it.height * 4 } ?: 64
    }

    private class Entry(val bitmap: ImageBitmap?)

    /** Lo que ya está en memoria (sin ir al disco): evita que la tarjeta parpadee al volver. */
    fun peek(uid: String): ImageBitmap? = memory.get(uid)?.bitmap

    suspend fun get(uid: String): ImageBitmap? {
        if (uid.isEmpty()) return null
        memory.get(uid)?.let { return it.bitmap }
        val bmp: Bitmap? = CoverFiles.load(context, uid)
        val image = bmp?.asImageBitmap()
        memory.put(uid, Entry(image))
        return image
    }

    suspend fun set(uid: String, uri: Uri): Boolean {
        val ok = CoverFiles.import(context, uid, uri)
        memory.remove(uid)
        version++
        return ok
    }

    suspend fun remove(uid: String) {
        CoverFiles.remove(context, uid)
        memory.remove(uid)
        version++
    }

    fun has(uid: String): Boolean = CoverFiles.exists(context, uid)
}

/** La da LibraryScreen; null fuera de la biblioteca (las tarjetas usan la portada de siempre). */
val LocalCovers = staticCompositionLocalOf<CoverStore?> { null }

/** La portada propia del cuaderno [uid], o null mientras carga o si usa la de siempre. */
@Composable
fun rememberCover(uid: String): ImageBitmap? {
    val store = LocalCovers.current ?: return null
    val version = store.version
    val cover by produceState(initialValue = store.peek(uid), uid, version) { value = store.get(uid) }
    return cover
}
