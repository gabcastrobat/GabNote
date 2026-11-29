package com.gabi.gabnote.sync

import android.util.Base64
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URI

/**
 * Neon Auth (Managed Better Auth) desde la app, sin el SDK de JavaScript:
 * - Iniciar sesión (o crear la cuenta) devuelve una cookie de sesión de 7 días, que Neon renueva
 *   con el uso. Es lo único que se guarda (cifrado, en [SessionStore]).
 * - Para hablar con la Data API y la Function hace falta un JWT de 15 min: se pide a
 *   GET /get-session con la cookie y llega en la cabecera set-auth-jwt. Se guarda en memoria.
 * - Neon Auth exige la cabecera Origin; la app manda el origen del propio servidor de Auth.
 */
class NeonAuth(
    private val http: HttpClient,
    private val store: SessionStore,
    private val baseUrl: String = SyncConfig.authUrl,
) {
    private val origin = URI(baseUrl).let { "${it.scheme}://${it.host}" }
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    private var jwt: String? = null
    private var jwtExpiresAt = 0L

    private val _session = MutableStateFlow(store.load())

    /** La sesión actual, o null si la app está en modo local. */
    val session: StateFlow<StoredSession?> = _session.asStateFlow()

    /** Resultado de iniciar sesión o crear la cuenta. */
    sealed interface SignInResult {
        data object Ok : SignInResult
        class Failed(val message: String) : SignInResult
    }

    suspend fun signIn(email: String, password: String): SignInResult =
        authenticate("sign-in/email", buildJsonObject {
            put("email", email.trim())
            put("password", password)
        })

    suspend fun signUp(email: String, password: String): SignInResult =
        authenticate("sign-up/email", buildJsonObject {
            put("email", email.trim())
            put("password", password)
            put("name", email.trim().substringBefore('@'))
        })

    fun signOut() {
        store.clear()
        jwt = null
        jwtExpiresAt = 0
        _session.value = null
    }

    /** JWT vigente (con al menos un minuto de margen); pide uno nuevo si hace falta. */
    suspend fun token(): String = mutex.withLock {
        val now = System.currentTimeMillis()
        jwt?.takeIf { now < jwtExpiresAt - 60_000 }?.let { return it }
        val session = _session.value ?: throw RemoteException.SignedOut()
        val response = try {
            http.get("$baseUrl/get-session") { header(HttpHeaders.Cookie, session.cookie) }
        } catch (e: IOException) {
            throw RemoteException.Network(e)
        }
        if (response.status.value >= 500 || response.status.value == 429) {
            throw RemoteException.Server(response.status.value, "get-session")
        }
        val token = response.headers["set-auth-jwt"]
        if (!response.status.isSuccess() || token.isNullOrBlank()) {
            // La sesión venció o se cerró en el servidor: la app sigue en modo local.
            signOut()
            throw RemoteException.SignedOut()
        }
        // Neon puede renovar la cookie: se guarda la nueva.
        sessionCookie(response)?.let { fresh ->
            if (fresh != session.cookie) session.copy(cookie = fresh).also { store.save(it); _session.value = it }
        }
        jwt = token
        jwtExpiresAt = expiryOf(token) ?: (now + 10 * 60_000)
        token
    }

    /** El JWT fue rechazado (401): el siguiente [token] pide uno nuevo. */
    fun invalidateToken() {
        jwt = null
        jwtExpiresAt = 0
    }

    private suspend fun authenticate(path: String, body: JsonObject): SignInResult {
        val response = try {
            http.post("$baseUrl/$path") {
                header(HttpHeaders.Origin, origin)
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        } catch (e: IOException) {
            return SignInResult.Failed("No hay conexión. Revisa el WiFi y vuelve a intentar.")
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) return SignInResult.Failed(errorMessage(text))
        val cookie = sessionCookie(response) ?: return SignInResult.Failed("Neon no devolvió la sesión.")
        val user = runCatching { json.parseToJsonElement(text).jsonObject["user"]!!.jsonObject }.getOrNull()
            ?: return SignInResult.Failed("Respuesta inesperada de Neon.")
        val session = StoredSession(
            cookie = cookie,
            userId = user["id"]!!.jsonPrimitive.content,
            email = user["email"]?.jsonPrimitive?.content ?: "",
        )
        store.save(session)
        mutex.withLock {
            jwt = null
            jwtExpiresAt = 0
            _session.value = session
        }
        return SignInResult.Ok
    }

    private fun errorMessage(body: String): String {
        val code = runCatching { json.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.content }.getOrNull()
        return when (code) {
            "INVALID_EMAIL_OR_PASSWORD" -> "Correo o contraseña incorrectos."
            "USER_ALREADY_EXISTS", "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL" -> "Ya existe una cuenta con ese correo. Inicia sesión."
            "PASSWORD_TOO_SHORT" -> "La contraseña es muy corta (mínimo 8 caracteres)."
            "PASSWORD_TOO_LONG" -> "La contraseña es muy larga."
            "INVALID_EMAIL" -> "Ese correo no es válido."
            "EMAIL_PASSWORD_SIGN_UP_DISABLED", "EMAIL_SIGN_UP_DISABLED", "SIGN_UP_DISABLED" ->
                "Ya no se pueden crear cuentas nuevas. Usa \"Ya tengo cuenta: entrar\"."
            else -> "No se pudo entrar (${code ?: "error desconocido"})."
        }
    }

    /** "nombre=valor" de la cookie de sesión en Set-Cookie, o null. */
    private fun sessionCookie(response: HttpResponse): String? =
        response.headers.getAll(HttpHeaders.SetCookie).orEmpty()
            .map { it.substringBefore(';').trim() }
            .firstOrNull { it.substringBefore('=').endsWith("session_token") && it.substringAfter('=').isNotEmpty() }

    /** Vencimiento (ms) leído del JWT, sin verificarlo: lo verifica Neon. */
    private fun expiryOf(token: String): Long? = runCatching {
        val payload = token.split('.')[1]
        val bytes = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        json.parseToJsonElement(bytes.decodeToString()).jsonObject["exp"]!!.jsonPrimitive.long * 1000
    }.getOrNull()
}
