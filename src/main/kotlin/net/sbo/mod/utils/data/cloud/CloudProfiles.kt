package net.sbo.mod.utils.data.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.sbo.mod.utils.data.ProfileData

/**
 * Cloud Sync and the SkyBlock profiles (see ProfileData).
 *
 * CloudDiff compares and merges one tracker per file, value by value. So it gets the files the way they look for the
 * profile the player is on ([view]). The other profiles are merged as a whole afterwards ([rejoin]): a profile only one
 * side has is kept, one both sides have takes the side that counted more.
 */
internal object CloudProfiles {
    /**
     * The files as profile [id] sees them. A file from SBO 0.8 or older has no profiles: when [local] has them, its
     * version is shown instead, because loading such a file keeps the profiles of this PC anyway.
     */
    fun view(files: Map<String, String>, id: String, local: Map<String, String>? = null): Map<String, String> =
        files.mapValues { (file, text) ->
            when {
                ProfileData.isProfileFile(file) -> {
                    val tree = parse(text) ?: return@mapValues text
                    val localMine = local?.get(file)?.let(::parse)?.takeIf(ProfileData::hasProfiles)?.let { ProfileData.splitTree(it, id).first }
                    when {
                        // A profile this save does not have yet is as empty as a new one, an empty one here is no difference
                        ProfileData.hasProfiles(tree) && tree.getAsJsonObject("profiles").get(id) == null &&
                            localMine != null && ProfileData.isEmpty(file, localMine) -> localMine.toString()
                        ProfileData.hasProfiles(tree) -> ProfileData.splitTree(tree, id).first.toString()
                        local != null && local[file]?.let(::parse)?.let(ProfileData::hasProfiles) == true -> view(mapOf(file to local.getValue(file)), id).getValue(file)
                        else -> text
                    }
                }
                else -> text
            }
        }

    /** The merged [view] of profile [id] with the other profiles of [pc] and [cloud] put back. */
    fun rejoin(merged: Map<String, String>, pc: Map<String, String>, cloud: Map<String, String>, id: String): Map<String, String> =
        merged.mapValues { (file, text) ->
            when {
                ProfileData.isProfileFile(file) -> {
                    val mine = parse(text) ?: return@mapValues text
                    val others = mergeOthers(file, othersOf(pc[file], id), othersOf(cloud[file], id))
                    ProfileData.joinTree(id, mine, others).toString()
                }
                else -> text
            }
        }

    private fun othersOf(text: String?, id: String): Map<String, JsonObject> {
        val tree = text?.let(::parse) ?: return emptyMap()
        return if (ProfileData.hasProfiles(tree)) ProfileData.splitTree(tree, id).second else emptyMap()
    }

    private fun mergeOthers(file: String, pc: Map<String, JsonObject>, cloud: Map<String, JsonObject>): Map<String, JsonObject> =
        (pc.keys + cloud.keys).associateWith { key ->
            val mine = pc[key]
            val theirs = cloud[key]
            when {
                mine == null -> theirs!!
                theirs == null -> mine
                weight(file, theirs) > weight(file, mine) -> theirs
                else -> mine
            }
        }

    /**
     * How much a profile counted: its counters added up, for the past events how many there are. The drop counters have
     * nothing to add up, so this PC's ones win.
     */
    private fun weight(file: String, tree: JsonObject): Double {
        if (file.substringAfterLast('/') == ProfileData.PAST_EVENTS) return ((tree.get("events") as? JsonArray)?.size() ?: 0).toDouble()
        if (file.substringAfterLast('/') == ProfileData.HELMET) return ProfileData.helmetItems(tree)
        return listOf("items", "mobs").sumOf { part ->
            (tree.get(part) as? JsonObject)?.entrySet()?.sumOf { (_, value) -> number(value).coerceAtLeast(0.0) } ?: 0.0
        }
    }

    private fun number(element: JsonElement): Double =
        if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) element.asDouble else 0.0

    private fun parse(text: String): JsonObject? = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
}
