package net.sbo.mod.utils.data

import net.minecraft.network.chat.Component
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.ChatUtils.formattedString
import java.util.concurrent.TimeUnit

/** One SkyBlock server at a time. Only an ID packet can confirm a profile. */
internal class ProfileLookup(private val onReset: (server: String?, profileName: String?) -> Unit = { _, _ -> }) {
    private companion object {
        val idLine = Regex("""Profile ID: ([0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12})""", RegexOption.IGNORE_CASE)
        // Use the label's colour, even when the UUID has a different style.
        val grayLabel = Regex("""^(?:\s|§.)*§[78](?:\s|§[k-o])*Profile ID:""", RegexOption.IGNORE_CASE)
        val nameLine = Regex("""(?:You are playing on profile|Your profile was changed to): (\w+)(?: \(.+\))?""")
        val delay = TimeUnit.SECONDS.toNanos(5)
        val tabDelay = TimeUnit.SECONDS.toNanos(1)
        /** A reply missing for this long is lost and no longer counts as outstanding. */
        val replyLifetime = TimeUnit.SECONDS.toNanos(30)
        const val BUTTON = "CLICK THIS TO SUGGEST IT IN CHAT"
    }

    var wireId: String? = null
        private set
    var id: String? = null
        private set
    var name: String? = null
        private set
    var revision = 0
        private set
    private var server: String? = null
    private var lookupAt = 0L
    private var attempts = 0
    private var tabReady = 0L
    private var replyUntil: Long? = null
    private var expected = 0
    // The send times of the outstanding requests, oldest first.
    // The retry delay allows another send but cannot prove a missing reply was dropped, only replyLifetime does.
    // Keep each line separate so a late button cannot be claimed by a new request.
    private val pending = Array(3) { ArrayDeque<Long>() }
    private val external = BooleanArray(3)
    private var staleIds = 0
    private var candidate: String? = null
    private var confirmations = 0
    private var pendingHide: Component? = null

    fun location(next: String?, now: Long) {
        if (next != null && server == next) return
        server = next
        reset(null, now)
    }

    private fun reset(profileName: String?, now: Long) {
        expireReplies(now)
        // A transfer invalidates the ID, not ownership of the remaining chat lines.
        invalidateReplies()
        pendingHide = null
        revision++
        id = null
        wireId = null
        name = profileName
        lookupAt = now + delay
        tabReady = now + tabDelay
        attempts = 0
        onReset(server, profileName)
    }

    private fun invalidateReplies() {
        staleIds = pending[0].size
        candidate = null
        confirmations = 0
    }

    /** Drops requests whose reply never came, so a lost one cannot affect every later lobby. */
    private fun expireReplies(now: Long) {
        for (i in pending.indices) {
            val times = pending[i]
            while (times.isNotEmpty() && now - times.first() >= replyLifetime) {
                times.removeFirst()
                if (i == 0 && staleIds > 0) staleIds--
                if (times.isEmpty()) external[i] = false
            }
        }
    }

    fun disconnect(now: Long) {
        pending.forEach { it.clear() }
        external.fill(false)
        expected = 0
        replyUntil = null
        location(null, now)
    }

    /** Ignore the old lobby's cached tab line. A name alone never selects a stored profile. */
    fun observeTab(tab: String?, now: Long) {
        if (server == null || now - tabReady < 0) return
        val value = tab?.removeFormatting()?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() } ?: return
        val previousName = name
        if (previousName != null && value != previousName) reset(value, now)
        name = value
    }

    fun shouldRequest(now: Long): Boolean {
        expireReplies(now)
        if (server == null || id != null || attempts >= maxOf(2, staleIds + 1) || now - lookupAt < 0) return false
        attempts++
        lookupAt = now + delay
        return true
    }

    // There is no request ID on a chat reply. Never suppress overlapping requests.
    fun outgoing(ours: Boolean, now: Long) {
        expireReplies(now)
        if (!ours) external.fill(true)
        expected = if (ours && replyUntil?.let { now - it < 0 } != true) 1 else 0
        for (times in pending) times.addLast(now)
        pendingHide = null
        replyUntil = now + delay
        lookupAt = now + delay
    }

    // Identify the original packet here. Only suppress its display after Fabric has delivered it.
    // Another mod can cancel delivery, so each new packet replaces any unconsumed decision.
    fun observePacket(component: Component, now: Long) {
        pendingHide = if (message(component.string, now, component)) component else null
    }

    fun consumeHiddenReply(component: Component): Boolean {
        if (component !== pendingHide) return false
        pendingHide = null
        return true
    }

    private fun consumeLine(line: Int, now: Long): Boolean {
        val index = line - 1
        // Even the last outstanding copy could be external. Only later requests can hide it.
        val ambiguous = external[index]
        if (pending[index].removeFirstOrNull() != null && pending[index].isEmpty()) external[index] = false
        val ordered = expected == line && replyUntil?.let { now - it < 0 } == true
        if (pending.all { it.isEmpty() }) replyUntil = null
        if (ambiguous && line != expected) return false
        expected = if (ordered && line < 3) line + 1 else 0
        return ordered && !ambiguous
    }

    // Replies carry no request token. If an old request was lost, repeated evidence
    // can still establish the current ID once it exceeds the number of possible old IDs.
    private fun acceptId(key: String): Boolean {
        if (staleIds == 0) return true
        if (candidate != key) {
            candidate = key
            confirmations = 0
        }
        val confirmed = ++confirmations > staleIds
        if (pending[0].size < staleIds) {
            staleIds = pending[0].size
            confirmations = 0
        }
        return confirmed
    }

    /** Returns true only for a line belonging to SBO's own ordered three-line reply. */
    fun message(raw: String, now: Long, component: Component? = null): Boolean {
        expireReplies(now)
        if (server == null && pending.all { it.isEmpty() }) return false
        val text = raw.removeFormatting().trim()
        if (!text.startsWith("Profile ID:", true) && !text.startsWith("You") && !text.startsWith(BUTTON)) return false
        return when (text) {
            "$BUTTON [DASHES]" -> consumeLine(2, now)
            "$BUTTON [NO DASHES]" -> consumeLine(3, now)
            else -> {
                val received = idLine.matchEntire(text)?.groupValues?.get(1)
                if (received == null) {
                    if (server == null) return false
                    val announced = nameLine.matchEntire(text)?.groupValues?.get(1) ?: return false
                    val previousName = name
                    if (text.startsWith("Your profile was changed") || previousName != null && announced != previousName) {
                        reset(announced, now)
                    }
                    name = announced
                    return false
                }
                // Hypixel announces the profile in gray. A command's yellow reply may still
                // be in flight, including one from the previous lobby. Keep both guards intact.
                val announcement = grayLabel.containsMatchIn(component?.formattedString() ?: raw)
                val key = received.replace("-", "").lowercase()
                val hide = !announcement && consumeLine(1, now)
                if (!announcement && !acceptId(key) || server == null) return hide
                val previousId = id
                if (previousId != null && previousId != key) {
                    invalidateReplies()
                    revision++
                    name = null
                    tabReady = now + tabDelay
                }
                wireId = received
                id = key
                hide
            }
        }
    }
}
