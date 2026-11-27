package com.gabi.gabnote.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Cuaderno. */
@Entity(tableName = "notebook")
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
    indices = [Index("notebookId", "position")],
)
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notebookId: Long,
    /** Orden dentro del cuaderno, desde 0. */
    val position: Int,
    val widthPt: Float,
    val heightPt: Float,
    /** Se usa cuando lleguen las plantillas; por ahora null. */
    val templateId: String?,
    val updatedAt: Long,
    /** Página del PDF del cuaderno que va de fondo (desde 0); null en las hojas normales. */
    @ColumnInfo(defaultValue = "NULL") val pdfPage: Int? = null,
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
    indices = [Index("pageId", "zIndex")],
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
    indices = [Index("notebookId"), Index("pageId")],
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
)

/** Detalle de un texto embellecido: una línea con fuente manuscrita. */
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
    /** Índice de la fuente en TextFonts (0 = Caveat, 1 = Patrick Hand). */
    val font: Int,
    val colorArgb: Int,
    val centerX: Float,
    val centerY: Float,
    val size: Float,
    val rotation: Float,
    val width: Float,
    val height: Float,
)
