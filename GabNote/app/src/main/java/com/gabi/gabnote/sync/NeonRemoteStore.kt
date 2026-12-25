package com.gabi.gabnote.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import java.io.File
import java.io.IOException

/**
 * La nube de Neon:
 * - push → POST {Data API}/rpc/sync_push (un lote por petición, para cuidar la cuota gratis).
 * - archivos → la Function "files" firma una URL por archivo y el binario viaja directo al
 *   almacenamiento (nunca dentro de JSON). Las llaves de S3 no están en la app.
 */
class NeonRemoteStore(
    private val auth: NeonAuth,
    private val http: HttpClient,
    private val dataApiUrl: String = SyncConfig.dataApiUrl,
    private val filesUrl: String = SyncConfig.filesUrl,
) : RemoteStore {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = true }

    override suspend fun push(batch: PushBatch): PushResult {
        val body = buildJsonObject { put("changes", json.encodeToJsonElement(PushBatch.serializer(), batch)) }.toString()
        val response = authorized { token ->
            http.post("$dataApiUrl/rpc/sync_push") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        return json.decodeFromString(PushResult.serializer(), response.bodyAsText())
    }

    override suspend fun pullSince(cursor: SyncCursor, limit: Int): PullPage {
        val body = buildJsonObject {
            put("cursor_xid", cursor.xid)
            put("cursor_seq", cursor.seq)
            put("lim", limit)
        }.toString()
        val response = authorized { token ->
            http.post("$dataApiUrl/rpc/sync_pull") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        val page = json.decodeFromString(PullResponse.serializer(), response.bodyAsText())
        return PullPage(page.items, SyncCursor(page.cursorXid, page.cursorSeq), page.hasMore)
    }

    override suspend fun pageTextState(): Map<String, Long> {
        val response = authorized { token ->
            http.post("$dataApiUrl/rpc/page_text_state") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
        }
        return json.decodeFromString(PAGE_TEXT_STATE, response.bodyAsText())
    }

    override suspend fun pushPageText(rows: List<PageTextDto>): Int {
        val body = buildJsonObject {
            put("rows", json.encodeToJsonElement(ListSerializer(PageTextDto.serializer()), rows))
        }.toString()
        val response = authorized { token ->
            http.post("$dataApiUrl/rpc/page_text_push") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        return json.decodeFromString(PageTextPushResponse.serializer(), response.bodyAsText()).written
    }

    @Serializable
    private class PageTextPushResponse(val written: Int = 0, val removed: Int = 0)

    @Serializable
    private class PullResponse(
        val items: List<RemoteItem> = emptyList(),
        @kotlinx.serialization.SerialName("cursor_xid") val cursorXid: String = "0",
        @kotlinx.serialization.SerialName("cursor_seq") val cursorSeq: Long = 0,
        @kotlinx.serialization.SerialName("has_more") val hasMore: Boolean = false,
    )

    override suspend fun uploadFile(kind: FileKind, name: String, file: File): Boolean {
        val signed = sign("put", kind, name)
        if (signed.exists == true) return false
        val url = signed.url ?: throw RemoteException.Server(500, signed.error ?: "sin URL de subida")
        val type = ContentType.parse(signed.headers?.get("content-type") ?: "application/octet-stream")
        val response = network {
            http.put(url) {
                // Etapa 30a: una grabación larga tarda más que el tope general; lo que corta una
                // transferencia trabada es el tope sin datos (socketTimeout).
                timeout { requestTimeoutMillis = FILE_TIMEOUT_MS }
                setBody(FileContent(file, type))
            }
        }
        check(response)
        return true
    }

    override suspend fun downloadFile(kind: FileKind, name: String, target: File): Boolean {
        val signed = sign("get", kind, name)
        if (signed.status == 404) return false
        val url = signed.url ?: throw RemoteException.Server(signed.status ?: 500, signed.error ?: "sin URL de bajada")
        // Primero a un temporal: un archivo a medias nunca queda con su nombre final.
        val temp = File(target.parentFile, ".bajando-${target.name}")
        try {
            network {
                http.prepareGet(url) { timeout { requestTimeoutMillis = FILE_TIMEOUT_MS } }.execute { response ->
                    check(response)
                    val channel = response.bodyAsChannel()
                    val buffer = ByteArray(64 * 1024)
                    temp.outputStream().use { out ->
                        while (true) {
                            val n = channel.readAvailable(buffer, 0, buffer.size)
                            if (n < 0) break
                            if (n > 0) out.write(buffer, 0, n)
                        }
                    }
                }
            }
            if (!temp.renameTo(target)) throw IOException("No se pudo guardar $name")
        } finally {
            temp.delete()
        }
        return true
    }

    override suspend fun fileExists(kind: FileKind, name: String): Boolean = sign("head", kind, name).exists == true

    // ---- Detalles ---------------------------------------------------------------------------

    @Serializable
    private class SignResponse(val results: List<Signed> = emptyList())

    @Serializable
    private class Signed(
        val url: String? = null,
        val exists: Boolean? = null,
        val headers: Map<String, String>? = null,
        val error: String? = null,
        val status: Int? = null,
    )

    private suspend fun sign(op: String, kind: FileKind, name: String): Signed {
        val body = buildJsonObject {
            putJsonArray("items") {
                addJsonObject {
                    put("op", op)
                    put("kind", kind.wire)
                    put("name", name)
                }
            }
        }.toString()
        val response = authorized { token ->
            http.post("$filesUrl/sign") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        val signed = json.decodeFromString(SignResponse.serializer(), response.bodyAsText()).results.firstOrNull()
            ?: throw RemoteException.Server(500, "respuesta vacía al firmar")
        if (signed.status == 400) throw RemoteException.Server(400, signed.error ?: "nombre no válido")
        return signed
    }

    /** Llama con el JWT; si la nube lo rechaza (vencido), pide otro y reintenta una vez. */
    private suspend fun authorized(call: suspend (String) -> HttpResponse): HttpResponse {
        var response = network { call(auth.token()) }
        if (response.status == HttpStatusCode.Unauthorized) {
            auth.invalidateToken()
            response = network { call(auth.token()) }
            if (response.status == HttpStatusCode.Unauthorized) throw RemoteException.SignedOut()
        }
        check(response)
        return response
    }

    private suspend fun check(response: HttpResponse) {
        if (!response.status.isSuccess()) {
            throw RemoteException.Server(response.status.value, response.bodyAsText().take(300))
        }
    }

    private suspend fun <T> network(block: suspend () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw RemoteException.Network(e)
    }

    /** El archivo se manda por bloques, sin cargarlo entero en memoria. */
    private class FileContent(private val file: File, override val contentType: ContentType) :
        OutgoingContent.WriteChannelContent() {
        override val contentLength: Long get() = file.length()
        override suspend fun writeTo(channel: ByteWriteChannel) {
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

    companion object {
        /** Tope total de una subida o bajada de archivo (30 min). */
        const val FILE_TIMEOUT_MS = 30L * 60 * 1000

        /** Un cliente para toda la app (Auth, Data API, Function y archivos). */
        fun httpClient(): HttpClient = HttpClient(OkHttp) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 120_000
                socketTimeoutMillis = 60_000
            }
        }
    }
}

/** Respuesta de page_text_state: {uid de hoja → updatedAt}. */
private val PAGE_TEXT_STATE = MapSerializer(String.serializer(), Long.serializer())
