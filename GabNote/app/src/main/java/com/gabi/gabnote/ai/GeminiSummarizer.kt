package com.gabi.gabnote.ai

import android.content.Context
import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.IOException

/**
 * Etapa 33: resumen de una grabación con la API de Gemini (opción A, elegida por Gabi).
 *
 * 1. Sube el .m4a con la Files API (subida "resumable" en dos pasos; aguanta grabaciones de 2 h,
 *    que pasan del límite de 20 MB de una petición normal).
 * 2. Espera a que el archivo quede ACTIVE.
 * 3. Pide el resumen con generateContent (el archivo + las instrucciones).
 * 4. Borra el archivo de Google (de todos modos Google lo borra a las 48 h).
 *
 * La clave la pone Gabi en Ajustes ([AiSettings]); nunca va en el código ni en el repo.
 */
class GeminiSummarizer(private val client: HttpClient = sharedClient) {

    /** Error para mostrar tal cual. */
    class Failure(message: String) : Exception(message)

    /** Devuelve el resumen. [onStage] dice en qué paso va ("Subiendo…", "Resumiendo…"). */
    suspend fun summarize(apiKey: String, audio: File, onStage: (String) -> Unit): String {
        onStage("Subiendo el audio…")
        val uploaded = upload(apiKey, audio)
        try {
            onStage("Preparando el audio…")
            waitUntilActive(apiKey, uploaded.name)
            onStage("Resumiendo…")
            return generate(apiKey, uploaded.uri)
        } finally {
            withContext(NonCancellable) {
                runCatching { network { client.delete("$BASE/v1beta/${uploaded.name}") { header(KEY_HEADER, apiKey) } } }
                    .onFailure { Log.i(TAG, "No se pudo borrar ${uploaded.name}: ${it.message}") }
            }
        }
    }

    private class Uploaded(val name: String, val uri: String, val state: String)

