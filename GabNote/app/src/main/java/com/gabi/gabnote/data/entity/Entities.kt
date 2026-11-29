package com.gabi.gabnote.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/** Id global (UUID en minúsculas) de una fila: lo único que conocerá la nube. El Long sigue de clave local. */
fun newUid(): String = UUID.randomUUID().toString()

/** Cuaderno. */
@Entity(tableName = "notebook", indices = [Index(value = ["uid"], unique = true)])
data class NotebookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    /** Color de portada en ARGB. */
    val coverColor: Int,
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
    /** Cuaderno hecho con un PDF (Etapa 14): nombre de su copia en filesDir/pdf; si no, null. */
    @ColumnInfo(defaultValue = "NULL") val pdfFile: String? = null,
    /** Id global para sincronizar (Etapa 15). */
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
    /** Etapa 24: carpeta donde está (null = raíz). Sin llave foránea: una carpeta borrada = raíz. */
    @ColumnInfo(defaultValue = "NULL", index = true) val folderId: Long? = null,
    /** Etapa 24: marcado con estrella (va arriba de todo). */
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
    /** Etapa 27: "Hoja continua": cada hoja crece hacia abajo al escribir cerca del borde. */
    @ColumnInfo(defaultValue = "0") val continuous: Boolean = false,
)

/**
 * Plantilla propia (Etapa 26): una imagen (o una página de un PDF ya convertida a imagen) en
 * filesDir/templates. [id] es un UUID: es lo que guarda page.templateId como "img:<id>" y lo que
 * conoce la nube. [width]/[height] en píxeles de la imagen.
 */
@Entity(tableName = "template")
data class TemplateEntity(
    @PrimaryKey val id: String,
    val name: String,
    val file: String,
    val width: Int,
    val height: Int,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val templateId: String get() = "$PREFIX$id"

    companion object {
        const val PREFIX = "img:"

        /** "img:<id>" → <id>; null si es un formato de los de siempre. */
        fun idOf(templateId: String?): String? = templateId?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)
    }
}

/** Carpeta de la biblioteca (Etapa 24): un solo nivel, con nombre y color. */
@Entity(tableName = "folder", indices = [Index(value = ["uid"], unique = true)])
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Color en ARGB. */
    val color: Int,
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

/** Hoja de un cuaderno. El tamaño está en unidades de la hoja, no en píxeles de pantalla. */
@Entity(
    tableName = "page",
    foreignKeys = [
        ForeignKey(
            entity = NotebookEntity::class,
            parentColumns = ["id"],
            childColumns = ["notebookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("notebookId", "position"), Index(value = ["uid"], unique = true)],
)
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notebookId: Long,
    /**
     * Orden dentro del cuaderno (índice fraccional desde la Etapa 15: entre 2.0 y 3.0 cabe 2.5).
     * Empates: se desempata por [uid].
     */
    val position: Double,
    val widthPt: Float,
    val heightPt: Float,
    /** Se usa cuando lleguen las plantillas; por ahora null. */
    val templateId: String?,
    val updatedAt: Long,
    /** Página del PDF del cuaderno que va de fondo (desde 0); null en las hojas normales. */
    @ColumnInfo(defaultValue = "NULL") val pdfPage: Int? = null,
    /** Id global para sincronizar (Etapa 15). */
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

enum class ElementType { STROKE, IMAGE, SHAPE, STICKER, TAPE, TEXT }

/**
 * Lo que comparten todos los elementos de una hoja. Cada tipo guarda su detalle en una
 * tabla 1:1 propia (por ahora solo [StrokeDataEntity]).
 *
 * La caja (left/top/right/bottom, en coordenadas de la hoja) permite saber qué está a la vista
 * o qué toca el borrador sin decodificar el contenido.
 */
@Entity(
    tableName = "element",
    foreignKeys = [
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("pageId", "zIndex"), Index(value = ["uid"], unique = true)],
)
data class ElementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pageId: Long,
    val type: ElementType,
    val zIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val createdAt: Long,
    /** Id global para sincronizar (Etapa 15). */
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
    /** Etapa 29a: su capa (id de [LayerEntity]); null = la capa "Principal" de su hoja. */
    @ColumnInfo(defaultValue = "NULL") val layerId: Long? = null,
    /** Etapa 30b: grabación (uid) durante la que se hizo el trazo, y en qué momento (ms). */
    @ColumnInfo(defaultValue = "NULL") val audioUid: String? = null,
    @ColumnInfo(defaultValue = "NULL") val audioMs: Long? = null,
)

/**
 * Capa de una hoja (Etapa 29a). Se dibujan de menor a mayor [sortOrder]. La "Principal" (la de lo
 * que había antes y la que tiene toda hoja) puede no tener fila hasta que se cambia; su uid se
 * calcula a partir del de la hoja ([principalUid]) para que todos los dispositivos usen el mismo.
 */
@Entity(
    tableName = "layer",
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"], childColumns = ["pageId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("pageId"), Index(value = ["uid"], unique = true)],
)
data class LayerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pageId: Long,
    val name: String,
    val sortOrder: Int,
    val visible: Boolean,
    val locked: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
) {
    companion object {
        const val PRINCIPAL_NAME = "Principal"

        /** Uid de la capa Principal de la hoja [pageUid]: el mismo en todos los dispositivos. */
        fun principalUid(pageUid: String): String =
            java.util.UUID.nameUUIDFromBytes("gabnote-capa-principal:$pageUid".toByteArray()).toString()
    }
}

