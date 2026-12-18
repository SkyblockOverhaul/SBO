package net.sbo.mod.utils.data

import com.google.gson.Gson
import com.google.gson.JsonElement

/**
 * Keeps saving and the Archfiend Helmet's counting apart. The save thread reads the same objects the client thread
 * counts in, a map that grows meanwhile would break the save.
 */
internal object TrackerLock {
    fun <T> change(block: () -> T): T = synchronized(this) { block() }

    fun toJson(gson: Gson, data: Any): JsonElement = synchronized(this) { gson.toJsonTree(data) }
}
