package net.sbo.mod.diana

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.Mannequin
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.ChatUtils.formattedString
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.game.World.isValidEntityInHub
import java.util.IdentityHashMap
import kotlin.math.hypot

/** Shared by glow, boxes, Lootshare and vanilla entity culling. All matching happens on the client tick. */
object DianaMobBodies {
    private val rare = IdentityHashMap<LivingEntity, RareMob>()
    internal val rareMobs: Map<LivingEntity, RareMob> get() = rare
    private val pending = IdentityHashMap<LivingEntity, Int>()
    private val bodies = IdentityHashMap<RemotePlayer, DianaBody<ArmorStand>>()
    private val bleeds = IdentityHashMap<ArmorStand, BleedCounter>()
    private val checkedNames = IdentityHashMap<ArmorStand, Component>()
    private var trackingBleeds = false
    private var level: ClientLevel? = null
    private var matching = false
    private val enabled get() = RareMobs.filterDianaGhosts || RareMobs.hideDianaGhosts

    private val otherNames = arrayOf("Minos Hunter", "Minos Champion", "Minotaur", "Harpy", "Cretan Bull",
        "Stranded Nymph", "Gaia Construct", "Siamese Lynx", "Bagheera", "Azrael")

    private fun typeOf(name: String): String? =
        RareMob.fromName(name)?.display ?: otherNames.firstOrNull { it in name }

    private fun identify(mob: LivingEntity): Boolean {
        val name = mob.name.string.removeFormatting()
        val type = RareMob.fromName(name)
        if (type != null) rare[mob] = type
        if (!matching || mob !is RemotePlayer) return type != null
        val label = type?.display ?: otherNames.firstOrNull { it in name } ?: return false
        bodies[mob] = DianaBody(mob.id, label, mob.tickCount)
        return true
    }

    fun load(entity: Entity) {
        if (entity !is RemotePlayer && entity !is Mannequin) return
        if (entity is RemotePlayer && entity.uuid.version() == 4) return
        if (!entity.isValidEntityInHub() || !matching && !RareMobs.HighlightRareMobs && !RareMobs.fadePlayersNearRareMobs && !RareMobs.hideRareMobDamage) return
        if (!identify(entity)) pending[entity] = entity.tickCount
    }

    fun unload(entity: Entity) {
        if (entity is ArmorStand) {
            bleeds.remove(entity)
            checkedNames.remove(entity)
            return
        }
        if (entity !is RemotePlayer && entity !is Mannequin) return
        pending.remove(entity)
        rare.remove(entity)
        bodies.remove(entity)
    }

    fun clear() {
        level = null
        matching = false
        pending.clear()
        rare.clear()
        bodies.clear()
        bleeds.clear()
        checkedNames.clear()
        trackingBleeds = false
    }

    /** Seed once on Hub entry or live enable. A body may have loaded before the tab list identified the Hub. */
    fun begin(world: ClientLevel) {
        val match = enabled
        if (!match && !RareMobs.HighlightRareMobs && !RareMobs.fadePlayersNearRareMobs && !RareMobs.hideRareMobDamage) {
            clear()
            return
        }
        val seedBodies = level !== world || match != matching
        if (seedBodies) {
            clear()
            level = world
            matching = match
        }
        val seedBleeds = RareMobs.hideDianaGhosts && !trackingBleeds
        trackingBleeds = RareMobs.hideDianaGhosts
        if (!trackingBleeds && (bleeds.isNotEmpty() || checkedNames.isNotEmpty())) {
            bleeds.clear()
            checkedNames.clear()
        }
        if (seedBodies || seedBleeds) {
            for (entity in world.entitiesForRendering()) {
                if (seedBodies) load(entity)
                if (seedBleeds && entity is ArmorStand) observeBleeds(entity)
            }
        }
        if (!matching && world.gameTime % 4L != 0L) return
        pending.entries.removeIf { (mob, start) ->
            !mob.isValidEntityInHub() || identify(mob) || mob.tickCount - start >= 20
        }
        rare.keys.removeIf { !it.isValidEntityInHub() }
        bodies.entries.removeIf { (mob, body) ->
            if (!mob.isValidEntityInHub()) return@removeIf true
            body.begin(mob.tickCount, mob.x, mob.y, mob.z, mob.health, mob.yRot, mob.xRot, mob.yHeadRot,
                mob.isPassenger || mob.isVehicle || mob.hurtTime > 0)
            false
        }
    }

    fun observe(stand: ArmorStand, name: String, kingHits: Boolean) {
        if (bodies.isEmpty()) return
        val type = if (kingHits) RareMob.KING.display else typeOf(name) ?: return
        DianaBody.match(bodies.values, type, stand, stand.id, stand.x, stand.y, stand.z)
    }

    // These counters are separate from the Minotaur's health stand. Never offer them to the body matcher.
    internal fun observeBleeds(stand: ArmorStand) {
        if (!trackingBleeds) return
        val name = stand.customName ?: return
        if (checkedNames[stand] === name) return
        checkedNames[stand] = name
        if (!BleedCounter.matches(name.string)) bleeds.remove(stand)
        else if (stand !in bleeds) bleeds[stand] = BleedCounter(stand.tickCount)
    }

