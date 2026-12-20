package com.gabi.gabnote.sync

import com.gabi.gabnote.data.dao.PageTextCloudRow
import com.gabi.gabnote.data.db.GabNoteDatabase

/**
 * Etapa 39: sube a la nube el texto que el índice de la Etapa 25b ya leyó de cada hoja (letra a
 * mano + cuadros de texto), para que SyntaxStudy arme sesiones de estudio con los cuadernos.
 *
 * - Solo sube; nunca baja ni toca la base local (cada tablet sigue leyendo sus propias hojas).
 * - No guarda nada nuevo en Room: pregunta a la nube qué tiene ({hoja → updatedAt}) y sube lo
 *   que no coincide.
 * - Es barato: solo corre si el índice leyó algo nuevo o, como mucho, cada [CHECK_EVERY_MS].
 */
class PageTextUpload(
    private val db: GabNoteDatabase,
    private val remote: RemoteStore,
    private val prefs: SyncPrefs,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** Devuelve cuántos textos se guardaron en la nube. Lanza [RemoteException] si falla. */
    suspend fun run(force: Boolean = false): Int {
        val now = clock()
        if (!force && !prefs.pageTextDirty && now - prefs.pageTextLastCheck < CHECK_EVERY_MS) return 0
        val local = db.pageTextDao().cloudRows()
        val pending = changed(local, remote.pageTextState())
        var written = 0
        for (batch in batches(pending)) written += remote.pushPageText(batch)
        prefs.pageTextDirty = false
        prefs.pageTextLastCheck = now
        return written
    }

    /** Tras una falla: no se vuelve a intentar hasta la próxima revisión de rutina. */
    fun backOff() {
        prefs.pageTextDirty = false
        prefs.pageTextLastCheck = clock()
    }

    companion object {
        /** Revisión de rutina aunque el índice no avise (p. ej. hojas que llegaron a la nube después). */
        const val CHECK_EVERY_MS = 30 * 60_000L

        const val BATCH_ROWS = 100
        const val BATCH_CHARS = 256 * 1024

        /** Lo que la nube no tiene o tiene con otro updatedAt. */
        fun changed(local: List<PageTextCloudRow>, cloud: Map<String, Long>): List<PageTextDto> =
            local.filter { cloud[it.pageUid.lowercase()] != it.updatedAt }
                .map { PageTextDto(it.pageUid, it.notebookUid, it.text, it.updatedAt) }

        /** Lotes de como mucho [maxRows] filas y ~[maxChars] caracteres (una hoja larga va sola). */
        fun batches(
            rows: List<PageTextDto>,
            maxRows: Int = BATCH_ROWS,
            maxChars: Int = BATCH_CHARS,
        ): List<List<PageTextDto>> {
            val out = ArrayList<List<PageTextDto>>()
            var current = ArrayList<PageTextDto>()
            var chars = 0
            for (row in rows) {
                val size = row.text.length + 128
                if (current.isNotEmpty() && (current.size >= maxRows || chars + size > maxChars)) {
                    out += current
                    current = ArrayList()
                    chars = 0
                }
                current += row
                chars += size
            }
            if (current.isNotEmpty()) out += current
            return out
        }
    }
}
