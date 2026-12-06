package app.aaps.plugins.assistant

import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

class OpenAiAccountTest {

    @Test
    fun `loopback callback accepts only requests bound to the current OAuth attempt`() {
        assertEquals(
            OpenAiCallback("test+code", "oaiapp_test"),
            parseOpenAiCallback("GET /auth/callback?state=expected&code=test%2Bcode&client_id=oaiapp_test HTTP/1.1", "expected")
        )
        assertNull(parseOpenAiCallback("GET /auth/callback?state=wrong&code=test HTTP/1.1", "expected"))
        assertNull(parseOpenAiCallback("GET /auth/callback?state=expected&state=expected&code=test HTTP/1.1", "expected"))
        assertNull(parseOpenAiCallback("GET /other?state=expected&code=test HTTP/1.1", "expected"))
        assertEquals(
            OpenAiCallback(null, null),
            parseOpenAiCallback("GET /auth/callback?state=expected&error=access_denied HTTP/1.1", "expected")
        )
    }

    @Test
    fun `PKCE uses the RFC 7636 S256 example`() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            oauthChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
        )
    }

    @Test
    fun `an ID token requires a valid signature and the expected audience and nonce`() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = pair.public as RSAPublicKey
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val jwks = JSONArray().put(JSONObject()
            .put("kid", "test").put("kty", "RSA")
            .put("n", encoder.encodeToString(key.modulus.toByteArray()))
            .put("e", encoder.encodeToString(key.publicExponent.toByteArray())))
        val now = 1760000000L
        val claims = JSONObject().put("iss", "https://auth.openai.com").put("sub", "user-test")
            .put("aud", "oaiapp_test").put("nonce", "expected").put("iat", now - 60).put("exp", now + 300)
        val header = encoder.encodeToString("""{"alg":"RS256","kid":"test"}""".toByteArray())
        val payload = encoder.encodeToString(claims.toString().toByteArray())
        val input = "$header.$payload"
        fun sign(value: String): ByteArray = Signature.getInstance("SHA256withRSA").apply {
            initSign(pair.private)
            update(value.toByteArray())
        }.sign()
        val signature = sign(input)
        val token = "$input.${encoder.encodeToString(signature)}"

        assertEquals("user-test", validateOpenAiIdentity(token, jwks, "oaiapp_test", "expected", now).getString("sub"))
        assertThrows(IllegalStateException::class.java) {
            validateOpenAiIdentity(token, jwks, "oaiapp_other", "expected", now)
        }
        assertThrows(IllegalStateException::class.java) {
            validateOpenAiIdentity(token, jwks, "oaiapp_test", "wrong", now)
        }
        assertThrows(IllegalStateException::class.java) {
            validateOpenAiIdentity(token, jwks, "oaiapp_test", "expected", now + 400)
        }
        val accessClaims = JSONObject(claims.toString()).put("aud", "https://api.openai.com/v1")
            .put("client_id", "oaiapp_test").put("scope", "resource.invoke chatgpt.tokens.use.direct")
        val accessInput = "$header.${encoder.encodeToString(accessClaims.toString().toByteArray())}"
        val accessToken = "$accessInput.${encoder.encodeToString(sign(accessInput))}"
        assertEquals(
            "resource.invoke chatgpt.tokens.use.direct",
            validateOpenAiAccessToken(accessToken, jwks, "oaiapp_test", now).getString("scope")
        )
        assertThrows(IllegalStateException::class.java) {
            validateOpenAiAccessToken(accessToken, jwks, "oaiapp_other", now)
        }
        assertThrows(IllegalStateException::class.java) {
            validateOpenAiAccessToken(token, jwks, "oaiapp_test", now)
        }
        signature[signature.lastIndex] = (signature.last().toInt() xor 1).toByte()
        assertThrows(IllegalStateException::class.java) {
            validateOpenAiIdentity("$input.${encoder.encodeToString(signature)}", jwks, "oaiapp_test", "expected", now)
        }
    }

    @Test
    fun `account catalog keeps only server listed slugs in their original order`() {
        val catalog = parseChatGptModels(JSONObject(
            """{"models":[
                {"visibility":"list","slug":"gpt-b","display_name":"B"},
                {"visibility":"hidden","slug":"hidden"},
                {"visibility":"list","slug":"gpt-a","display_name":"A"}
            ]}"""
        ))
        assertEquals(listOf(AssistantModel("gpt-b", "B"), AssistantModel("gpt-a", "A")), catalog)
    }

    @Test
    fun `the fallback catalog accepts the standard response from the authenticated endpoint`() {
        val catalog = parseChatGptModels(JSONObject(
            """{"data":[{"id":"gpt-5.2"},{"id":"gpt-image-2"}]}"""
        ))
        assertEquals(listOf(AssistantModel("gpt-5.2")), catalog)
        assertThrows(IllegalStateException::class.java) { parseChatGptModels(JSONObject("""{"detail":"Unavailable"}""")) }
    }

    @Test
    fun `a large account catalog keeps valid models alongside incomplete entries`() {
        val catalog = JSONObject().put("models", JSONArray()
            .put(JSONObject.NULL)
            .put(JSONObject().put("visibility", "list"))
            .put(JSONObject().put("slug", "gpt-5.2").put("visibility", "list").put("display_name", "GPT-5.2")
                .put("base_instructions", "x".repeat(600 * 1024))))
        val source = Buffer().writeUtf8("\uFEFF" + catalog.toString())

        assertEquals(listOf(AssistantModel("gpt-5.2", "GPT-5.2")), readChatGptModelCatalog(source, 200, null))
    }

    @Test
    fun `an unexpected account response preserves the request ID`() {
        val failure = assertThrows(MealAnalysisFailure::class.java) {
            readChatGptModelCatalog(Buffer().writeUtf8("<html>Unavailable</html>"), 200, "req_example")
        }

        assertEquals("invalid_model_catalog", failure.code)
        assertEquals("req_example", failure.requestId)
    }

    @Test
    fun `an oversized account catalog reports its own error`() {
        val failure = assertThrows(MealAnalysisFailure::class.java) {
            readChatGptModelCatalog(Buffer().writeUtf8("""{"models":[]}"""), 200, "req_example", maxResponseBytes = 12)
        }

        assertEquals("model_catalog_too_large", failure.code)
        assertEquals("req_example", failure.requestId)
    }

    @Test
    fun `token renewal accepts absolute times in epoch and RFC 3339 formats`() {
        val expected = 1760000000L
        assertEquals(expected, oauthEpochSeconds(expected))
        assertEquals(expected, oauthEpochSeconds(expected.toString()))
        assertEquals(expected, oauthEpochSeconds(java.time.Instant.ofEpochSecond(expected).toString()))
        assertEquals(0L, oauthEpochSeconds("unknown"))
    }

    @Test
    fun `account inference needs the completed response event`() {
        val completed = Buffer().writeUtf8(
            "data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n" +
                "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n"
        )
        assertEquals("completed", readCompletedOpenAiResponse(completed).getString("status"))
        val failed = Buffer().writeUtf8("data: {\"type\":\"response.incomplete\"}\n\n")
        assertThrows(IllegalStateException::class.java) { readCompletedOpenAiResponse(failed) }
    }
}
