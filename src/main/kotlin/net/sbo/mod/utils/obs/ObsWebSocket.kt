package net.sbo.mod.utils.obs

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A short connection to the WebSocket server of OBS (obs-websocket 5, built into OBS 28 and newer): connect, log in,
 * send a few requests, close. Blocks, so only off the game thread.
 * See https://github.com/obsproject/obs-websocket/blob/master/docs/generated/protocol.md
 */
internal object ObsWebSocket {
    private const val RPC_VERSION = 1
    private val TIMEOUT: Duration = Duration.ofSeconds(3)

    // The ones SBO tells apart, see the protocol's RequestStatus and WebSocketCloseCode
    const val OUTPUT_RUNNING = 500
    const val OUTPUT_NOT_RUNNING = 501
    const val OUTPUT_DISABLED = 504
    // The replay buffer is off in the output settings of OBS: GetReplayBufferStatus answers with this one
    const val INVALID_RESOURCE_STATE = 604
    private const val CLOSE_AUTHENTICATION_FAILED = 4009

    private val client: HttpClient by lazy { HttpClient.newBuilder().connectTimeout(TIMEOUT).build() }

    class ObsException(val reason: Reason, detail: String? = null) : Exception(detail ?: reason.name)

    enum class Reason { NOT_REACHABLE, NEEDS_PASSWORD, WRONG_PASSWORD, TIMEOUT }

    /** @property code The protocol's RequestStatus, 100 for success. */
    data class Response(val code: Int, val comment: String?, val data: JsonObject?) {
        val ok: Boolean get() = code == 100

        val replayBufferOff: Boolean get() = code == OUTPUT_DISABLED || code == INVALID_RESOURCE_STATE

        fun string(key: String): String? = data?.get(key)?.takeUnless { it.isJsonNull }?.asString
    }

    fun send(address: String, password: String?, vararg requests: String): List<Response> =
        session(address, password) { session -> requests.map { session.request(it) } }

    fun <T> session(address: String, password: String?, block: (Session) -> T): T {
        val messages = LinkedBlockingQueue<Any>()
        val connecting = client.newWebSocketBuilder().connectTimeout(TIMEOUT).buildAsync(URI.create(address), Listener(messages))
        val socket = try {
            connecting.get(TIMEOUT.toMillis() + 500, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            // A connection that only opens after the wait would stay open
            connecting.thenAccept { it.abort() }
            throw ObsException(Reason.NOT_REACHABLE, e.message)
        }
        try {
            val hello = next(messages, 0)
            val auth = hello.getAsJsonObject("authentication")
            val authentication = auth?.let {
                if (password.isNullOrEmpty()) throw ObsException(Reason.NEEDS_PASSWORD)
                authentication(password, it.get("salt").asString, it.get("challenge").asString)
            }
            socket.sendText(identify(authentication), true)
            next(messages, 2)
            return block(Session(socket, messages))
        } finally {
            // Fails while a send still waits (after a timeout): then drop the connection instead
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "").exceptionally {
                socket.abort()
                null
            }
        }
    }

    class Session internal constructor(private val socket: WebSocket, private val messages: LinkedBlockingQueue<Any>) {
        private var nextId = 0

        fun request(type: String, data: JsonObject? = null): Response {
            socket.sendText(request(type, "sbo-${nextId++}", data), true)
            return parseResponse(next(messages, 7))
        }
    }

    private fun next(messages: LinkedBlockingQueue<Any>, op: Int): JsonObject {
        while (true) {
            when (val message = messages.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                null -> throw ObsException(Reason.TIMEOUT)
                is Int -> throw ObsException(if (message == CLOSE_AUTHENTICATION_FAILED) Reason.WRONG_PASSWORD else Reason.NOT_REACHABLE, "closed with $message")
                is Throwable -> throw ObsException(Reason.NOT_REACHABLE, message.message)
                is String -> {
                    val json = JsonParser.parseString(message).asJsonObject
                    // Events and other messages are skipped, SBO subscribes to none
                    if (json.get("op")?.asInt == op) return json.getAsJsonObject("d")
                }
            }
        }
    }

    /** base64(sha256(base64(sha256(password + salt)) + challenge)), from the Hello message's salt and challenge. */
    fun authentication(password: String, salt: String, challenge: String): String {
        val secret = base64Sha256(password + salt)
        return base64Sha256(secret + challenge)
    }

    private fun base64Sha256(text: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    fun identify(authentication: String?): String = JsonObject().apply {
        addProperty("op", 1)
        add("d", JsonObject().apply {
            addProperty("rpcVersion", RPC_VERSION)
            if (authentication != null) addProperty("authentication", authentication)
            addProperty("eventSubscriptions", 0)
        })
    }.toString()

    fun request(type: String, id: String, data: JsonObject? = null): String = JsonObject().apply {
        addProperty("op", 6)
        add("d", JsonObject().apply {
            addProperty("requestType", type)
            addProperty("requestId", id)
            if (data != null) add("requestData", data)
        })
    }.toString()

    fun parseResponse(data: JsonObject): Response {
        val status = data.getAsJsonObject("requestStatus")
        return Response(status.get("code").asInt, status.get("comment")?.asString, data.getAsJsonObject("responseData"))
    }

    // Queues each whole text message, the close code (Int) or the error
    private class Listener(private val messages: LinkedBlockingQueue<Any>) : WebSocket.Listener {
        private val text = StringBuilder()

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) {
                messages.add(text.toString())
                text.setLength(0)
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            messages.add(statusCode)
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            messages.add(error)
        }
    }
}
