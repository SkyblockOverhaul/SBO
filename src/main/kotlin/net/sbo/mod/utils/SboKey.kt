package net.sbo.mod.utils

import net.sbo.mod.utils.data.DataManager.sboData
import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.data.cloud.CloudSync

// Saved in <game dir>/.sbo/sbo-auth.json
object SboKey {
    private val store = LocalStore("sbo-auth.json")

    fun get(): String {
        migrateLegacy()
        return store[Player.accountUuid()].orEmpty()
    }

    fun set(key: String): Boolean {
        if (!store.update(Player.accountUuid(), key)) return false
        CloudSync.onSboKeySet()
        return true
    }

    fun clear(): Boolean = store.update(Player.accountUuid(), null)

    private fun migrateLegacy() {
        if (sboData.sboKey.isBlank()) return
        val uuid = Player.accountUuid()
        if (store[uuid] == null && !store.update(uuid, sboData.sboKey)) return
        sboData.sboKey = ""
        sboData.save()
    }
}
