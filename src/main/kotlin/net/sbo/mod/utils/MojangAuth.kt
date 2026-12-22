package net.sbo.mod.utils

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.sbo.mod.SBO
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.http.SboApi
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat
import java.util.concurrent.TimeUnit

/**
 * Mojang login like a server join, gets the SBO key of the playing account without Discord. Only needed
 * without a key or after the backend replaced a shared one. The token only goes to Mojang.
 */
object MojangAuth {
    const val KEY_NOT_YOURS = "KEY_NOT_YOURS"
    const val MOJANG_BUSY = "MOJANG_BUSY"
    // Players never log in themselves, so texts only talk about the key
    const val KEY_FAILED_TEXT = "SBO could not set up your SBO key right now. Please try again in a minute."
    private const val SET_UP_TEXT = "Your SBO key was set up automatically."

    // Mojang allows 6 joins per 30 s and the player needs them for servers, so no retry loop
    private val RETRY_AFTER_NANOS = TimeUnit.MINUTES.toNanos(1)

    class Failure(val code: String, val message: String)

    private val CHALLENGE = Regex("^[0-9a-f]{40}$")
    private const val NONCE_BYTES = 16

    private val json = Json { ignoreUnknownKeys = true }
    private val random = SecureRandom()
    private val lock = Any()

    private var running = false
    private val waiting = mutableListOf<(String?, Failure?) -> Unit>()
    private var lastFailure: Failure? = null
    private var failedAtNanos: Long? = null

    /** Runs [block] with the key, logs in with Mojang first when there is none. Callbacks run on any thread. */
    fun ensureKey(onFail: (Failure) -> Unit, block: (String) -> Unit) {
        SboKey.get().takeIf { it.isNotBlank() }?.let { return block(it) }
        var recent: Failure? = null
        var start = false
        synchronized(lock) {
            recent = lastFailure?.takeIf { failedAtNanos.let { it != null && System.nanoTime() - it < RETRY_AFTER_NANOS } }
            if (recent == null) {
                waiting += { s, failure -> if (s != null) block(s) else onFail(failure!!) }
                start = !running
                running = true
            }
        }
        recent?.let { return onFail(it) }
        if (start) login()
    }

    private fun done(key: String?, failure: Failure?) {
        val callbacks = synchronized(lock) {
            running = false
            lastFailure = failure
            if (failure != null) failedAtNanos = System.nanoTime()
            waiting.toList().also { waiting.clear() }
        }
        callbacks.forEach { it(key, failure) }
    }

    private fun fail(failure: Failure) {
        SBO.logger.warn("[SBO] Mojang login failed: ${failure.code} ${failure.message}")
        done(null, failure)
    }

    private fun login() {
        val account = Player.accountUuid()
        SboApi.post("/auth/mojang/start")
            .result { response ->
                val data = dataOf(response.body?.string().orEmpty()) ?: return@result
                val challenge = data["serverId"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { CHALLENGE.matches(it) }
                    ?: return@result fail(Failure(MOJANG_BUSY, KEY_FAILED_TEXT))
                val nonce = newNonce()
                if (!joinMojang(joinIdFor(challenge, nonce))) return@result fail(Failure(MOJANG_BUSY, KEY_FAILED_TEXT))
                finish(account, challenge, nonce)
            }
            .error { fail(Failure("NETWORK", it.message ?: "server not reachable")) }
    }

    private fun newNonce(): String = HexFormat.of().formatHex(ByteArray(NONCE_BYTES).also(random::nextBytes))

    /**
     * The id given to Mojang join. The own random nonce is mixed in, so the backend can never make it
     * equal to the login hash of a real Minecraft server. See GHSA-q654-wv75-cjxv.
     */
    private fun joinIdFor(challenge: String, nonce: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest("sbo-mojang-auth:$challenge:$nonce".toByteArray())
        return HexFormat.of().formatHex(digest)
    }

    private fun finish(account: String, challenge: String, nonce: String) {
        val body = buildJsonObject {
            put("name", SBO.mc.user.name)
            put("challenge", challenge)
            put("clientNonce", nonce)
        }
        SboApi.post("/auth/mojang/finish", body.toString())
            .result { response ->
                val data = dataOf(response.body?.string().orEmpty()) ?: return@result
                val key = data["key"]?.jsonPrimitive?.contentOrNull
                val uuid = data["uuid"]?.jsonPrimitive?.contentOrNull
                // Never take a key for another account, nor keep one after switching accounts
                if (key == null || uuid != account || Player.accountUuid() != account) {
                    return@result fail(Failure(MOJANG_BUSY, KEY_FAILED_TEXT))
                }
                if (SboKey.get() == key) return@result done(key, null)
                // The key is written before anyone waiting sends a request with it
                SBO.mc.execute {
                    if (!SboKey.set(key)) return@execute fail(Failure("STORAGE", "Could not save the SBO key on this PC."))
                    tell(SET_UP_TEXT)
                    done(key, null)
                }
            }
            .error { fail(Failure("NETWORK", it.message ?: "server not reachable")) }
    }

    /** Null after reporting the failure. */
    private fun dataOf(text: String): JsonObject? {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (root?.get("success")?.jsonPrimitive?.contentOrNull == "true") {
            return root["data"] as? JsonObject ?: JsonObject(emptyMap())
        }
        val error = root?.get("error") as? JsonObject
        val code = error?.get("code")?.jsonPrimitive?.contentOrNull
        val message = error?.get("message")?.jsonPrimitive?.contentOrNull.orEmpty()
        // A ban keeps its own text, everything else is "try again later"
        fail(if (code == "INVALID_KEY") Failure(code, message) else Failure(MOJANG_BUSY, KEY_FAILED_TEXT))
        return null
    }

    private fun joinMojang(serverId: String): Boolean = try {
        val user = SBO.mc.user
        SBO.mc.services().sessionService().joinServer(user.profileId, user.accessToken, serverId)
        true
    } catch (e: Exception) {
        SBO.logger.warn("[SBO] Mojang join failed: ${e.message}")
        false
    }

    private fun tell(text: String) {
        val gui = PartyFinderManager.listener
        if (gui != null) gui(true, text) else Chat.chat("§6[SBO] §a$text")
    }
}