    fun finish() {
        for ((mob, body) in bodies) {
            val wasHidden = body.hidden
            // Only start hiding a model close enough to expect its nametag.
            val canHide = RareMobs.hideDianaGhosts && mob.uuid.version() == 2 && mob.health >= 1000f &&
                mob.health > mob.maxHealth && (wasHidden || mob.distanceToSqr(mc.player ?: continue) <= 32.0 * 32.0)
            body.finish(canHide)
            // Once on transition, guard against an unrecognised health tag (late metadata, changed icon,
            // or a stand loaded before Hub detection). Never use an unverified tag for Lootshare.
            if (body.hidden && !wasHidden && nearby(mob).any {
                    val name = it.customName?.string ?: return@any false
                    body.type in name || '❤' in name || '♥' in name ||
                        body.type == RareMob.KING.display && DianaMobDetect.isKingHitPhase(name)
                }) body.vetoHide()
        }
        if (bleeds.isEmpty()) return
        bleeds.entries.removeIf { (stand, counter) ->
            if (!stand.isValidEntityInHub() || stand.customName == null) {
                checkedNames.remove(stand)
                return@removeIf true
            }
            val nearby = bodies.any { (mob, body) ->
                body.type == "Minotaur" && !body.hidden &&
                    BleedCounter.near(mob.x - stand.x, mob.y - stand.y, mob.z - stand.z)
            }
            counter.update(stand.tickCount, nearby)
            false
        }
    }

    private fun nearby(mob: RemotePlayer) =
        mob.level().getEntitiesOfClass(ArmorStand::class.java, mob.boundingBox.inflate(4.0, 5.0, 4.0))

    // Zero-health Harpies fail isValidEntityInHub. Wait for vanilla's death animation,
    // irrespective of how long the entity was alive. Hypixel pads the profile name.
    internal fun isFallenHarpy(deathTime: Int, health: Float, uuidVersion: Int, name: String): Boolean =
        deathTime >= 20 && health <= 0f && uuidVersion == 2 && name.trim() == "Harpy"

    @JvmStatic
    fun shouldHide(mob: RemotePlayer): Boolean {
        if (mob.deathTime > 0 && isFallenHarpy(mob.deathTime, mob.health, mob.uuid.version(), mob.gameProfile.name)) {
            return RareMobs.hideDianaGhosts && World.isInHub()
        }
        return bodies.isNotEmpty() && RareMobs.hideDianaGhosts && World.isInHub() && bodies[mob]?.hidden == true
    }

    @JvmStatic
    fun shouldHide(stand: ArmorStand): Boolean {
        if (!trackingBleeds || !RareMobs.hideDianaGhosts || !World.isInHub() || stand.customName == null) return false
        // A counter can first appear long after DianaMobDetect stops polling a new stand.
        // Only parse a changed component. Proximity and the grace period still run on ticks.
        observeBleeds(stand)
        return bleeds[stand]?.hidden == true
    }

    internal fun debugBleeds(stand: ArmorStand): String {
        val counter = bleeds[stand]
        return "hide=${RareMobs.hideDianaGhosts} tracked=${counter != null} hidden=${counter?.hidden == true} " +
            "ticksWithoutMinotaur=${counter?.missingTicks ?: "unknown"}"
    }

    fun skipVisuals(entity: Entity): Boolean {
        if (entity !is RemotePlayer) return false
        val body = bodies[entity] ?: return false
        return RareMobs.filterDianaGhosts && body.suspect || RareMobs.hideDianaGhosts && body.hidden
    }

    internal fun filteredBody(mob: LivingEntity): DianaBody<ArmorStand>? =
        if (RareMobs.filterDianaGhosts && mob is RemotePlayer) bodies[mob] else null

    internal fun debug(mob: RemotePlayer): String {
        val body = bodies[mob]
        val stands = nearby(mob).sortedBy { it.distanceToSqr(mob) }
        val nearest = stands.firstOrNull { typeOf(it.customName?.string.orEmpty()) == typeOf(mob.name.string) }
        return buildString {
            append("filter=${RareMobs.filterDianaGhosts} hide=${RareMobs.hideDianaGhosts} hidden=${shouldHide(mob)} ")
            if (body == null) append("untracked ")
            else {
                append("type=${body.type} suspect=${body.suspect} matched=${body.stand?.id} ")
                append("ticksSinceMove=${body.movementAge} ticksSinceHealthChange=${body.healthAge} ")
                append("idleTicks=${body.idleAge} ticksSinceMatch=${body.matchAge ?: "never"} missingTicks=${body.missingAge} ")
            }
            append("nearestSameType=${nearest?.id} nearbyArmorStands=")
            append(stands.joinToString(prefix = "[", postfix = "]") {
                "#${it.id} idDiff=${it.id - mob.id} dxz=${hypot(it.x - mob.x, it.z - mob.z)} dy=${it.y - mob.y} name=${it.customName?.formattedString()}§e"
            })
        }
    }

    fun isDianaPlayer(mob: RemotePlayer) = mob.uuid.version() != 4 && typeOf(mob.name.string) != null
}
