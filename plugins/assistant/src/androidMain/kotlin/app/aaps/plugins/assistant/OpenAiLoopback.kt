package app.aaps.plugins.assistant

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal const val OPEN_AI_CALLBACK_PATH = "/auth/callback"
private val secureRandom = SecureRandom()
private val base64Url = Base64.getUrlEncoder().withoutPadding()

internal fun oauthRandomValue(): String = ByteArray(32).also(secureRandom::nextBytes).let(base64Url::encodeToString)

internal fun oauthChallenge(verifier: String): String =
    base64Url.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

internal data class OpenAiCallback(val code: String?, val clientId: String?)

internal class OpenAiLoopback : AutoCloseable {

    private val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 500 }
    val redirectUri = "http://127.0.0.1:${listener.localPort}$OPEN_AI_CALLBACK_PATH"

    suspend fun receive(state: String): OpenAiCallback {
        while (true) {
            currentCoroutineContext().ensureActive()
            val connection = try {
                listener.accept()
            } catch (_: SocketTimeoutException) {
                continue
            }
            connection.use { socket ->
                socket.soTimeout = 2000
                val callback = try {
                    val source = socket.getInputStream().buffered()
                    val request = source.readHttpLine()
                    var headers = 0
                    while (source.readHttpLine().isNotEmpty()) check(++headers <= 64)
                    parseOpenAiCallback(request, state)
                } catch (_: Exception) {
                    null
                }
                val status = if (callback == null) "400 Bad Request" else "200 OK"
                val message = when {
                    callback == null      -> "Invalid callback."
                    callback.code == null -> "Sign-in was cancelled. Return to AndroidAPS."
                    else                  -> "Return to AndroidAPS to finish signing in."
                }
                runCatching {
                    val bytes = message.toByteArray(Charsets.UTF_8)
                    socket.getOutputStream().apply {
                        write(("HTTP/1.1 $status\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                            "Cache-Control: no-store\r\nConnection: close\r\nContent-Length: ${bytes.size}\r\n\r\n").toByteArray(Charsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
                if (callback != null) return callback
            }
        }
    }

    override fun close() = listener.close()
}

internal fun parseOpenAiCallback(requestLine: String, expectedState: String): OpenAiCallback? {
    val parts = requestLine.split(' ', limit = 3)
    if (parts.size != 3 || parts[0] != "GET" || !parts[1].startsWith("$OPEN_AI_CALLBACK_PATH?") ||
        !parts[2].startsWith("HTTP/1.")) return null
    val target = "http://127.0.0.1${parts[1]}".toHttpUrlOrNull() ?: return null
    val state = target.queryParameterValues("state").singleOrNull() ?: return null
    if (!MessageDigest.isEqual(state.toByteArray(), expectedState.toByteArray())) return null
    if (target.queryParameter("error") != null) return OpenAiCallback(null, null)
    val code = target.queryParameterValues("code").singleOrNull()?.takeIf(String::isNotBlank) ?: return null
    val clientIds = target.queryParameterValues("client_id")
    if (clientIds.size > 1) return null
    return OpenAiCallback(code, clientIds.singleOrNull())
}

private fun InputStream.readHttpLine(): String {
    val content = StringBuilder()
    while (content.length < 8192) {
        val value = read()
        check(value >= 0)
        if (value == '\n'.code) return content.toString().removeSuffix("\r")
        content.append(value.toChar())
    }
    error("HTTP request line exceeded its size limit")
}
