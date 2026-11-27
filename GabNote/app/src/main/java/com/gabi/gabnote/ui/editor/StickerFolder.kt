package com.gabi.gabnote.ui.editor

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** Una imagen de la carpeta de stickers. */
class StickerFile(val uri: Uri, val name: String)

/** Lee las imágenes de la carpeta elegida con el selector de carpetas de Android. */
object StickerFolder {
    fun list(context: Context, tree: Uri): List<StickerFile> = runCatching {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree),
        )
        val out = ArrayList<StickerFile>()
        context.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val mime = c.getString(2) ?: continue
                if (!mime.startsWith("image/")) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                out += StickerFile(uri, c.getString(1) ?: "")
            }
        }
        out.sortedBy { it.name.lowercase() }
    }.getOrDefault(emptyList())
}
