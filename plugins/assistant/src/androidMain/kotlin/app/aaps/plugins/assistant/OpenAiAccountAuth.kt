package app.aaps.plugins.assistant

import android.content.SharedPreferences
import app.aaps.core.interfaces.protection.SecureEncrypt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class OpenAiAccount(val clientId: String, val label: String, val canUsePlan: Boolean, val hasSession: Boolean)

internal class OpenAiAccountAuth(
    private val settings: SharedPreferences,
    private val secureEncrypt: SecureEncrypt
) {
    private val mutex = Mutex()
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    fun accounts(): List<OpenAiAccount> = registrations().map(Registration::account)

    fun activeAccount(): OpenAiAccount? = activeRegistration()?.account()

    suspend fun signIn(clientId: String?, launchBrowser: (String) -> Unit): OpenAiAccount? = mutex.withLock {
        val existing = clientId?.let { id -> registrations().single { it.clientId == id } }
        val state = oauthRandomValue()
        val nonce = oauthRandomValue()
        val verifier = oauthRandomValue()
        val hostId = settings.getString("chatgpt_host_id", null) ?: "urn:uuid:${UUID.randomUUID()}".also {
            check(settings.edit().putString("chatgpt_host_id", it).commit())
        }
        val (redirectUri, callback) = withContext(Dispatchers.IO) {
            OpenAiLoopback().use { listener ->
                val url = "$ISSUER/api/accounts/authorize".toHttpUrl().newBuilder()
                    .addQueryParameter("client_id", existing?.clientId ?: "dynamic_agent_client")
                    .addQueryParameter("ext_agent_host_id", hostId)
                    .addQueryParameter("response_type", "code")
                    .addQueryParameter("redirect_uri", listener.redirectUri)
                    .addQueryParameter("scope", "openid profile email offline_access resource.invoke $PLAN_SCOPE")
                    .addQueryParameter("resource", RESOURCE)
                    .addQueryParameter("state", state)
                    .addQueryParameter("nonce", nonce)
                    .addQueryParameter("code_challenge_method", "S256")
                    .addQueryParameter("code_challenge", oauthChallenge(verifier))
                    .apply {
                        if (existing == null) addQueryParameter("agent_name_hint", "AndroidAPS")
                        else if (!existing.canUsePlan) addQueryParameter("prompt", "consent")
                        existing?.idToken?.let { addQueryParameter("id_token_hint", it) }
                    }.build()
                withContext(Dispatchers.Main) { launchBrowser(url.toString()) }
                listener.redirectUri to withTimeout(3 * 60 * 1000L) { listener.receive(state) }
            }
        }
        val code = callback.code ?: return@withLock null
        val issuedId = existing?.clientId ?: callback.clientId.orEmpty()
        check(issuedId.isNotBlank() && issuedId != "dynamic_agent_client")
        check(callback.clientId == null || callback.clientId == issuedId)
        val token = tokenRequest(
            "grant_type" to "authorization_code", "client_id" to issuedId, "code" to code,
            "code_verifier" to verifier, "redirect_uri" to redirectUri, "resource" to RESOURCE
        )
        val idToken = token.requiredString("id_token")
        val claims = verifyIdentity(idToken, issuedId, nonce)
        val subject = claims.requiredString("sub")
        check(existing == null || existing.subject == subject)
        val registration = Registration(
            clientId = issuedId,
            subject = subject,
            label = (claims.opt("email") as? String)?.takeIf(String::isNotBlank) ?: "ChatGPT",
            idToken = idToken
        ).withTokens(token)
        save(registrations().filterNot { it.clientId == issuedId } + registration, issuedId)
        registration.account()
    }

    suspend fun select(clientId: String) = mutex.withLock {
        val registered = registrations()
        check(registered.any { it.clientId == clientId })
        save(registered, clientId)
    }

    suspend fun signOut(): Boolean = mutex.withLock {
        val registration = activeRegistration() ?: return@withLock true
        val revoked = try {
            registration.refreshToken?.let { credential ->
                val discovery = getJson("$ISSUER/.well-known/openid-configuration")
                check(discovery.requiredString("issuer") == ISSUER)
                val endpoint = discovery.requiredString("revocation_endpoint").toHttpUrl()
                check(endpoint.isHttps && endpoint.host == "auth.openai.com" && endpoint.port == 443)
                execute(
                    Request.Builder().url(endpoint).post(form(
                        "token" to credential, "token_type_hint" to "refresh_token", "client_id" to registration.clientId
                    )).build()
                )
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        val cleared = registration.copy(idToken = null, accessToken = null, refreshToken = null, expirySeconds = 0, scopes = emptySet())
        save(registrations().map { if (it.clientId == cleared.clientId) cleared else it }, cleared.clientId)
        revoked
    }

    suspend fun accessToken(): String = mutex.withLock {
        val existing = activeRegistration() ?: throw MealAnalysisFailure(401)
        if (!existing.canUsePlan) throw MealAnalysisFailure(401)
        if (existing.expirySeconds > epochSeconds() + 60) return@withLock checkNotNull(existing.accessToken)
        val refresh = existing.refreshToken ?: throw MealAnalysisFailure(401)
        val token = tokenRequest(
            "grant_type" to "refresh_token", "client_id" to existing.clientId, "refresh_token" to refresh, "resource" to RESOURCE
        )
        val newIdToken = token.opt("id_token") as? String
        if (newIdToken != null) {
            val claims = verifyIdentity(newIdToken, existing.clientId, null)
            check(claims.requiredString("sub") == existing.subject)
        }
        val registration = existing.copy(idToken = newIdToken ?: existing.idToken).withTokens(token)
        save(registrations().map { if (it.clientId == registration.clientId) registration else it }, registration.clientId)
        if (!registration.canUsePlan) throw MealAnalysisFailure(403)
        checkNotNull(registration.accessToken)
    }

    private fun activeRegistration(): Registration? =
        settings.getString("chatgpt_active_account", null)?.let { id -> registrations().firstOrNull { it.clientId == id } }

    private fun registrations(): List<Registration> {
        val encrypted = settings.getString("chatgpt_registrations", null) ?: return emptyList()
        val plaintext = secureEncrypt.decrypt(encrypted)
        if (plaintext.isBlank()) return emptyList()
        return runCatching {
            val records = JSONArray(plaintext)
            List(records.length()) { Registration.fromJson(records.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun save(registrations: List<Registration>, activeId: String) {
        val records = JSONArray(registrations.map(Registration::toJson))
        val encrypted = secureEncrypt.encrypt(records.toString(), "AapsAiChatGptAccounts")
        check(encrypted.isNotEmpty())
        check(settings.edit().putString("chatgpt_registrations", encrypted).putString("chatgpt_active_account", activeId).commit())
    }

    private suspend fun verifyIdentity(idToken: String, clientId: String, nonce: String?): JSONObject {
        val jwks = getJson("$ISSUER/.well-known/jwks.json").getJSONArray("keys")
        return validateOpenAiIdentity(idToken, jwks, clientId, nonce, epochSeconds())
    }

    private suspend fun tokenRequest(vararg fields: Pair<String, String>): JSONObject =
        JSONObject(execute(Request.Builder().url("$ISSUER/api/accounts/oauth/token").post(form(*fields)).build()))

    private suspend fun getJson(url: String): JSONObject = JSONObject(execute(Request.Builder().url(url).build()))

    private fun form(vararg fields: Pair<String, String>): FormBody = FormBody.Builder().apply {
        fields.forEach { (name, value) -> add(name, value) }
    }.build()

    private suspend fun execute(request: Request): String = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw MealAnalysisFailure(it.code)
                        val source = it.body.source()
                        check(!source.request(256 * 1024L))
                        source.readUtf8()
                    }
                }
                result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
            }
        })
    }

    private data class Registration(
        val clientId: String,
        val subject: String,
        val label: String,
        val idToken: String? = null,
        val accessToken: String? = null,
        val refreshToken: String? = null,
        val expirySeconds: Long = 0,
        val scopes: Set<String> = emptySet()
    ) {
        val canUsePlan: Boolean get() = PLAN_SCOPE in scopes && accessToken != null &&
            (refreshToken != null || expirySeconds > epochSeconds())

        fun account() = OpenAiAccount(clientId, label, canUsePlan, idToken != null || refreshToken != null)

        fun withTokens(response: JSONObject): Registration {
            val granted = (response.opt("scope") as? String)?.split(' ')?.filter(String::isNotBlank)?.toSet() ?: scopes
            return copy(
                accessToken = response.opt("access_token") as? String,
                refreshToken = response.opt("refresh_token") as? String ?: refreshToken,
                expirySeconds = epochSeconds() + response.optLong("expires_in", 0).coerceIn(0, 7 * 86400L),
                scopes = granted
            )
        }

        fun toJson(): JSONObject = JSONObject()
            .put("clientId", clientId).put("subject", subject).put("label", label)
            .put("idToken", idToken).put("accessToken", accessToken).put("refreshToken", refreshToken)
            .put("expirySeconds", expirySeconds).put("scopes", JSONArray(scopes.toList()))

        companion object {
            fun fromJson(json: JSONObject): Registration {
                val scopes = json.getJSONArray("scopes")
                return Registration(
                    json.requiredString("clientId"), json.requiredString("subject"), json.requiredString("label"),
                    json.opt("idToken") as? String, json.opt("accessToken") as? String, json.opt("refreshToken") as? String,
                    json.getLong("expirySeconds"), List(scopes.length(), scopes::getString).toSet()
                )
            }
        }
    }

    private companion object {
        const val RESOURCE = "https://api.openai.com/v1"
        const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
    }
}

