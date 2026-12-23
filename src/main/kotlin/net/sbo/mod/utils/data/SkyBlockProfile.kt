package net.sbo.mod.utils.data

import net.minecraft.network.Connection
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.burrows.DianaChainPersistence
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.ScoreBoard
import net.sbo.mod.utils.game.TabList

/** Identify the profile before chat filters run, independently of which mod requested it. */
@SboModule
object SkyBlockProfile {
    private val lookup = ProfileLookup { server, name ->
        request = null
        if (server == null) DianaChainPersistence.disconnect()
        else DianaChainPersistence.awaitingProfile(isolate = name != null, name = name)
    }
    private var request: ServerboundChatCommandPacket? = null
    internal val id get() = lookup.id

    /**
     * The symbol Bingo (Ⓑ) and Stranded (☀) profiles have after their name in the tab list ("Profile: Zucchini Ⓑ")
     * and after the sidebar title ("SKYBLOCK Ⓑ"), in changing colours. Hypixel's chat lines don't show it.
     */
    private val sideProfileMark = Regex("[Ⓑ☀]")
    /** How long SBO waits for the tab list to name the profile before it goes by the sidebar title. */
    private const val PROFILE_KIND_WAIT_TICKS = 20 * 10

    fun init() {
        Register.onTick(5) {
            if (!HypixelModApi.isOnHypixel || !HypixelModApi.isOnSkyblock) return@onTick
            val connection = mc.connection ?: return@onTick
            val now = System.nanoTime()
            val previous = lookup.name
            lookup.observeTab(TabList.findInfo("Profile: "), now)
            if (previous != lookup.name) rememberName()
            if (lookup.shouldRequest(now)) {
                val packet = ServerboundChatCommandPacket("profileid")
                request = packet
                connection.send(packet)
            }
        }
    }

    internal fun location(server: String?) {
        lookup.location(server, System.nanoTime())
    }

    internal fun disconnect() {
        lookup.disconnect(System.nanoTime())
    }

    fun outgoing(connection: Connection, packet: Packet<*>) {
        mc.execute {
            if (mc.connection?.connection !== connection) return@execute
            lookup.outgoing(packet === request, System.nanoTime())
            request = null
        }
    }

    fun consumeHiddenReply(message: Component) = lookup.consumeHiddenReply(message)

    fun onMessage(message: Component) {
        if (!HypixelModApi.isOnHypixel) return
        val previous = lookup.id
        val oldName = lookup.name
        lookup.observePacket(message, System.nanoTime())
        val key = lookup.id ?: return
        if (previous != key || oldName != lookup.name) rememberName()
        if (previous != key) {
            DataManager.switchProfile(key, takesOldData = null)
            if (ProfileData.current != key) return
            DianaChainPersistence.onProfile()
            whenKindKnown(lookup.name) { side ->
                if (ProfileData.current == key) DataManager.switchProfile(key, takesOldData = !side)
            }
            CloudSync.onSkyBlockProfile()
            OwnStats.onProfile(key, requireNotNull(lookup.wireId))
        }
    }

    private fun rememberName() {
        val key = lookup.id ?: return
        val name = lookup.name ?: return
        DataManager.rememberProfileName(key, name)
    }

    /**
     * Calls [callback] with whether the profile Hypixel just named [name] is a Bingo or Stranded one: once the tab list
     * names it, a tab line of the server before doesn't count. Without that line (players can hide it) after a while
     * by the sidebar title.
     */
    private fun whenKindKnown(name: String?, callback: (side: Boolean) -> Unit) {
        val revision = lookup.revision
        var waited = 0
        Register.onTick(5) { unregister ->
            if (revision != lookup.revision) {
                unregister()
                return@onTick
            }
            waited += 5
            val tab = TabList.findInfo("Profile: ")?.removeFormatting()
            when {
                tab != null && (name == null || tab.startsWith(name)) -> callback(sideProfileMark.containsMatchIn(tab))
                waited >= PROFILE_KIND_WAIT_TICKS -> callback(sideProfileMark.containsMatchIn(ScoreBoard.getTitle().removeFormatting()))
                else -> return@onTick
            }
            unregister()
        }
    }
}