/**
 * Grabación de audio de un cuaderno (Etapa 30a). [file] es el nombre del .m4a (AAC) en
 * filesDir/recordings y en la nube (tipo "recordings"). No se edita: se crea y se borra.
 */
@Entity(
    tableName = "recording",
    foreignKeys = [
        ForeignKey(entity = NotebookEntity::class, parentColumns = ["id"], childColumns = ["notebookId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("notebookId"), Index(value = ["uid"], unique = true)],
)
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notebookId: Long,
    val file: String,
    val durationMs: Long,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

/**
 * Detalle de un trazo. [inputs] es el StrokeInputBatch de androidx.ink codificado con
 * ink-storage (proto binario comprimido con gzip). El pincel se guarda en campos propios.
 */
@Entity(
    tableName = "stroke_data",
    foreignKeys = [
        ForeignKey(
            entity = ElementEntity::class,
            parentColumns = ["id"],
            childColumns = ["elementId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
class StrokeDataEntity(
    @PrimaryKey val elementId: Long,
    val brushFamily: String,
    val colorArgb: Int,
    val size: Float,
    val epsilon: Float,
    val inputs: ByteArray,
)

/**
 * Detalle de una foto o sticker. [file] es el nombre de la copia comprimida guardada dentro de la
 * app (carpeta media). Posición, tamaño y giro en unidades de la hoja; el recorte en fracciones.
 */
@Entity(
    tableName = "image_data",
    foreignKeys = [
        ForeignKey(
            entity = ElementEntity::class,
            parentColumns = ["id"],
            childColumns = ["elementId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ImageDataEntity(
    @PrimaryKey val elementId: Long,
    val file: String,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
    val rotation: Float,
    val cropLeft: Float,
    val cropTop: Float,
    val cropRight: Float,
    val cropBottom: Float,
)

/** Detalle de una cinta: franja recta entre dos puntos, con ancho y diseño. */
@Entity(
    tableName = "tape_data",
    foreignKeys = [
        ForeignKey(
            entity = ElementEntity::class,
            parentColumns = ["id"],
            childColumns = ["elementId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TapeDataEntity(
    @PrimaryKey val elementId: Long,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val width: Float,
    val design: Int,
)

/** Etiqueta: una zona de una hoja con nombre, para volver a ella desde el panel del cuaderno. */
@Entity(
    tableName = "tag",
    foreignKeys = [
        ForeignKey(
            entity = NotebookEntity::class,
            parentColumns = ["id"],
            childColumns = ["notebookId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("notebookId"), Index("pageId"), Index(value = ["uid"], unique = true)],
)
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notebookId: Long,
    val pageId: Long,
    val name: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** Miniatura de la zona (carpeta tags), o null si no se pudo guardar. */
    val thumbFile: String?,
    val createdAt: Long,
    /** Id global para sincronizar (Etapa 15). */
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

/** Adónde lleva un enlace (Etapa 28). */
enum class LinkType { PAGE, NOTEBOOK, URL }

/**
 * Enlace (Etapa 28): una zona de una hoja ([left]..[bottom], en unidades de la hoja) que lleva a
 * otra hoja, a otro cuaderno o a una página web. [target] es el uid de la hoja o del cuaderno, o
 * la dirección web. Se puede editar (gana el cambio más reciente).
 */
@Entity(
    tableName = "link",
    foreignKeys = [
        ForeignKey(entity = PageEntity::class, parentColumns = ["id"], childColumns = ["pageId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("pageId"), Index(value = ["uid"], unique = true)],
)
data class LinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pageId: Long,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val type: LinkType,
    val target: String,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val uid: String = newUid(),
)

/**
 * Detalle de un texto: una línea embellecida con fuente manuscrita ([boxWidth] = 0) o, desde la
 * Etapa 22, un cuadro de texto escrito con teclado ([boxWidth] > 0: ancho del cuadro, en el que
 * el texto se parte en líneas). [width]/[height] son siempre la caja medida.
 */
@Entity(
    tableName = "text_data",
    foreignKeys = [
        ForeignKey(
            entity = ElementEntity::class,
            parentColumns = ["id"],
            childColumns = ["elementId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TextDataEntity(
    @PrimaryKey val elementId: Long,
    val text: String,
    /** Índice de la fuente en TextFonts (0 = Caveat, 1 = Patrick Hand, 2 = la del sistema). */
    val font: Int,
    val colorArgb: Int,
    val centerX: Float,
    val centerY: Float,
    val size: Float,
    val rotation: Float,
    val width: Float,
    val height: Float,
    /** Etapa 22: ancho del cuadro de texto; 0 en los textos embellecidos de antes. */
    @ColumnInfo(defaultValue = "0") val boxWidth: Float = 0f,
    /** Etapa 22: negrita. */
    @ColumnInfo(defaultValue = "0") val bold: Boolean = false,
)

// ---- Sincronización (Etapa 15) -----------------------------------------------------------------

/** Qué tipo de fila nombra un uid en el outbox y en las lápidas. */
enum class SyncKind { NOTEBOOK, PAGE, ELEMENT, TAG, FOLDER, TEMPLATE, LINK, LAYER, RECORDING }

enum class SyncOp { UPSERT, DELETE }

/**
 * Cambio local pendiente de subir. Solo guarda qué fila cambió; el contenido se lee de la base
 * al subir. Una fila por (kind, uid): un cambio nuevo reemplaza al anterior (un borrado gana).
 */
@Entity(
    tableName = "sync_outbox",
    indices = [Index(value = ["kind", "uid"], unique = true)],
)
data class SyncOutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: SyncKind,
    val uid: String,
    val op: SyncOp,
    val createdAt: Long,
)

/**
 * Archivo pendiente de subir (Etapa 17): foto o sticker (MEDIA), miniatura de etiqueta (TAGS) o
 * PDF. Se anota en la misma transacción que la fila que lo usa; sale al confirmarse la subida.
 */
@Entity(tableName = "file_outbox", primaryKeys = ["kind", "name"])
data class FileOutboxEntity(
    val kind: com.gabi.gabnote.sync.FileKind,
    val name: String,
    val createdAt: Long,
)

/**
 * Lo bajado de la nube que todavía no se aplicó (Etapa 18): por ejemplo, una hoja que llegó
 * antes que su cuaderno. Se guarda en la misma transacción que el cursor, así nada se pierde.
 * [kind]: NOTEBOOK, PAGE, ELEMENT, TAG o DELETE; [body]: la fila de la nube en JSON.
 */
@Entity(tableName = "sync_inbox")
data class SyncInboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val body: String,
)

/** Valores de la sincronización que deben cambiar junto con los datos (el cursor de bajada). */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val key: String,
    val value: String,
)

/** Lápida: algo que se borró (en este dispositivo o, desde la Etapa 18, en otro). Borrar un cuaderno basta para todo su contenido. */
@Entity(tableName = "tombstone")
data class TombstoneEntity(
    @PrimaryKey val uid: String,
    val kind: SyncKind,
    val deletedAt: Long,
)

/**
 * Lo escrito a mano en una hoja, ya reconocido (Etapa 25b), para buscar. Tabla FTS4: el rowid
 * es el id de la hoja. unicode61 ignora tildes y mayúsculas. [updatedAt] es el de la hoja cuando
 * se leyó: si la hoja cambió, se vuelve a leer. [segments] (JSON, no se busca en él) guarda cada
 * línea reconocida con su caja en la hoja, para marcar dónde está la palabra.
 */
@androidx.room.Fts4(
    tokenizer = androidx.room.FtsOptions.TOKENIZER_UNICODE61,
    notIndexed = ["updatedAt", "segments"],
)
@Entity(tableName = "page_text")
data class PageTextEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val pageId: Long,
    val text: String,
    val updatedAt: Long,
    val segments: String,
)
