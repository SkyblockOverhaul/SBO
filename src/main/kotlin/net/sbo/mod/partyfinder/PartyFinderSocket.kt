package net.sbo.mod.partyfinder

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.sbo.mod.SBO
import net.sbo.mod.partyfinder.api.PfError
import net.sbo.mod.utils.MojangAuth
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.SboKey
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.http.createRefreshingHttpClient
import java.net.URI
import java.net.http.WebSocket
import java.net.http.WebSocketHandshakeException
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import net.sbo.mod.utils.events.annotations.SboModule

enum class JoinStatus(val id: String?) {
    SENT("sent"), INVITED("invited"), DECLINED("declined"), FAILED("failed"), LEADER_OFFLINE("leader_offline"), UNKNOWN(null);

    companion object {
        fun fromId(id: String): JoinStatus = entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}

/** Join requests over `/pf/ws` instead of `/msg`, only connected while the own party is listed or an answer is due. */
@SboModule
object PartyFinderSocket {
    private val PING_NANOS = TimeUnit.SECONDS.toNanos(30)
    private val KEEP_OPEN_NANOS = TimeUnit.MINUTES.toNanos(2)
    // Without "sent" by then the request goes out by /msg instead
    private val SENT_WAIT_NANOS = TimeUnit.SECONDS.toNanos(10)
    private const val CONNECT_WAIT_MS = 10_000L
    private val FIRST_RETRY_NANOS = TimeUnit.SECONDS.toNanos(2)
    private val MAX_RETRY_NANOS = TimeUnit.MINUTES.toNanos(1)
    // The backend closes with this when the same account connected somewhere else
    private const val REPLACED = 4000
    private const val MAX_MESSAGE_CHARS = 1 shl 20

    private class Pending(val onResult: (JoinStatus, JsonObject) -> Unit, val sentAtNanos: Long) {
        @Volatile var sent = false
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val client = createRefreshingHttpClient(refreshIntervalTicks = null) {
        connectTimeout(Duration.ofMillis(CONNECT_WAIT_MS))
    }
    private val lock = Any()

    @Volatile private var socket: WebSocket? = null
    private var connecting = false
    private val waitingForOpen = mutableListOf<(WebSocket?) -> Unit>()
    @Volatile private var keepOpenUntilNanos: Long? = null
    @Volatile private var nextAttemptNanos: Long? = null
    private var retryDelayNanos = FIRST_RETRY_NANOS
    private var lastPingNanos: Long? = null
    private var sending: CompletableFuture<*> = CompletableFuture.completedFuture(null)
    private val pending = ConcurrentHashMap<String, Pending>()

    fun isConnected(): Boolean = socket != null

    fun init() {
        Register.onTick(20) { tick() }
    }

    private fun needed(): Boolean = PartyFinderManager.inQueue || keepOpenUntilNanos?.let { it - System.nanoTime() > 0 } == true

    private fun tick() {
        val now = System.nanoTime()
        pending.entries.removeIf { (_, request) ->
            val late = !request.sent && now - request.sentAtNanos > SENT_WAIT_NANOS
            if (late) request.onResult(JoinStatus.LEADER_OFFLINE, JsonObject(emptyMap()))
            late || now - request.sentAtNanos > KEEP_OPEN_NANOS
        }
        val ws = socket
        if (!needed()) {
            if (ws != null) close()
            return
        }
        if (ws == null) {
            val retryAt = nextAttemptNanos
            if (retryAt == null || now - retryAt >= 0) withSocket { }
            return
        }
        if (lastPingNanos.let { it == null || now - it >= PING_NANOS }) {
            lastPingNanos = now
            send(buildJsonObject { put("type", "ping") })
        }
    }

    /** Statuses: sent, invited, declined, failed, leader_offline. */
    fun requestJoin(partyId: String, role: String?, onResult: (JoinStatus, JsonObject) -> Unit) {
        keepOpenUntilNanos = System.nanoTime() + KEEP_OPEN_NANOS
        withSocket { ws ->
            if (ws == null) return@withSocket SBO.mc.execute { onResult(JoinStatus.LEADER_OFFLINE, JsonObject(emptyMap())) }
            val requestId = UUID.randomUUID().toString()
            pending[requestId] = Pending(onResult, System.nanoTime())
            send(buildJsonObject {
                put("type", "join")
                put("requestId", requestId)
                put("partyId", partyId)
                role?.let { put("role", it) }
            })
        }
    }

    fun answer(requestId: String, invited: Boolean) {
        send(buildJsonObject {
            put("type", "answer")
            put("requestId", requestId)
            put("status", if (invited) JoinStatus.INVITED.id else JoinStatus.DECLINED.id)
        })
    }

