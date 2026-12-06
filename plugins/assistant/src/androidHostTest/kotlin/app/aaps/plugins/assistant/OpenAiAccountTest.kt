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
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(pair.private)
            update(input.toByteArray())
        }.sign()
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