private const val ISSUER = "https://auth.openai.com"
private fun epochSeconds(): Long = System.currentTimeMillis() / 1000
private fun JSONObject.requiredString(name: String): String = (opt(name) as? String)?.takeIf(String::isNotBlank) ?: error("Missing OAuth field")

internal fun validateOpenAiIdentity(idToken: String, jwks: JSONArray, clientId: String, nonce: String?, now: Long): JSONObject {
    val parts = idToken.split('.')
    check(parts.size == 3)
    val decode = Base64.getUrlDecoder()
    val header = JSONObject(String(decode.decode(parts[0]), Charsets.UTF_8))
    check(header.requiredString("alg") == "RS256")
    val kid = header.requiredString("kid")
    val jwk = (0 until jwks.length()).map(jwks::getJSONObject).single { it.optString("kid") == kid }
    check(jwk.requiredString("kty") == "RSA")
    val modulus = BigInteger(1, decode.decode(jwk.requiredString("n")))
    val exponent = BigInteger(1, decode.decode(jwk.requiredString("e")))
    check(modulus.bitLength() >= 2048 && exponent > BigInteger.ONE)
    val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent))
    val signature = Signature.getInstance("SHA256withRSA")
    signature.initVerify(key)
    signature.update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
    check(signature.verify(decode.decode(parts[2])))
    val claims = JSONObject(String(decode.decode(parts[1]), Charsets.UTF_8))
    check(claims.requiredString("iss") == ISSUER)
    check(claims.getLong("exp") > now - 5 && claims.getLong("iat") <= now + 5)
    when (val audience = claims.get("aud")) {
        is String -> check(audience == clientId)
        is JSONArray -> {
            check((0 until audience.length()).any { audience.getString(it) == clientId })
            if (audience.length() > 1) check(claims.requiredString("azp") == clientId)
        }
        else -> error("Invalid OpenAI token audience")
    }
    if (nonce != null) check(MessageDigest.isEqual(claims.requiredString("nonce").toByteArray(), nonce.toByteArray()))
    claims.requiredString("sub")
    return claims
}
