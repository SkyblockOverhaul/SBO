@file:CommonCode

package net.sbo.mod.utils.data.configs.partyfinder

import net.sbo.mod.utils.events.annotations.CommonCode
/**
 * A party the player wants to queue, also stored per (sub)category as the last used input.
 * [reqs] holds each requirement value as JSON text by stat id, e.g. `"tracking" to "50"`.
 */
data class PartyDraft(
    var partyType: String = "",
    var subType: String = "",
    var partySize: Int = 6,
    var note: String = "",
    var reqs: MutableMap<String, String> = mutableMapOf(),
    var options: MutableMap<String, String> = mutableMapOf(),
    // Places for other players
    var wantedRoles: MutableList<String> = mutableListOf(),
    // The leader's role, it gets its own place
    var ownRole: String? = null
) {
    /** Same key as `PartyTarget.key`. */
    val key: String get() = if (subType.isEmpty()) partyType else "$partyType/$subType"

    /** A copy that shares no list or map with this one. */
    fun deepCopy(): PartyDraft =
        copy(reqs = reqs.toMutableMap(), options = options.toMutableMap(), wantedRoles = wantedRoles.toMutableList())
}
