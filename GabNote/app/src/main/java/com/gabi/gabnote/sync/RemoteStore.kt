package com.gabi.gabnote.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * La nube vista desde la app: un buzón. Todo el código de sincronización habla con esta
 * interfaz; [NeonRemoteStore] es la de verdad y las pruebas usan una en memoria.
 */
interface RemoteStore {
    /** Sube un lote (todo o nada). Repetir el mismo lote no duplica nada. */
    suspend fun push(batch: PushBatch): PushResult

    /** Cambios posteriores a [cursor], en el orden del servidor (Etapa 18). */
    suspend fun pullSince(cursor: SyncCursor, limit: Int): PullPage

    /** Sube [file] como [name]. Devuelve false si ya estaba en la nube (no se volvió a subir). */
    suspend fun uploadFile(kind: FileKind, name: String, file: File): Boolean

    /** Baja [name] a [target]. Devuelve false si no existe en la nube. */
    suspend fun downloadFile(kind: FileKind, name: String, target: File): Boolean

    suspend fun fileExists(kind: FileKind, name: String): Boolean

    /**
     * Etapa 50: texto leído de cada hoja que ya tiene la nube, {uid de hoja → updatedAt}.
     * Solo lo usa [PageTextUpload]; por defecto la nube no guarda texto.
     */
    suspend fun pageTextState(): Map<String, Long> = emptyMap()

    /** Etapa 50: sube un lote de textos de hoja. Devuelve cuántos se guardaron. */
    suspend fun pushPageText(rows: List<PageTextDto>): Int = 0
}

/** Carpeta del archivo en la nube (igual que en filesDir). */
enum class FileKind(val wire: String) { MEDIA("media"), TAGS("tags"), PDF("pdf"), TEMPLATES("templates"), RECORDINGS("recordings") }

/** Problemas al hablar con la nube. */
sealed class RemoteException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** Sin red o se cortó: se reintenta más tarde. */
    class Network(cause: Throwable) : RemoteException("Sin conexión", cause)

    /** La sesión ya no vale: hay que volver a iniciar sesión. */
    class SignedOut : RemoteException("Hay que volver a iniciar sesión")

    /** La nube respondió con un error. [retryable] para 5xx y 429. */
    class Server(val code: Int, message: String) : RemoteException("Error $code: $message") {
        val retryable get() = code >= 500 || code == 429
    }
}

// ---- Lo que viaja (nombres = columnas de Neon) ---------------------------------------------

@Serializable
data class PushBatch(
    val notebooks: List<NotebookDto> = emptyList(),
    val pages: List<PageDto> = emptyList(),
    val elements: List<ElementDto> = emptyList(),
    val tags: List<TagDto> = emptyList(),
    val deletes: List<DeleteDto> = emptyList(),
    /** Etapa 24. */
    val folders: List<FolderDto> = emptyList(),
    /** Etapa 26. */
    val templates: List<TemplateDto> = emptyList(),
    /** Etapa 28. */
    val links: List<LinkDto> = emptyList(),
    /** Etapa 29a. */
    val layers: List<LayerDto> = emptyList(),
    /** Etapa 30a. */
    val recordings: List<RecordingDto> = emptyList(),
) {
    fun isEmpty() = notebooks.isEmpty() && pages.isEmpty() && elements.isEmpty() && tags.isEmpty() &&
        deletes.isEmpty() && folders.isEmpty() && templates.isEmpty() && links.isEmpty() && layers.isEmpty() &&
        recordings.isEmpty()
    val size get() = notebooks.size + pages.size + elements.size + tags.size + deletes.size + folders.size +
        templates.size + links.size + layers.size + recordings.size
}

/** Grabación de audio de un cuaderno (Etapa 30a). [file]: el .m4a en el bucket (tipo "recordings"). */
@Serializable
data class RecordingDto(
    val uid: String,
    @SerialName("notebook_uid") val notebookUid: String,
    val file: String,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("created_at") val createdAt: Long,
)

