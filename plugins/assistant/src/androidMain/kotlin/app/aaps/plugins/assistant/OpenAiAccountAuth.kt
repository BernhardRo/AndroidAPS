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
import java.time.Instant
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
        val keys = openAiSigningKeys()
        val claims = validateOpenAiIdentity(idToken, keys, issuedId, nonce, epochSeconds())
        val subject = claims.requiredString("sub")
        check(existing == null || existing.subject == subject)
        val registration = Registration(
            clientId = issuedId,
            subject = subject,
            label = (claims.opt("email") as? String)?.takeIf(String::isNotBlank) ?: "ChatGPT",
            idToken = idToken
        ).withTokens(token, keys)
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
        val cleared = registration.withoutTokens()
        save(registrations().map { if (it.clientId == cleared.clientId) cleared else it }, cleared.clientId)
        revoked
    }

    suspend fun accessToken(): String = mutex.withLock {
        val stored = activeRegistration() ?: throw MealAnalysisFailure(401)
        val now = epochSeconds()
        val existing = if (stored.canUsePlan) stored else {
            // Recover a still-valid token saved by older builds that did not retain the granted metadata.
            val bearer = stored.accessToken ?: throw MealAnalysisFailure(403, "plan_permission_missing")
            val keys = openAiSigningKeys()
            val claims = runCatching { validateOpenAiAccessToken(bearer, keys, stored.clientId, now) }
                .getOrElse { throw MealAnalysisFailure(403, "plan_permission_missing") }
            val scope = claims.requiredString("scope").split(Regex("\\s+")).toSet()
            if (PLAN_SCOPE !in scope) throw MealAnalysisFailure(403, "plan_permission_missing")
            stored.copy(expirySeconds = claims.getLong("exp"), scopes = scope).also { repaired ->
                save(registrations().map { if (it.clientId == repaired.clientId) repaired else it }, repaired.clientId)
            }
        }
        if (existing.expirySeconds > now &&
            (existing.expirySeconds > now + 60 || existing.refreshToken == null || existing.earliestRefreshSeconds > now)
        ) return@withLock checkNotNull(existing.accessToken)
        val refresh = existing.refreshToken ?: throw MealAnalysisFailure(401)
        if (existing.earliestRefreshSeconds > now) throw MealAnalysisFailure(401)
        val token = try {
            tokenRequest(
                "grant_type" to "refresh_token", "client_id" to existing.clientId, "refresh_token" to refresh, "resource" to RESOURCE
            )
        } catch (e: MealAnalysisFailure) {
            if (e.code in TERMINAL_REFRESH_ERRORS) {
                val cleared = existing.withoutTokens()
                save(registrations().map { if (it.clientId == cleared.clientId) cleared else it }, cleared.clientId)
            }
            throw e
        }
        val newIdToken = token.opt("id_token") as? String
        val missingAccessMetadata = token.opt("scope") !is String || token.optLong("expires_in", 0) <= 0
        val keys = if (newIdToken != null || missingAccessMetadata) openAiSigningKeys() else null
        if (newIdToken != null) {
            val claims = validateOpenAiIdentity(newIdToken, checkNotNull(keys), existing.clientId, null, now)
            check(claims.requiredString("sub") == existing.subject)
        }
        val registration = existing.copy(idToken = newIdToken ?: existing.idToken).withTokens(token, keys)
        save(registrations().map { if (it.clientId == registration.clientId) registration else it }, registration.clientId)
        if (!registration.canUsePlan) throw MealAnalysisFailure(403, "plan_permission_missing")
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

    private suspend fun openAiSigningKeys(): JSONArray = getJson("$ISSUER/.well-known/jwks.json").getJSONArray("keys")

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
                        if (!it.isSuccessful) throw it.toMealAnalysisFailure()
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
        val scopes: Set<String> = emptySet(),
        val earliestRefreshSeconds: Long = 0
    ) {
        val canUsePlan: Boolean get() = PLAN_SCOPE in scopes && accessToken != null &&
            (refreshToken != null || expirySeconds > epochSeconds())

        fun account() = OpenAiAccount(clientId, label, canUsePlan, idToken != null || refreshToken != null)

        fun withoutTokens() = copy(
            idToken = null, accessToken = null, refreshToken = null, expirySeconds = 0,
            scopes = emptySet(), earliestRefreshSeconds = 0
        )

        fun withTokens(response: JSONObject, signingKeys: JSONArray?): Registration {
            val bearer = (response.opt("access_token") as? String)?.takeIf(String::isNotBlank)
            val now = epochSeconds()
            val explicitScope = response.opt("scope") as? String
            val lifetime = response.optLong("expires_in", 0).coerceIn(0, 7 * 86400L)
            val accessClaims = if (bearer != null && signingKeys != null && (explicitScope == null || lifetime == 0L)) {
                runCatching { validateOpenAiAccessToken(bearer, signingKeys, clientId, now) }.getOrNull()
            } else null
            val granted = (explicitScope ?: (accessClaims?.opt("scope") as? String))
                ?.split(Regex("\\s+"))?.filter(String::isNotBlank)?.toSet() ?: scopes
            return copy(
                accessToken = bearer,
                refreshToken = response.opt("refresh_token") as? String ?: refreshToken,
                expirySeconds = if (lifetime > 0) now + lifetime else accessClaims?.optLong("exp") ?: 0,
                scopes = granted,
                earliestRefreshSeconds = oauthEpochSeconds(response.opt("earliest_refresh_at"))
            )
        }

        fun toJson(): JSONObject = JSONObject()
            .put("clientId", clientId).put("subject", subject).put("label", label)
            .put("idToken", idToken).put("accessToken", accessToken).put("refreshToken", refreshToken)
            .put("expirySeconds", expirySeconds).put("scopes", JSONArray(scopes.toList()))
            .put("earliestRefreshSeconds", earliestRefreshSeconds)

        companion object {
            fun fromJson(json: JSONObject): Registration {
                val scopes = json.getJSONArray("scopes")
                return Registration(
                    json.requiredString("clientId"), json.requiredString("subject"), json.requiredString("label"),
                    json.opt("idToken") as? String, json.opt("accessToken") as? String, json.opt("refreshToken") as? String,
                    json.getLong("expirySeconds"), List(scopes.length(), scopes::getString).toSet(),
                    json.optLong("earliestRefreshSeconds", 0)
                )
            }
        }
    }

    private companion object {
        const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
        val TERMINAL_REFRESH_ERRORS = setOf(
            "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
            "refresh_token_invalidated", "refresh_token_reused"
        )
    }
}

