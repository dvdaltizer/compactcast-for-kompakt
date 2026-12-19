package app.clearcast.android.edit

import android.util.Base64
import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * "Sign in with ChatGPT" with plan usage, for local apps
 * (developers.openai.com/siwc/token-sharing-open-source). The login page is
 * shown inside the app; its redirect to 127.0.0.1 is caught before it loads.
 */
object ChatGPT {
    const val AUTHORIZE = "https://auth.openai.com/api/accounts/authorize"
    const val TOKEN = "https://auth.openai.com/api/accounts/oauth/token"
    const val RESOURCE = "https://api.openai.com/v1"
    const val REDIRECT = "http://127.0.0.1:1455/auth/callback"
    private const val SCOPE = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"

    @Serializable
    data class Session(
        val clientId: String,
        val accessToken: String,
        val refreshToken: String,
        val expiresAt: Long,
        val scope: String,
        val email: String? = null,
    )

    data class Model(val slug: String, val name: String)

    /** One login attempt's secrets, kept until the redirect comes back. */
    class Pending(val url: String, val verifier: String, val state: String, val nonce: String, val clientId: String?)

    val session = MutableStateFlow<Session?>(null)

    private const val PLAN_SCOPE = "chatgpt.tokens.use.direct"

    /**
     * Whether [s] may edit on the listener's ChatGPT plan. OpenAI offers plan usage to Go, Plus, Pro and Business
     * plans; without it (a free plan, or the permission not given) the sign-in is kept, but nothing is sent.
     */
    fun planAllowed(s: Session?) = s != null && PLAN_SCOPE in s.scope.split(" ")

    /** Also compared with a failed sign-in's message, made moments before in the same language. */
    val PLAN_NOT_ALLOWED: String get() = Words.of(R.string.work_chatgpt_plan_not_allowed)
    val models = MutableStateFlow<List<Model>>(emptyList())
    private val refreshLock = Mutex()
    private val file get() = File(ClearcastApp.lib.dir, "chatgpt-auth.json")

    /** The sign-in is kept sealed (security check-up 2026-11-12, SEC-1); one saved plain before is sealed when read. */
    fun load() {
        val saved = runCatching { file.readText() }.getOrNull()
        session.value = runCatching { Library.json.decodeFromString<Session>(app.clearcast.android.model.Sealed.open(saved)) }.getOrNull()
        if (session.value != null) app.clearcast.android.model.Sealed.migrate(saved)?.let { runCatching { file.writeText(it) } }
    }

    private fun store(s: Session?) {
        session.value = s
        // Whole or not at all: a half-written sign-in (a full phone during the hourly refresh, after OpenAI had already
        // replaced the refresh token) signed the listener out (review 1.8).
        if (s == null) file.delete() else app.clearcast.android.model.writeWhole(file, app.clearcast.android.model.Sealed.seal(Library.json.encodeToString(s)))
    }

