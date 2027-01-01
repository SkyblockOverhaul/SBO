package net.sbo.mod.diana.achievements

import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.RunicMobs
import java.util.concurrent.TimeUnit

/** The server can despawn the Gaia or move the player before the death message arrives. */
internal class RunicGaiaDeath {
    val deathMessage = Regex(
        """^\s*☠ (?:You were|(?<player>[A-Za-z0-9_]{1,16}) was) (?:killed|slain) by (?:[A-Za-z]+ )*Gaia Construct[.!]?\s*$"""
    )
    private var runicAt: Long? = null
    private var otherAt: Long? = null

    fun observe(name: String, distanceSq: Double, now: Long) {
        if (distanceSq > 16.0 * 16.0 || CommonMob.GAIA_CONSTRUCT.display !in name) return
        if (RunicMobs.fromName(name) == true) runicAt = now else otherAt = now
    }

    fun wasRunic(match: MatchResult, playerName: String, now: Long): Boolean {
        val victim = match.groups["player"]?.value
        if (victim != null && !victim.equals(playerName, ignoreCase = true)) return false

        // Without an explicit modifier, a nearby normal Gaia makes the killer ambiguous.
        fun recent(at: Long?) = at != null && now - at in 0..TimeUnit.SECONDS.toNanos(1)
        val killer = match.value.substringAfter(" by ")
        val runic = "Runic" in killer.split(' ') || recent(runicAt) && !recent(otherAt)
        clear()
        return runic
    }

    fun clear() {
        runicAt = null
        otherAt = null
    }
}
