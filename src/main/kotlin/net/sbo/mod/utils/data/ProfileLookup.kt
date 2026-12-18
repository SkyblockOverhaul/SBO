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
    private var awaitingId = false
    private var staleUntil: Long? = null
    private var pendingHide: Component? = null

    fun location(next: String?, now: Long) {
        if (next != null && server == next) return
        server = next
        reset(null, now)
    }

    private fun reset(profileName: String?, now: Long) {
        // A response to an old request can arrive after the location packet. Leave it visible
        // and wait for fresh evidence instead of switching the data files to the old profile.
        if (awaitingId) staleUntil = replyUntil
        if (server == null) staleUntil = null
        awaitingId = false
        pendingHide = null
        revision++
        id = null
        wireId = null
        name = profileName
        lookupAt = now + delay
        tabReady = now + tabDelay
        attempts = 0
        replyUntil = null
        expected = 0
        onReset(server, profileName)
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
        if (server == null || id != null || attempts >= 2 || now - lookupAt < 0) return false
        attempts++
        lookupAt = now + delay
        return true
    }

    // There is no request ID on a chat reply. Never suppress overlapping requests.
    fun outgoing(ours: Boolean, now: Long) {
        if (server == null) return
        expected = if (ours && replyUntil?.let { now - it < 0 } != true) 1 else 0
        awaitingId = true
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

    /** Returns true only for a line belonging to SBO's own ordered three-line reply. */
    fun message(raw: String, now: Long, component: Component? = null): Boolean {
        if (server == null) return false
        val text = raw.removeFormatting().trim()
        if (!text.startsWith("Profile ID:", true) && !text.startsWith("You") && !text.startsWith(BUTTON)) return false
        val line = when (text) {
            "$BUTTON [DASHES]" -> 2
            "$BUTTON [NO DASHES]" -> 3
            else -> {
                val received = idLine.matchEntire(text)?.groupValues?.get(1)
                if (received == null) {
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
                if (!announcement) {
                    if (staleUntil?.let { now - it < 0 } == true) return false
                    awaitingId = false
                }
                val key = received.replace("-", "").lowercase()
                val previousId = id
                if (previousId != null && previousId != key) {
                    revision++
                    name = null
                    tabReady = now + tabDelay
                }
                wireId = received
                id = key
                if (announcement) return false
                1
            }
        }
        val hide = expected == line && replyUntil?.let { now - it < 0 } == true
        expected = if (hide && line < 3) line + 1 else 0
        if (line == 3) replyUntil = null
        return hide
    }
}