    private fun random(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return b64(b)
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun begin(): Pending {
        val settings = ClearcastApp.settings
        val verifier = random(32)
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = random(16)
        val nonce = random(16)
        val issued = settings.issuedClientId
        val params = mutableListOf(
            "client_id" to (issued ?: "dynamic_agent_client"),
            "ext_agent_host_id" to settings.hostId(),
            "response_type" to "code",
            "redirect_uri" to REDIRECT,
            "scope" to SCOPE,
            "resource" to RESOURCE,
            "state" to state,
            "nonce" to nonce,
            "code_challenge_method" to "S256",
            "code_challenge" to challenge,
        )
        if (issued == null) params += "agent_name_hint" to "CompactCast"
        val url = AUTHORIZE + "?" + params.joinToString("&") { "${it.first}=${enc(it.second)}" }
        return Pending(url, verifier, state, nonce, issued)
    }

    /** Handles the redirect the login page sends to 127.0.0.1. */
    suspend fun finish(p: Pending, callbackUrl: String) = withContext(Dispatchers.IO) {
        val q = android.net.Uri.parse(callbackUrl)
        if (q.getQueryParameter("state") != p.state) throw IOException(Words.of(R.string.work_signin_interrupted))
        q.getQueryParameter("error")?.let {
            throw IOException(if (it == "access_denied") Words.of(R.string.work_signin_cancelled) else Words.of(R.string.work_signin_failed, it))
        }
        val code = q.getQueryParameter("code") ?: throw IOException(Words.of(R.string.work_signin_no_code))
        val clientId = p.clientId ?: (q.getQueryParameter("client_id")?.takeIf { it != "dynamic_agent_client" }
            ?: throw IOException(Words.of(R.string.work_signin_not_registered)))
        ClearcastApp.settings.issuedClientId = clientId
        val json = tokenRequest(mapOf(
            "grant_type" to "authorization_code", "client_id" to clientId, "code" to code,
            "code_verifier" to p.verifier, "redirect_uri" to REDIRECT, "resource" to RESOURCE,
        ))
        val s = makeSession(json, clientId, p.nonce, null)
        store(s)
        if (!planAllowed(s)) throw IOException(PLAN_NOT_ALLOWED)
        loadModels()
    }

    /**
     * Signs out here and in the sign-in page's browser too: its cookies kept the account signed in, so signing in again
     * (say with a paid plan after a free one) went straight back to the old account (review 4.2).
     */
    fun signOut() {
        store(null)
        runCatching {
            android.webkit.CookieManager.getInstance().apply { removeAllCookies(null); flush() }
            android.webkit.WebStorage.getInstance().deleteAllData()
        }
    }

    /** [force]: refresh even if it hasn't expired (it was turned down early: revoked, review 6.4). */
    suspend fun accessToken(force: Boolean = false): String = refreshLock.withLock {
        val s = session.value ?: throw IOException(Words.of(R.string.work_chatgpt_sign_in))
        if (!force && s.expiresAt - System.currentTimeMillis() > 120_000) return@withLock s.accessToken
        val json = try {
            withContext(Dispatchers.IO) {
                tokenRequest(mapOf("grant_type" to "refresh_token", "client_id" to s.clientId,
                    "refresh_token" to s.refreshToken, "resource" to RESOURCE))
            }
        } catch (e: IOException) {
            if (e.message?.contains("invalid_grant") == true || e.message?.contains("refresh_token") == true) {
                store(null)
                throw IOException(Words.of(R.string.work_chatgpt_expired))
            }
            throw e
        }
        val fresh = makeSession(json, s.clientId, null, s)
        store(fresh)
        fresh.accessToken
    }

    suspend fun loadModels() = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("$RESOURCE/models").openConnection() as HttpURLConnection
            // The only request with no time limit: a stalled one held the whole edit queue (review 2.3).
            c.connectTimeout = 20_000
            c.readTimeout = 20_000
            c.setRequestProperty("Authorization", "Bearer ${accessToken()}")
            val body = try {
                if (c.responseCode !in 200..299) return@runCatching
                c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            } finally {
                c.disconnect()
            }
            val list = Json.parseToJsonElement(body).jsonObject["models"]?.jsonArray ?: return@runCatching
            models.value = list.mapNotNull { m ->
                val o = m.jsonObject
                if (o["visibility"]?.jsonPrimitive?.content != "list") return@mapNotNull null
                val slug = o["slug"]?.jsonPrimitive?.content ?: return@mapNotNull null
                Model(slug, o["display_name"]?.jsonPrimitive?.content ?: slug)
            }
        }
    }

    private fun tokenRequest(fields: Map<String, String>): JsonObject {
        val c = URL(TOKEN).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 30_000
        c.readTimeout = 30_000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(fields.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }.toByteArray()) }
        val ok = c.responseCode in 200..299
        val body = (if (ok) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        val json = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrElse { JsonObject(emptyMap()) }
        if (!ok) {
            val err = json["error"]?.jsonPrimitive?.content ?: "http_${c.responseCode}"
            // The code stays in the message: accessToken() looks for "invalid_grant" in it.
            throw IOException(Words.of(R.string.work_signin_error, err, json["error_description"]?.jsonPrimitive?.content ?: "").trim())
        }
        return json
    }

    /** Checks the ID token's claims (it comes straight from the token endpoint over TLS). */
    private fun makeSession(json: JsonObject, clientId: String, nonce: String?, previous: Session?): Session {
        // contentOrNull: a JSON null read with .content is the word "null", which as a refresh token signed the
        // listener out at the next refresh (review 6.4).
        val access = json["access_token"]?.jsonPrimitive?.contentOrNull ?: throw IOException(Words.of(R.string.work_signin_no_access_token))
        val idToken = json["id_token"]?.jsonPrimitive?.contentOrNull
        val claims = idToken?.let { claims(it) }
        if (previous == null) {
            claims ?: throw IOException(Words.of(R.string.work_signin_no_id_token))
            val aud = claims["aud"]
            val audOk = runCatching { aud!!.jsonPrimitive.content == clientId }.getOrDefault(false) ||
                runCatching { aud!!.jsonArray.any { it.jsonPrimitive.content == clientId } }.getOrDefault(false)
            val iss = claims["iss"]?.jsonPrimitive?.content ?: ""
            if (!iss.startsWith("https://auth.openai.com") || !audOk) throw IOException(Words.of(R.string.work_signin_wrong_token))
            if (nonce != null && claims["nonce"]?.jsonPrimitive?.content != nonce) throw IOException(Words.of(R.string.work_signin_check_failed))
        }
        val expiresIn = json["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
        return Session(
            clientId = clientId,
            accessToken = access,
            refreshToken = json["refresh_token"]?.jsonPrimitive?.contentOrNull ?: previous?.refreshToken ?: "",
            expiresAt = System.currentTimeMillis() + expiresIn * 1000,
            scope = json["scope"]?.jsonPrimitive?.contentOrNull ?: previous?.scope ?: SCOPE,
            email = claims?.get("email")?.jsonPrimitive?.contentOrNull ?: previous?.email,
        )
    }

    private fun claims(jwt: String): JsonObject? {
        val parts = jwt.split(".")
        if (parts.size < 2) return null
        return runCatching {
            Json.parseToJsonElement(String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))).jsonObject
        }.getOrNull()
    }
}