/** Capa de una hoja (Etapa 29a). */
@Serializable
data class LayerDto(
    val uid: String,
    @SerialName("notebook_uid") val notebookUid: String,
    @SerialName("page_uid") val pageUid: String,
    val name: String,
    @SerialName("sort_order") val sortOrder: Int,
    val visible: Boolean = true,
    val locked: Boolean = false,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

/** Enlace (Etapa 28). [type]: PAGE, NOTEBOOK o URL; [target]: uid de la hoja o del cuaderno, o la dirección. */
@Serializable
data class LinkDto(
    val uid: String,
    @SerialName("notebook_uid") val notebookUid: String,
    @SerialName("page_uid") val pageUid: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val type: String,
    val target: String,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

/** Plantilla propia (Etapa 26). [file]: nombre de su imagen en el bucket (tipo "templates"). */
@Serializable
data class TemplateDto(
    val uid: String,
    val name: String,
    val file: String,
    val width: Int,
    val height: Int,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

/** Carpeta de la biblioteca (Etapa 24). */
@Serializable
data class FolderDto(
    val uid: String,
    val name: String,
    val color: Int,
    @SerialName("sort_order") val sortOrder: Int,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

/** Texto leído de una hoja (Etapa 50), para que SyntaxStudy lo use como material de estudio. */
@Serializable
data class PageTextDto(
    @SerialName("page_uid") val pageUid: String,
    @SerialName("notebook_uid") val notebookUid: String,
    val text: String,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class PushResult(val written: Int = 0, val skipped: List<String> = emptyList())

@Serializable
data class NotebookDto(
    val uid: String,
    val title: String,
    @SerialName("cover_color") val coverColor: Int,
    @SerialName("sort_order") val sortOrder: Int,
    @SerialName("pdf_file") val pdfFile: String?,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
    /** Etapa 24: uid de su carpeta (null = raíz) y estrella. */
    @SerialName("folder_uid") val folderUid: String? = null,
    val favorite: Boolean = false,
    /** Etapa 27: hoja continua. */
    val continuous: Boolean = false,
)

@Serializable
data class PageDto(
    val uid: String,
    @SerialName("notebook_uid") val notebookUid: String,
    val position: Double,
    @SerialName("width_pt") val widthPt: Float,
    @SerialName("height_pt") val heightPt: Float,
    @SerialName("template_id") val templateId: String?,
    @SerialName("pdf_page") val pdfPage: Int?,
    @SerialName("updated_at") val updatedAt: Long,
)

/**
 * Elemento inmutable. [data] lleva el detalle de su tipo; [inputsB64] los puntos del trazo
 * (proto de androidx.ink comprimido) en base64, solo en trazos y formas.
 */
@Serializable
data class ElementDto(
    val uid: String,
    @SerialName("notebook_uid") val notebookUid: String,
    @SerialName("page_uid") val pageUid: String,
    val type: String,
    @SerialName("z_index") val zIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    @SerialName("created_at") val createdAt: Long,
    val data: JsonObject,
    @SerialName("inputs_b64") val inputsB64: String? = null,
    /** Etapa 29a: uid de su capa; null = la Principal de su hoja. */
    @SerialName("layer_uid") val layerUid: String? = null,
    /** Etapa 30b: grabación y momento (ms) en que se hizo el trazo. */
    @SerialName("audio_uid") val audioUid: String? = null,
    @SerialName("audio_ms") val audioMs: Long? = null,
)

@Serializable
data class TagDto(
    val uid: String,
    @SerialName("notebook_uid") val notebookUid: String,
    @SerialName("page_uid") val pageUid: String,
    val name: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    @SerialName("thumb_file") val thumbFile: String?,
    @SerialName("created_at") val createdAt: Long,
)

@Serializable
data class DeleteDto(
    val uid: String,
    val kind: String,
    @SerialName("deleted_at") val deletedAt: Long,
)

/**
 * Hasta dónde se bajó (Etapa 18): id de la transacción del servidor y número de secuencia de la
 * última fila recibida. Los dos los asigna el servidor; nunca se usa el reloj del dispositivo.
 */
data class SyncCursor(val xid: String = "0", val seq: Long = 0) {
    fun encode() = "$xid:$seq"

    companion object {
        val START = SyncCursor()
        fun decode(text: String?): SyncCursor =
            text?.split(':')?.takeIf { it.size == 2 }?.let { SyncCursor(it[0], it[1].toLong()) } ?: START
    }
}

/** Un cambio bajado: [kind] NOTEBOOK, PAGE, ELEMENT, TAG o DELETE, y la fila en JSON. */
@Serializable
data class RemoteItem(@SerialName("k") val kind: String, @SerialName("b") val body: JsonObject)

/** Una página de cambios bajados, en orden. */
data class PullPage(val items: List<RemoteItem>, val cursor: SyncCursor, val hasMore: Boolean)
