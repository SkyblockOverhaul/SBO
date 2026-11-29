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
import net.sbo.mod.SBOKotlin
import net.sbo.mod.partyfinder.api.PfError
import net.sbo.mod.utils.MojangAuth
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.SboKey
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
import net.sbo.mod.utils.TextUtil

/** Join requests over `/pf/ws` instead of `/msg`, only connected while the own party is listed or an answer is due. */
object PartyFinderSocket {
    private const val PING_MS = 30_000L
    private const val KEEP_OPEN_MS = 2 * 60_000L
    // Without "sent" by then the request goes out by /msg instead
    private const val SENT_WAIT_MS = 10_000L
    private const val CONNECT_WAIT_MS = 10_000L
    private const val FIRST_RETRY_MS = 2_000L
    private const val MAX_RETRY_MS = 60_000L
    // The backend closes with this when the same account connected somewhere else
    private const val REPLACED = 4000
    private const val MAX_MESSAGE_CHARS = 1 shl 20

    private class Pending(val onResult: (String, JsonObject) -> Unit, val sentAt: Long) {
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
    @Volatile private var keepOpenUntil = 0L
    @Volatile private var nextAttempt = 0L
    private var retryDelay = FIRST_RETRY_MS
    private var lastPing = 0L
    private var sending: CompletableFuture<*> = CompletableFuture.completedFuture(null)
    private val pending = ConcurrentHashMap<String, Pending>()

    fun isConnected(): Boolean = socket != null

    fun init() {
        Register.onTick(20) { tick() }
    }

    private fun needed(): Boolean = PartyFinderManager.inQueue || System.currentTimeMillis() < keepOpenUntil

    private fun tick() {
        val now = System.currentTimeMillis()
        pending.entries.removeIf { (_, request) ->
            val late = !request.sent && now - request.sentAt > SENT_WAIT_MS
            if (late) request.onResult("leader_offline", JsonObject(emptyMap()))
            late || now - request.sentAt > KEEP_OPEN_MS
        }
        val ws = socket
        if (!needed()) {
            if (ws != null) close()
            return
        }
        if (ws == null) {
            if (now >= nextAttempt) withSocket { }
            return
        }
        if (now - lastPing >= PING_MS) {
            lastPing = now
            send(buildJsonObject { put("type", "ping") })
        }
    }

    /** Statuses: sent, invited, declined, failed, leader_offline. */
    fun requestJoin(partyId: String, role: String?, onResult: (String, JsonObject) -> Unit) {
        keepOpenUntil = System.currentTimeMillis() + KEEP_OPEN_MS
        withSocket { ws ->
            if (ws == null) return@withSocket SBOKotlin.mc.execute { onResult("leader_offline", JsonObject(emptyMap())) }
            val requestId = UUID.randomUUID().toString()
            pending[requestId] = Pending(onResult, System.currentTimeMillis())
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
            put("status", if (invited) "invited" else "declined")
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
                socket = ws
                retryDelay = FIRST_RETRY_MS
                lastPing = System.currentTimeMillis()
            } else {
                nextAttempt = System.currentTimeMillis() + retryDelay
                retryDelay = minOf(retryDelay * 2, MAX_RETRY_MS)
            }
            waitingForOpen.toList().also { waitingForOpen.clear() }
        }
        callbacks.forEach { it(ws) }
    }

    private fun connect() {
        MojangAuth.ensureKey(onFail = { opened(null) }) { key ->
            val uri = URI.create(SBOKotlin.API_URL.replaceFirst("http", "ws") + "/pf/ws")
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
                        SBOKotlin.logger.warn("[SBO] Party finder socket could not connect: ${error.cause?.message ?: error.message}")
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
            nextAttempt = System.currentTimeMillis() + if (code == REPLACED) MAX_RETRY_MS else retryDelay
        }
    }

    private fun handle(text: String) {
        val message = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = message["type"]?.jsonPrimitive?.contentOrNull
        if (type == "party_removed") {
            val error = (message["error"] as? JsonObject)?.let { runCatching { json.decodeFromJsonElement<PfError>(it) }.getOrNull() }
                ?: PfError(PfError.PARTY_NOT_FOUND)
            return SBOKotlin.mc.execute { PartyFinderManager.onPartyRemoved(error) }
        }
        val requestId = message["requestId"]?.jsonPrimitive?.contentOrNull ?: return
        when (type) {
            "join_request" -> {
                val name = message["name"]?.jsonPrimitive?.contentOrNull ?: return
                val uuid = message["uuid"]?.jsonPrimitive?.contentOrNull ?: return
                // The name ends up in /p invite
                if (!TextUtil.isPlayerName(name)) return answer(requestId, invited = false)
                val role = message["role"]?.takeIf { it !== JsonNull }?.jsonPrimitive?.contentOrNull
                SBOKotlin.mc.execute { PartyFinderManager.onSocketJoinRequest(requestId, uuid, name, role) }
            }
            "join_result" -> {
                val request = pending[requestId] ?: return
                val status = message["status"]?.jsonPrimitive?.contentOrNull ?: return
                if (status == "sent") request.sent = true else pending.remove(requestId)
                keepOpenUntil = maxOf(keepOpenUntil, System.currentTimeMillis() + KEEP_OPEN_MS)
                SBOKotlin.mc.execute { request.onResult(status, message) }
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
                if (tooLong) SBOKotlin.logger.warn("[SBO] Party finder socket message too long, dropped")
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
            SBOKotlin.logger.warn("[SBO] Party finder socket error: ${error.message}")
            closed(webSocket, 0)
        }
    }
}
