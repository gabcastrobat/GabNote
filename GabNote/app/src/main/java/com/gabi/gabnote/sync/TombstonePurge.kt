package com.gabi.gabnote.sync

import android.util.Log
import com.gabi.gabnote.data.dao.SyncDao

/**
 * Etapa 44 (paso 1): la tabla tombstone nunca se limpiaba. Cada mover, deshacer o rehacer deja una
 * lápida por elemento (NoteRepository.persist le da un uid nuevo), así que crece sin parar.
 *
 * Después de una sincronización exitosa, como mucho una vez al día, se quitan las lápidas de más de
 * [KEEP_MS] cuyo borrado ya subió a la nube (reglas en [SyncDao.purgeTombstones]). Antes de quitar
 * nada se anota en el log cuántas hay y cuántas se pueden quitar (etiqueta GabNoteSync).
 */
class TombstonePurge(private val dao: SyncDao, private val prefs: SyncPrefs) {

    companion object {
        /** Lápidas más nuevas que esto se quedan siempre (unos 60 días). */
        const val KEEP_MS = 60L * 24 * 60 * 60 * 1000

        /** Como mucho una limpieza por día. */
        const val EVERY_MS = 24L * 60 * 60 * 1000

        /** ¿Toca limpiar en [now], si la última fue en [last]? (un reloj que saltó atrás también cuenta) */
        fun due(now: Long, last: Long): Boolean = now - last >= EVERY_MS || now < last

        /** Lo borrado antes de esto se puede quitar. */
        fun cutoff(now: Long): Long = now - KEEP_MS
    }

    /** Devuelve cuántas quitó (0 si todavía no tocaba). */
    suspend fun runIfDue(now: Long = System.currentTimeMillis()): Int {
        if (!due(now, prefs.lastTombstonePurge)) return 0
        val before = cutoff(now)
        val total = dao.tombstoneCount()
        val purgeable = dao.purgeableTombstones(before)
        Log.i(SyncManager.TAG, "Lápidas: $total en total, $purgeable con más de 60 días y ya subidas")
        val removed = if (purgeable > 0) dao.purgeTombstones(before) else 0
        if (removed > 0) Log.i(SyncManager.TAG, "Lápidas quitadas: $removed (quedan ${total - removed})")
        prefs.lastTombstonePurge = now
        return removed
    }
}
