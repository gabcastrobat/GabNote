package com.gabi.gabnote.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Lo que se guarda de la sesión. [cookie] es "nombre=valor" de la cookie de Neon Auth. */
@Serializable
data class StoredSession(val cookie: String, val userId: String, val email: String)

/**
 * Guarda la sesión cifrada. EncryptedSharedPreferences está deprecado desde 2025; Android
 * recomienda usar el Keystore directamente: una llave AES-256 que nunca sale del Keystore
 * (en hardware si la tablet lo tiene) cifra la sesión con AES-GCM. El archivo va en
 * noBackupFilesDir: no entra en las copias de seguridad de Android.
 */
class SessionStore(context: Context) {

    private val file = AtomicFile(File(context.noBackupFilesDir, "session.bin"))
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun load(): StoredSession? = runCatching {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        val iv = bytes.copyOfRange(0, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        }
        json.decodeFromString<StoredSession>(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString())
    }.getOrNull() // Llave perdida o archivo dañado: como si no hubiera sesión.

    @Synchronized
    fun save(session: StoredSession) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(json.encodeToString(StoredSession.serializer(), session).encodeToByteArray())
        val out = file.startWrite()
        try {
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "gabnote_session"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
