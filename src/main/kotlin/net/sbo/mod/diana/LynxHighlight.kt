package net.sbo.mod.diana

import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.feline.Cat
import net.minecraft.world.phys.AABB
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.entity.EntityUnloadEvent
import net.sbo.mod.utils.events.impl.packets.ParticleReceiveEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.game.World.isValidEntityInHub
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

/**
 * Finds the Siamese Lynx that can be hit. Only one of the two cats takes damage at a time, the server shows angry
 * villager particles above that one and moves them to the other cat after every hit. [RareMobHighlight] makes it glow.
 */
@SboModule
object LynxHighlight {
    /** How long a cat counts as hittable after its last particle, for when the particles just stop. */
    private val EXPIRE_NS = TimeUnit.SECONDS.toNanos(1L)
    /** How far a particle can be from the middle of its cat, sideways and up or down. */
    private const val MAX_SIDEWAYS = 1.5
    private const val MAX_HEIGHT = 3.0
    /** Two cats whose distances to a particle differ by less than this are too close to tell apart. */
    private const val MARGIN = 0.2
    /** A particle on one cat ends the highlight of cats this close to it. Cats farther away can be another pair. */
    private const val TWIN_RANGE = 8.0

    /** The cats that can be hit, with the time of their last particle. */
    private val hittable = mutableMapOf<Cat, Long>()

    fun init() {
        Register.onTick(4) {
            if (hittable.isEmpty()) return@onTick
            val now = System.nanoTime()
            hittable.entries.removeIf { (cat, seen) ->
                !RareMobs.highlightLynx || now - seen > EXPIRE_NS || !cat.isValidEntityInHub()
            }
        }
    }

    internal val hittableCats: Set<Cat> get() = hittable.keys

    fun isHittable(entity: Entity): Boolean =
        hittable.isNotEmpty() && entity is Cat && RareMobs.highlightLynx && entity.isAlive && entity in hittable

    @SboEvent
    fun onParticleReceive(event: ParticleReceiveEvent) {
        val packet = event.packet
        if (packet.particle.type != ParticleTypes.ANGRY_VILLAGER) return
        if (!RareMobs.highlightLynx || !World.isInHub()) return

        val cat = findCat(packet.x, packet.y, packet.z) ?: return
        hittable.keys.removeIf { it !== cat && it.distanceToSqr(cat) <= TWIN_RANGE * TWIN_RANGE }
        hittable[cat] = System.nanoTime()
    }

    @SboEvent
    fun onEntityUnload(event: EntityUnloadEvent) {
        if (hittable.isNotEmpty()) hittable.remove(event.entity)
    }

    /** The particles of this packet are cats ones and the player hides them. */
    @JvmStatic
    fun isParticleHidden(packet: ClientboundLevelParticlesPacket): Boolean {
        if (!RareMobs.hideLynxParticles || packet.particle.type != ParticleTypes.ANGRY_VILLAGER) return false
        return World.isInHub() && catsAt(packet.x, packet.y, packet.z).isNotEmpty()
    }

    /** The cat a particle belongs to, null when there is none or two cats are too close to tell apart. */
    private fun findCat(x: Double, y: Double, z: Double): Cat? {
        val cats = catsAt(x, y, z)
        val nearest = cats.firstOrNull() ?: return null
        if (cats.size > 1 && cats[1].second - nearest.second < MARGIN) return null
        return nearest.first
    }

    /** The cats a particle can belong to, with how far each is from it sideways, nearest first. */
    private fun catsAt(x: Double, y: Double, z: Double): List<Pair<Cat, Double>> {
        val level = mc.level ?: return emptyList()
        // A wider box than needed: it checks where the cats are drawn, which lags behind where the server has them
        val area = AABB(x, y, z, x, y, z).inflate(MAX_HEIGHT + 1.0)
        return level.getEntitiesOfClass(Cat::class.java, area) { it.isValidEntityInHub() }
            .mapNotNull { cat ->
                // Where the server last said the cat is, the particles are placed by that
                val pos = cat.positionCodec.base
                val sideways = hypot(pos.x - x, pos.z - z)
                if (sideways > MAX_SIDEWAYS || y - pos.y !in -MAX_HEIGHT..MAX_HEIGHT) null else cat to sideways
            }
            .sortedBy { it.second }
    }
}
