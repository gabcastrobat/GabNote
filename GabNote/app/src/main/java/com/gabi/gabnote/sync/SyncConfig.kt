package com.gabi.gabnote.sync

import com.gabi.gabnote.BuildConfig

/** Direcciones del proyecto Neon (de local.properties, vía BuildConfig). */
object SyncConfig {
    val authUrl: String = BuildConfig.NEON_AUTH_URL.trimEnd('/')
    val dataApiUrl: String = BuildConfig.NEON_DATA_API_URL.trimEnd('/')
    val filesUrl: String = BuildConfig.NEON_FILES_URL.trimEnd('/')

    /** Sin direcciones la app solo funciona en modo local. */
    val enabled: Boolean get() = authUrl.isNotEmpty() && dataApiUrl.isNotEmpty() && filesUrl.isNotEmpty()

    /** Filas por lote al subir, y tope aproximado de bytes (los trazos pesan). */
    const val BATCH_ROWS = 200
    const val BATCH_BYTES = 512 * 1024
}