private const val ISSUER = "https://auth.openai.com"
private const val RESOURCE = "https://api.openai.com/v1"

internal fun oauthEpochSeconds(value: Any?): Long = when (value) {
    is Number -> value.toLong()
    is String -> value.toLongOrNull() ?: runCatching { Instant.parse(value).epochSecond }.getOrDefault(0)
    else      -> 0
}
private fun epochSeconds(): Long = System.currentTimeMillis() / 1000
private fun JSONObject.requiredString(name: String): String = (opt(name) as? String)?.takeIf(String::isNotBlank) ?: error("Missing OAuth field")

internal fun validateOpenAiIdentity(idToken: String, jwks: JSONArray, clientId: String, nonce: String?, now: Long): JSONObject {
    val claims = verifyOpenAiJwt(idToken, jwks, now)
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

internal fun validateOpenAiAccessToken(token: String, jwks: JSONArray, clientId: String, now: Long): JSONObject {
    val claims = verifyOpenAiJwt(token, jwks, now)
    check(claims.requiredString("aud") == RESOURCE && claims.requiredString("client_id") == clientId)
    return claims
}

private fun verifyOpenAiJwt(token: String, jwks: JSONArray, now: Long): JSONObject {
    val parts = token.split('.')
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
    check(claims.optLong("nbf", now) <= now + 5)
    return claims
}