    private suspend fun upload(apiKey: String, audio: File): Uploaded {
        val start = network {
            client.post("$BASE/upload/v1beta/files") {
                header(KEY_HEADER, apiKey)
                header("X-Goog-Upload-Protocol", "resumable")
                header("X-Goog-Upload-Command", "start")
                header("X-Goog-Upload-Header-Content-Length", audio.length().toString())
                header("X-Goog-Upload-Header-Content-Type", MIME)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { putJsonObject("file") { put("display_name", "GabNote ${audio.nameWithoutExtension.take(8)}") } }.toString())
            }
        }
        check(start)
        val uploadUrl = start.headers["x-goog-upload-url"]
            ?: throw Failure("Gemini no devolvió dónde subir el audio. Prueba otra vez.")
        val done = network {
            client.post(uploadUrl) {
                timeout { requestTimeoutMillis = UPLOAD_TIMEOUT_MS }
                header("X-Goog-Upload-Offset", "0")
                header("X-Goog-Upload-Command", "upload, finalize")
                setBody(FileContent(audio))
            }
        }
        check(done)
        val file = json.parseToJsonElement(done.bodyAsText()).jsonObject["file"]?.jsonObject
            ?: throw Failure("Gemini no aceptó el audio. Prueba otra vez.")
        return file.toUploaded()
    }

    private fun JsonObject.toUploaded() = Uploaded(
        name = this["name"]?.jsonPrimitive?.content ?: throw Failure("Gemini no aceptó el audio."),
        uri = this["uri"]?.jsonPrimitive?.content ?: throw Failure("Gemini no aceptó el audio."),
        state = this["state"]?.jsonPrimitive?.content.orEmpty(),
    )

    /** El archivo se puede usar cuando queda ACTIVE (mientras está PROCESSING, todavía no). */
    private suspend fun waitUntilActive(apiKey: String, name: String) {
        val deadline = System.currentTimeMillis() + ACTIVE_WAIT_MS
        while (true) {
            val response = network { client.get("$BASE/v1beta/$name") { header(KEY_HEADER, apiKey) } }
            check(response)
            val state = json.parseToJsonElement(response.bodyAsText()).jsonObject.toUploaded().state
            when (state) {
                "ACTIVE", "", "STATE_UNSPECIFIED" -> return
                "FAILED" -> throw Failure("Gemini no pudo procesar el audio.")
            }
            if (System.currentTimeMillis() > deadline) throw Failure("Gemini tardó demasiado en preparar el audio. Prueba otra vez.")
            delay(2_000)
        }
    }

    private suspend fun generate(apiKey: String, fileUri: String): String {
        val body = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject { putJsonObject("fileData") { put("mimeType", MIME); put("fileUri", fileUri) } }
                        addJsonObject { put("text", PROMPT) }
                    }
                }
            }
        }
        val response = network {
            client.post("$BASE/v1beta/models/$MODEL:generateContent") {
                timeout { requestTimeoutMillis = GENERATE_TIMEOUT_MS }
                header(KEY_HEADER, apiKey)
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        check(response)
        val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
        root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.content?.let {
            throw Failure("Gemini no quiso resumir esta grabación ($it).")
        }
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw Failure("Gemini no devolvió un resumen. Prueba otra vez.")
        val text = candidate["content"]?.jsonObject?.get("parts")?.jsonArray
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
            ?.joinToString("")
            ?.trim()
            .orEmpty()
        if (text.isEmpty()) {
            val reason = candidate["finishReason"]?.jsonPrimitive?.content ?: "sin texto"
            throw Failure("Gemini no devolvió un resumen ($reason).")
        }
        return cleanUp(text)
    }

    private suspend fun check(response: HttpResponse) {
        if (response.status.isSuccess()) return
        val code = response.status.value
        val body = runCatching { response.bodyAsText() }.getOrDefault("")
        Log.w(TAG, "Gemini $code: ${body.take(500)}")
        throw Failure(
            when {
                "API_KEY_INVALID" in body || "API key not valid" in body || code == 401 ->
                    "La clave de Gemini no es válida. Revísala en Ajustes."
                code == 403 -> "La clave de Gemini no tiene permiso para esto. Revísala en Ajustes."
                code == 429 -> "Gemini dice que se pasó el límite (de la cuota gratis o por minuto). Prueba más tarde."
                code == 404 -> "Gemini no encontró el modelo $MODEL. Puede que Google lo haya retirado."
                code in 500..599 -> "Gemini tiene problemas ahora mismo ($code). Prueba más tarde."
                else -> "Gemini respondió con un error ($code)."
            },
        )
    }

    private suspend fun <T> network(block: suspend () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw Failure("Sin conexión con Gemini. Revisa el internet y prueba otra vez.")
    }

    /** El archivo se manda por bloques, sin cargarlo entero en memoria. */
    private class FileContent(private val file: File) : OutgoingContent.WriteChannelContent() {
        override val contentType: ContentType = ContentType.parse(MIME)
        override val contentLength: Long get() = file.length()
        override suspend fun writeTo(channel: ByteWriteChannel) {
            withContext(Dispatchers.IO) {
                val buffer = ByteArray(64 * 1024)
                file.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        channel.writeFully(buffer, 0, n)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "GabNoteAI"
        private const val BASE = "https://generativelanguage.googleapis.com"
        private const val KEY_HEADER = "x-goog-api-key"

        /** Modelo estable más barato que entiende audio (Gemini Flash-Lite). */
        const val MODEL = "gemini-3.5-flash-lite"

        /** Las grabaciones son AAC en contenedor MPEG-4 (.m4a). */
        private const val MIME = "audio/m4a"

        private const val UPLOAD_TIMEOUT_MS = 30L * 60 * 1000
        private const val GENERATE_TIMEOUT_MS = 10L * 60 * 1000
        private const val ACTIVE_WAIT_MS = 3L * 60 * 1000

        private val json = Json { ignoreUnknownKeys = true }

        private val sharedClient: HttpClient by lazy {
            HttpClient(OkHttp) {
                expectSuccess = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000
                    requestTimeoutMillis = 120_000
                    socketTimeoutMillis = 120_000
                }
            }
        }

        private val PROMPT = """
            Esta es una grabación de audio (una clase, una reunión o una nota de voz), casi siempre en español.
            Escribe un resumen en español para pegarlo en un cuaderno. Sin saludo, sin introducción y sin comentarios tuyos.
            Usa texto simple, sin Markdown: nada de #, **, tablas ni enlaces.
            Formato:
            - Primera línea: un título corto.
            - Luego una línea "Puntos clave:" y de 3 a 8 viñetas que empiecen con "• ".
            - Si se mencionan tareas, fechas o pendientes, agrega una línea "Pendientes:" con viñetas "• ". Si no hay, no pongas esa parte.
            Si la grabación está vacía o no se entiende lo que se dice, responde solo: "No se entiende lo que se dice en la grabación."
        """.trimIndent()

        /** Por si el modelo usa Markdown igual: quita **, # y viñetas "* " / "- ". */
        internal fun cleanUp(text: String): String = text.lines().joinToString("\n") { line ->
            var l = line.replace("**", "").trimEnd()
            l = l.replace(Regex("^#{1,6}\\s+"), "")
            l = l.replace(Regex("^(\\s*)[*-]\\s+"), "$1• ")
            l
        }.trim()
    }
}

/** Etapa 33: la clave de Gemini, solo en este dispositivo (no va al backup ni a la nube). */
object AiSettings {
    /** Archivo de ajustes aparte, excluido de la copia de Android (res/xml/data_extraction_rules.xml). */
    private const val PREFS = "gabnote_secret"
    private const val KEY = "gemini_api_key"

    fun apiKey(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.takeIf { it.isNotBlank() }

    fun setApiKey(context: Context, key: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (key.isNullOrBlank()) remove(KEY) else putString(KEY, key.trim())
        }.apply()
    }
}

/**
 * Etapa 33: los resúmenes, un .txt por grabación (nombre = uid de la grabación) en
 * filesDir/summaries. Son de este dispositivo (no se sincronizan) y entran en el backup.
 */
object RecordingSummaries {
    fun dir(context: Context): File = File(context.filesDir, "summaries").apply { mkdirs() }

    private fun file(context: Context, uid: String) = File(dir(context), "$uid.txt")

    fun read(context: Context, uid: String): String? = file(context, uid).takeIf { it.exists() }?.readText()

    fun write(context: Context, uid: String, text: String) {
        val target = file(context, uid)
        val tmp = File(target.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    fun delete(context: Context, uid: String) {
        file(context, uid).delete()
    }
}
