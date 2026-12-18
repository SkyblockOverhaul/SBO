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
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A short connection to the WebSocket server of OBS (obs-websocket 5, built into OBS 28 and newer): connect, log in,
 * send a few requests, maybe wait for events, close. Blocks, so only off the game thread.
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

    // EventSubscription.Outputs
    const val OUTPUT_EVENTS = 1 shl 6

    private val client: HttpClient by lazy { HttpClient.newBuilder().connectTimeout(TIMEOUT).build() }

    class ObsException(val reason: Reason, detail: String? = null, cause: Throwable? = null) : Exception(detail ?: reason.name, cause)

    enum class Reason { BAD_ADDRESS, NOT_REACHABLE, NEEDS_PASSWORD, WRONG_PASSWORD, TIMEOUT }

    /** @property code The protocol's RequestStatus, 100 for success. */
    data class Response(val code: Int, val comment: String?, val data: JsonObject?) {
        val ok: Boolean get() = code == 100

        val replayBufferOff: Boolean get() = code == OUTPUT_DISABLED || code == INVALID_RESOURCE_STATE

        fun string(key: String): String? = data?.get(key)?.takeUnless { it.isJsonNull }?.asString
    }

    fun send(address: String, password: String?, vararg requests: String): List<Response> =
        session(address, password) { session -> requests.map { session.request(it) } }

    fun <T> session(address: String, password: String?, events: Int = 0, block: (Session) -> T): T {
        val messages = LinkedBlockingQueue<Any>()
        val socket = connect(address, messages)
        try {
            val hello = next(messages, 0)
            val auth = hello.getAsJsonObject("authentication")
            val authentication = auth?.let {
                if (password.isNullOrEmpty()) throw ObsException(Reason.NEEDS_PASSWORD)
                authentication(password, it.get("salt").asString, it.get("challenge").asString)
            }
            socket.sendText(identify(authentication, events), true)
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

    /**
     * Opens the connection to [address]. Addresses like localhost:4455 or http://... make URI.create and buildAsync
     * throw or fail the future, they are a [Reason.BAD_ADDRESS]. A connection that only opens after the wait is aborted
     * so it does not stay open.
     */
    private fun connect(address: String, messages: LinkedBlockingQueue<Any>): WebSocket {
        val connecting = try {
            client.newWebSocketBuilder().connectTimeout(TIMEOUT).buildAsync(URI.create(address), Listener(messages))
        } catch (e: IllegalArgumentException) {
            throw ObsException(Reason.BAD_ADDRESS, e.message, e)
        }
        return try {
            connecting.get(TIMEOUT.toMillis() + 500, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            connecting.thenAccept { it.abort() }
            val reason = if ((e as? ExecutionException)?.cause is IllegalArgumentException) Reason.BAD_ADDRESS else Reason.NOT_REACHABLE
            throw ObsException(reason, e.message, e)
        }
    }

    class Session internal constructor(private val socket: WebSocket, private val messages: LinkedBlockingQueue<Any>) {
        private var nextId = 0
        private val events = ArrayDeque<JsonObject>()

        fun request(type: String, data: JsonObject? = null): Response {
            socket.sendText(request(type, "sbo-${nextId++}", data), true)
            return parseResponse(next(messages, 7, events))
        }

        fun event(type: String, waitMs: Long): JsonObject? {
            val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
            while (true) {
                val left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime())
                val event = events.removeFirstOrNull() ?: poll(messages, 5, left) ?: return null
                if (event.get("eventType")?.asString == type) return event.getAsJsonObject("eventData") ?: JsonObject()
            }
        }
    }

    private fun next(messages: LinkedBlockingQueue<Any>, op: Int, events: ArrayDeque<JsonObject>? = null): JsonObject =
        poll(messages, op, TIMEOUT.toMillis(), events) ?: throw ObsException(Reason.TIMEOUT)

    private fun poll(messages: LinkedBlockingQueue<Any>, op: Int, waitMs: Long, events: ArrayDeque<JsonObject>? = null): JsonObject? {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
        while (true) {
            val left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime())
            when (val message = if (left > 0) messages.poll(left, TimeUnit.MILLISECONDS) else messages.poll()) {
                null -> return null
                is Int -> throw ObsException(if (message == CLOSE_AUTHENTICATION_FAILED) Reason.WRONG_PASSWORD else Reason.NOT_REACHABLE, "closed with $message")
                is Throwable -> throw ObsException(Reason.NOT_REACHABLE, message.message)
                is String -> {
                    val json = JsonParser.parseString(message).asJsonObject
                    val got = json.get("op")?.asInt
                    if (got == op) return json.getAsJsonObject("d")
                    if (got == 5) events?.addLast(json.getAsJsonObject("d"))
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

    fun identify(authentication: String?, events: Int = 0): String = JsonObject().apply {
        addProperty("op", 1)
        add("d", JsonObject().apply {
            addProperty("rpcVersion", RPC_VERSION)
            if (authentication != null) addProperty("authentication", authentication)
            addProperty("eventSubscriptions", events)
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
