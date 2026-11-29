package com.gabi.gabnote.canvas

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Portapapeles de GabNote (Etapa 23): lo que se copió con el lazo, para pegarlo en esta hoja, en
 * otra o en otro cuaderno. Vive mientras la app está abierta (uno solo para toda la app).
 *
 * Los elementos se guardan tal cual (son inmutables); al pegar se hacen copias con ids nuevos.
 * Las fotos comparten el archivo: es el mismo contenido.
 *
 * "Pegar" usa lo más reciente entre esto y el portapapeles de Android (texto o imagen copiados en
 * otra app). Para saber qué es más reciente no se comparan relojes: al copiar aquí se anota la
 * marca de tiempo del portapapeles de Android; si después cambia, lo de Android es más nuevo.
 */
class PageClipboard(context: Context) {

    private val system = context.getSystemService(ClipboardManager::class.java)

    private val _items = MutableStateFlow<List<PageItem>>(emptyList())
    val items: StateFlow<List<PageItem>> = _items.asStateFlow()

    /** Marca del portapapeles de Android cuando se copió aquí (null: no había nada). */
    private var systemStampAtCopy: Long? = null

    fun copy(selection: List<PageItem>) {
        if (selection.isEmpty()) return
        _items.value = selection.sortedWith(compareBy({ it.z }, { it.id }))
        systemStampAtCopy = systemDescription()?.timestamp
    }

    /** Qué se pegaría ahora. */
    sealed interface Source {
        class Items(val items: List<PageItem>) : Source
        class Text(val text: String) : Source
        class Image(val uri: Uri) : Source
    }

    private fun systemDescription(): ClipDescription? =
        runCatching { if (system?.hasPrimaryClip() == true) system.primaryClipDescription else null }.getOrNull()

    /** ¿El portapapeles de Android tiene texto o imagen? (Solo mira la descripción: no avisa "pegado".) */
    private fun systemKind(): Boolean? {
        val d = systemDescription() ?: return null
        return when {
            d.hasMimeType("image/*") -> true
            d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || d.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) -> false
            else -> null
        }
    }

    /** ¿Lo de Android es más nuevo que lo copiado aquí? */
    private fun systemIsNewer(): Boolean {
        if (systemKind() == null) return false
        if (_items.value.isEmpty()) return true
        return systemDescription()?.timestamp != systemStampAtCopy
    }

    /** Para mostrar el botón Pegar. */
    fun canPaste(): Boolean = _items.value.isNotEmpty() || systemKind() != null

    /**
     * Lo que se va a pegar. Leer el portapapeles de Android hace que Android avise que GabNote
     * lo usó: solo se lee al pegar.
     */
    fun source(context: Context): Source? {
        if (systemIsNewer()) {
            val clip = runCatching { system?.primaryClip }.getOrNull()
            val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            if (item != null) {
                val isImage = clip.description.hasMimeType("image/*")
                if (isImage && item.uri != null) return Source.Image(item.uri)
                // Saltos de línea de Windows ("\r\n") → "\n".
                val text = item.coerceToText(context)?.toString()?.replace("\r\n", "\n")?.trim()
                if (!text.isNullOrEmpty()) return Source.Text(text)
            }
        }
        return _items.value.takeIf { it.isNotEmpty() }?.let { Source.Items(it) }
    }

    fun addListener(listener: ClipboardManager.OnPrimaryClipChangedListener) = system?.addPrimaryClipChangedListener(listener)

    fun removeListener(listener: ClipboardManager.OnPrimaryClipChangedListener) = system?.removePrimaryClipChangedListener(listener)
}
