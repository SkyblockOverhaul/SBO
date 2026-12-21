package net.sbo.mod.utils

import it.unimi.dsi.fastutil.objects.Object2IntMaps
import net.azureaaron.hmapi.data.error.ModApiErrorReason
import net.azureaaron.hmapi.data.server.Environment
import net.azureaaron.hmapi.events.HypixelPacketEvents
import net.azureaaron.hmapi.network.HypixelNetworking
import net.azureaaron.hmapi.network.packet.s2c.ErrorS2CPacket
import net.azureaaron.hmapi.network.packet.s2c.HelloS2CPacket
import net.azureaaron.hmapi.network.packet.s2c.HypixelS2CPacket
import net.azureaaron.hmapi.network.packet.v1.s2c.LocationUpdateS2CPacket
import net.azureaaron.hmapi.network.packet.v2.s2c.PartyInfoS2CPacket
import net.sbo.mod.SBO.mc
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.utils.data.AlphaData
import net.sbo.mod.utils.data.SkyBlockProfile
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.TickScheduler
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object HypixelModApi {
    var isOnHypixel: Boolean = false
    /** On the Alpha Network (or another non-production Hypixel server), where profiles are copies. */
    var isAlpha: Boolean = false
        private set
    /** On a SkyBlock server. Comes from the Hypixel location packet so the scoreboard of a lobby can not make it wrong. */
    var isOnSkyblock: Boolean = false
        private set
    private var isLeader: Boolean = false
    private var isInParty: Boolean = false
    private var partyMembers: List<String> = emptyList()
    // Party role per member uuid without dashes: LEADER, MODERATOR or MEMBER
    private var partyRoles: Map<String, String> = emptyMap()
    private var mode: String = ""
    /** SkyBlock island the player is on, e.g. hub or crimson_isle. Empty outside SkyBlock. */
    val island: String get() = if (isOnSkyblock) mode else ""
    /** In a Kuudra or dungeon run. */
    val inInstance: Boolean get() = mode == KUUDRA_MODE || mode == DUNGEON_MODE
    // Hypixel's names for the modes, Kuudra's Hollow is the instanced one
    private const val KUUDRA_MODE = "instanced"
    private const val DUNGEON_MODE = "dungeon"

    // listeners
    private val partyInfoListeners = mutableListOf<(isInParty: Boolean, isLeader: Boolean, members: List<String>) -> Unit>()
    private val errorListeners = mutableListOf<(packet: ErrorS2CPacket) -> Unit>()
    private val locationListeners = mutableListOf<() -> Unit>()

    // Hypixel refuses party requests that follow within about 2 seconds, and requests of other mods count towards that too
    private const val PARTY_INFO_SPACING_MS = 5000L
    private val partyInfoRequests = SpacedRequests(
        PARTY_INFO_SPACING_MS, System::currentTimeMillis, { delayMs, action -> TickScheduler.sleep(delayMs, action) }, ::writePartyInfoPacket
    )

    fun init() {
        // Hypixel only sends the location to mods that subscribe to it
        HypixelNetworking.registerToEvents(Object2IntMaps.singleton(LocationUpdateS2CPacket.ID, 1))
        HypixelPacketEvents.HELLO.register(::handlePacket)
        HypixelPacketEvents.PARTY_INFO.register(::handlePacket)
        HypixelPacketEvents.LOCATION_UPDATE.register(::handlePacket)
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        event.mc.execute { SkyBlockProfile.location(null) }
        isOnHypixel = false
        if (isAlpha) {
            isAlpha = false
            AlphaData.check()
        }
        isOnSkyblock = false
        isLeader = false
        isInParty = false
        partyMembers = emptyList()
        partyRoles = emptyMap()
        mode = ""
    }

    private fun handlePacket(packet: HypixelS2CPacket) {
        when (packet) {
            is HelloS2CPacket -> onHelloPacket(packet)
            is LocationUpdateS2CPacket -> onLocationUpdatePacket(packet)
            is PartyInfoS2CPacket -> onPartyInfoPacket(packet)
            is ErrorS2CPacket -> onErrorPacket(packet)
            else -> {}
        }
    }

    private fun onLocationUpdatePacket(packet: LocationUpdateS2CPacket) {
        isOnSkyblock = packet.serverType.orElse("") == "SKYBLOCK"
        mode = packet.mode.orElse(null) ?: ""
        val server = packet.serverName.takeIf { isOnSkyblock }
        mc.execute {
            SkyBlockProfile.location(server)
            locationListeners.forEach { it() }
        }
    }

    private fun onHelloPacket(packet: HelloS2CPacket) {
        isOnHypixel = true
        val alpha = packet.environment() != Environment.PRODUCTION
        if (alpha != isAlpha) {
            isAlpha = alpha
            AlphaData.check()
        }
        sendPartyInfoPacket()
    }

    private fun onPartyInfoPacket(packet: PartyInfoS2CPacket) {
        partyInfoRequests.answered()
        this.isInParty = packet.inParty
        partyRoles = packet.members?.entries?.associate { (uuid, role) -> uuid.toString().replace("-", "") to role.toString() }.orEmpty()

        val membersList = packet.members?.asSequence()?.map { it.key.toString() }?.toMutableList() ?: mutableListOf()
        if (isInParty) {
            val leaderUUID = packet.members?.entries?.find { it.value.toString() == "LEADER" }?.key.toString()

            membersList.remove(leaderUUID)
            membersList.add(0, leaderUUID)

            this.isLeader = packet.members?.get(Player.getUUID())?.toString() == "LEADER"
        } else {
            this.isLeader = true
            membersList.add(Player.getUUIDString())
        }
        this.partyMembers = membersList

        partyInfoListeners.forEach { listener ->
            listener(this.isInParty, this.isLeader, this.partyMembers)
        }
    }

    /** LEADER, MODERATOR or MEMBER from the last party packet, null when unknown. */
    fun partyRole(uuid: String): String? = partyRoles[uuid.replace("-", "")]

    /** After a promotion or demotion, until the next party packet confirms it. */
    fun markRole(uuid: String, role: String) {
        partyRoles = partyRoles + (uuid.replace("-", "") to role)
    }

    fun onPartyInfo(listener: (isInParty: Boolean, isLeader: Boolean, members: List<String>) -> Unit) {
        partyInfoListeners.add(listener)
    }

    private fun onErrorPacket(packet: ErrorS2CPacket) {
        if (packet.type() == LocationUpdateS2CPacket.ID) {
            mc.execute { SkyBlockProfile.location(null) }
            isOnSkyblock = false
            mode = ""
        }

        // The retry only costs the player a short wait, so the first refusal is not shown in chat
        if (packet.type() == PartyInfoS2CPacket.ID && packet.reason() == ModApiErrorReason.RATE_LIMITED && partyInfoRequests.refused()) return

        errorListeners.forEach { listener ->
            listener(packet)
        }
    }

    fun onError(listener: (packet: ErrorS2CPacket) -> Unit) {
        errorListeners.add(listener)
    }

    fun onLocation(listener: () -> Unit) {
        locationListeners.add(listener)
    }

    fun sendPartyInfoPacket(createParty: Boolean = false) {
        if (isOnHypixel) {
            if (createParty) PartyFinderManager.creatingParty = true
            partyInfoRequests.request()
        } else {
            PartyFinderManager.creatingParty = false
            Chat.chat("§6[SBO] §eYou are not on Hypixel. You can only use this feature on Hypixel. Relog or restart your game if you believe this to be in error.")
        }
    }

    // A waiting request can outlive the connection
    private fun writePartyInfoPacket() {
        try {
            if (isOnHypixel) HypixelNetworking.sendPartyInfoC2SPacket(2) else PartyFinderManager.creatingParty = false
        } catch (_: Exception) {
            PartyFinderManager.creatingParty = false
        }
    }
}