    /** Null when connecting failed. */
    private fun withSocket(then: (WebSocket?) -> Unit) {
        socket?.let { return then(it) }
        val start = synchronized(lock) {
            waitingForOpen += then
            (!connecting).also { connecting = true }
        }
        if (start) connect()
    }

    private fun opened(ws: WebSocket?) {
        val callbacks = synchronized(lock) {
            connecting = false
            if (ws != null) {
                retryDelayNanos = FIRST_RETRY_NANOS
                lastPingNanos = System.nanoTime()
                socket = ws
            } else {
                nextAttemptNanos = System.nanoTime() + retryDelayNanos
                retryDelayNanos = minOf(retryDelayNanos * 2, MAX_RETRY_NANOS)
            }
            waitingForOpen.toList().also { waitingForOpen.clear() }
        }
        callbacks.forEach { it(ws) }
    }

    private fun connect() {
        MojangAuth.ensureKey(onFail = { opened(null) }) { key ->
            val uri = URI.create(SBO.API_URL.replaceFirst("http", "ws") + "/pf/ws")
            client.useClient {
                it.newWebSocketBuilder()
                    .connectTimeout(Duration.ofMillis(CONNECT_WAIT_MS))
                    .header("x-sbo-key", key)
                    .header("x-sbo-uuid", Player.accountUuid())
                    .buildAsync(uri, Listener())
            }
                .whenComplete { ws, error ->
                    if (error != null) {
                        // A refused key (unknown, replaced or of another account): the next try logs in again
                        if ((error.cause as? WebSocketHandshakeException)?.response?.statusCode() == 401) SboKey.clear()
                        SBO.logger.warn("[SBO] Party finder socket could not connect: ${error.cause?.message ?: error.message}")
                    }
                    opened(ws)
                }
        }
    }

    private fun close() {
        val ws = synchronized(lock) { socket.also { socket = null } } ?: return
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "Not needed").exceptionally { null }
    }

    // One send at a time, the JDK socket refuses overlapping sends
    private fun send(message: JsonObject) {
        val ws = socket ?: return
        synchronized(lock) {
            sending = sending.handle { _, _ -> null }.thenCompose { ws.sendText(message.toString(), true) }
        }
    }

    private fun closed(ws: WebSocket, code: Int) {
        synchronized(lock) {
            if (socket !== ws) return
            socket = null
            // Another game with this account took over, don't fight over the connection
            nextAttemptNanos = System.nanoTime() + if (code == REPLACED) MAX_RETRY_NANOS else retryDelayNanos
        }
    }

    private fun handle(text: String) {
        val message = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = message["type"]?.jsonPrimitive?.contentOrNull
        if (type == "party_removed") {
            val error = (message["error"] as? JsonObject)?.let { runCatching { json.decodeFromJsonElement<PfError>(it) }.getOrNull() }
                ?: PfError(PfError.PARTY_NOT_FOUND)
            return SBO.mc.execute { PartyFinderManager.onPartyRemoved(error) }
        }
        val requestId = message["requestId"]?.jsonPrimitive?.contentOrNull ?: return
        when (type) {
            "join_request" -> {
                val name = message["name"]?.jsonPrimitive?.contentOrNull ?: return
                val uuid = message["uuid"]?.jsonPrimitive?.contentOrNull ?: return
                // The name ends up in /p invite
                if (!TextUtil.isPlayerName(name)) return answer(requestId, invited = false)
                val role = message["role"]?.takeIf { it !== JsonNull }?.jsonPrimitive?.contentOrNull
                SBO.mc.execute { PartyFinderManager.onSocketJoinRequest(requestId, uuid, name, role) }
            }
            "join_result" -> {
                val request = pending[requestId] ?: return
                val status = JoinStatus.fromId(message["status"]?.jsonPrimitive?.contentOrNull ?: return)
                if (status == JoinStatus.SENT) request.sent = true else pending.remove(requestId)
                val deadline = System.nanoTime() + KEEP_OPEN_NANOS
                val previous = keepOpenUntilNanos
                if (previous == null || deadline - previous > 0) keepOpenUntilNanos = deadline
                SBO.mc.execute { request.onResult(status, message) }
            }
        }
    }

    private class Listener : WebSocket.Listener {
        private val text = StringBuilder()
        private var tooLong = false

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            // The backend sends at most a few KB, anything this big is dropped
            if (tooLong || text.length + data.length > MAX_MESSAGE_CHARS) {
                tooLong = true
                text.setLength(0)
            } else {
                text.append(data)
            }
            if (last) {
                if (tooLong) SBO.logger.warn("[SBO] Party finder socket message too long, dropped")
                else handle(text.toString())
                text.setLength(0)
                tooLong = false
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            closed(webSocket, statusCode)
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            SBO.logger.warn("[SBO] Party finder socket error: ${error.message}")
            closed(webSocket, 0)
        }
    }
}
