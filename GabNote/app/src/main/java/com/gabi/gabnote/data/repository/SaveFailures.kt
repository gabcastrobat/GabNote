package com.gabi.gabnote.data.repository

/**
 * Etapa 41: qué decir cuando no se pudo guardar un cambio, y cada cuánto decirlo.
 *
 * Antes la cola de escritura de [NoteRepository] solo dejaba el error en el log: si la tablet se
 * quedaba sin espacio, los trazos se veían en pantalla pero no quedaban guardados, sin ningún aviso.
 */
object SaveFailures {

    /** Entre un aviso y el siguiente: si falla cada trazo, no sale un aviso por trazo. */
    const val NOTICE_INTERVAL_MS = 30_000L

    /** ¿El error (o alguna de sus causas) es por falta de espacio? */
    fun isDiskFull(error: Throwable): Boolean {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < 8) {
            if (e.javaClass.name == "android.database.sqlite.SQLiteFullException") return true
            val text = e.message.orEmpty()
            if ("ENOSPC" in text || "No space left" in text || "SQLITE_FULL" in text) return true
            e = e.cause
            depth++
        }
        return false
    }

    /** Texto del aviso para [error]. Corto: los avisos de texto de Android se cortan en dos líneas. */
    fun messageFor(error: Throwable): String =
        if (isDiskFull(error)) {
            "⚠️ No se pudo guardar: la tablet está sin espacio"
        } else {
            "⚠️ No se pudo guardar el último cambio"
        }

    /** Deja pasar un aviso cada [intervalMs] como mucho. */
    class Throttle(private val intervalMs: Long = NOTICE_INTERVAL_MS) {
        private var lastShown = Long.MIN_VALUE / 2

        /** true si toca mostrar un aviso en [now] (reloj en ms); si es así, anota la hora. */
        fun shouldShow(now: Long): Boolean {
            if (now - lastShown < intervalMs) return false
            lastShown = now
            return true
        }
    }
}
