package net.sbo.mod.diana

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.EntityAttachment
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.game.World.isValidEntityInHub
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.EntityHitEvent
import net.sbo.mod.utils.events.impl.entity.EntityLoadEvent
import net.sbo.mod.utils.events.impl.entity.EntityUnloadEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.render.RenderUtils3D
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import java.util.concurrent.TimeUnit
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.events.TickScheduler.sleep

private val NAME_CHECK_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(1L)
private val ATTACK_WINDOW_NS = TimeUnit.MILLISECONDS.toNanos(900L)

/**
 * Shows "Lootshared" above rare Diana mobs while in a party: gray and struck through until you dealt
 * enough damage for loot share (1% of the mob's max HP), aqua after that. Mobs you spawned yourself are skipped.
 *
 * Damage is counted from the damage splash armor stands that appear right after you hit the mob, like Skysoft does.
 * Only melee hits count, each one is matched to the first splash after it.
 *
 * The label follows the real mob entity at its interpolated render position instead of the name armor stand,
 * so it does not lag behind when the mob moves. Only its height comes from the name stand, smoothed over time.
 */
object LootshareDisplay : LevelRenderEvents.CollectSubmits {
    const val DEFAULT_TEXT = "Lootshare Secured"
    /** Ends every lootshare message, whatever text it has, so [LootshareParty] knows who lootshared. */
    const val MARKER = "[SBO-LS]"

    private const val LOOTSHARE_DAMAGE_FRACTION = 0.01
    private const val NAME_STAND_MAX_ID_OFFSET = 5
    private const val NAME_STAND_MAX_DISTANCE_SQ = 6.0 * 6.0
    private const val SPLASH_MAX_DISTANCE_SQ = 5.0 * 5.0
    private const val OWN_SPAWN_MAX_DISTANCE_SQ = 20.0 * 20.0
    private const val LABEL_HEIGHT_SMOOTHING = 0.1
    private const val LABEL_GAP = 0.03
    // Where vanilla puts a name tag on top of an entity, used until the name stand is found
    private const val DEFAULT_NAME_TAG_HEIGHT = 0.5
    private val OWN_SPAWN_WINDOW_NS = TimeUnit.SECONDS.toNanos(5L)
    private val RESPAWN_WINDOW_NS = TimeUnit.SECONDS.toNanos(3L)
    private const val RESPAWN_MAX_DISTANCE_SQ = 8.0 * 8.0

    private val healthRegex = """([0-9.,]+[KMB]?)/([0-9.,]+[KMB]?)❤""".toRegex()
    // Adapted from https://github.com/Akinsoft/Skysoft/blob/main/src/main/kotlin/com/skysoft/features/combat/DamageSplashText.kt
    private val damageSplashRegex = """^[✧✯]?([0-9.]+[KMBkmb]?)[⚔+✧❤♞☄✷ﬗ✯]*$""".toRegex()

    private val notLootshared: Component = Component.literal("Lootshared").withStyle { it.withColor(0xAAAAAA).withStrikethrough(true) }
    private val lootshared: Component = Component.literal("Lootshared").withStyle { it.withColor(0x55FFFF) }

    /** Your melee hits on one mob and the damage of the splashes matched to them. */
    internal class MeleeDamage {
        var total = 0.0
            private set
        var deathConfirmed = false
            private set
        private var reportConsumed = false
        private val hits = ArrayDeque<Long>()

        fun recordHit(now: Long) {
            if (!deathConfirmed) hits.addLast(now)
        }

        fun confirmDeath() {
            deathConfirmed = true
        }

        fun hasHitFor(loadNanos: Long): Boolean = hits.any { loadNanos - it in 0..ATTACK_WINDOW_NS }

        fun matchSplash(loadNanos: Long, amount: Double): Boolean {
            val hit = hits.firstOrNull { loadNanos - it in 0..ATTACK_WINDOW_NS } ?: return false
            hits.remove(hit)
            total += amount
            return true
        }

        /**
         * The damage dealt once the mob died and every hit had its time to get a splash. A splash can spawn at the end
         * of the attack window and get its name a second later.
         */
        fun takeDeathTotal(now: Long): Double? {
            while (hits.isNotEmpty() && now - hits.first() > ATTACK_WINDOW_NS + NAME_CHECK_TIMEOUT_NS) hits.removeFirst()
            if (!deathConfirmed || reportConsumed || hits.isNotEmpty()) return null
            reportConsumed = true
            return total.takeIf { it > 0.0 }
        }
    }

    private class Target(val mob: LivingEntity, val type: RareMob, var own: Boolean) {
        var nameStand: ArmorStand? = null
        var maxHealth: Double? = null
        var damage = MeleeDamage()
        var announced = false
        var lootshareConsumed = false
        var removedNanos = 0L
        var labelHeight = mob.bbHeight + DEFAULT_NAME_TAG_HEIGHT
        var hasLabelHeight = false

        // Debug test mode also labels your own mobs
        val isLabeled: Boolean
            get() = type.isEnabled && (!own || Debug.lootshareDisplayTest)

        val isLootshared: Boolean
            get() = maxHealth?.let { damage.total >= it * LOOTSHARE_DAMAGE_FRACTION } == true
    }

    private val targets = mutableMapOf<Int, Target>()
    private val pendingMobs = mutableMapOf<LivingEntity, Long>()
    /** Hits on mobs whose name has not arrived yet. The first hit can land before it. */
    private val pendingHits = mutableMapOf<LivingEntity, MutableList<Long>>()
    private val pendingSplashes = mutableMapOf<ArmorStand, Long>()
    // Targets whose entity just went away, in case the server replaces the mob with a new entity right after spawning
    private val removedTargets = mutableListOf<Target>()
    private fun trackedTargets() = targets.values.asSequence() + removedTargets.asSequence()
    private var ownSpawn: RareMob? = null
    private var ownSpawnNanos = 0L

    fun init() {
        Register.onTick(1) {
            if (!isTrackingEnabled() || mc.level == null || !World.isInHub()) {
                clear()
                return@onTick
            }

            val now = System.nanoTime()

            checkPendingMobs(now)

            targets.values.toList().forEach { if (!it.mob.isValidEntityInHub(checkInvisibility = false)) removeTarget(it.mob.id) }
            targets.values.forEach { it.updateNameStand() }

            checkPendingSplashes(now)
            targets.values.forEach { it.announceLootshare() }
            for (target in trackedTargets()) {
                val total = target.damage.takeDeathTotal(now) ?: continue
                if (RareMobs.lootshareDamageMessage && PartyFinderManager.isInParty) sleep(200) { Chat.pc("Dealt ${formatNumber(total)} damage") }
            }
            removedTargets.removeIf { now - it.removedNanos > RESPAWN_WINDOW_NS }
        }

        LevelRenderEvents.COLLECT_SUBMITS.register(this)
    }

    /** Called when you spawn a rare mob, so the next one of that type showing up near you is not labeled. */
    internal fun onOwnRareSpawn(type: RareMob) {
        ownSpawn = type
        ownSpawnNanos = System.nanoTime()
    }

    private fun clear() {
        targets.clear()
        pendingMobs.clear()
        pendingHits.clear()
        pendingSplashes.clear()
        removedTargets.clear()
        ownSpawn = null
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = clear()

    private fun removeTarget(id: Int) {
        val target = targets.remove(id) ?: return
        if (target.mob.health <= 0f || target.mob.deathTime > 0) target.damage.confirmDeath()
        target.removedNanos = System.nanoTime()
        removedTargets.add(target)
    }

    /** Mobs you turned off sharing or receiving for are left out of the labels, messages and the party overlay. */
    private val RareMob.isEnabled: Boolean
        get() = this in RareMobs.ShareMobs && this in RareMobs.ReceiveMobs

    /** Rare mobs around you right now, including your own, for the party overlay. */
    internal val rareMobsAround: List<RareMob> get() = targets.values.asSequence().map { it.type }.filter { it.isEnabled }
        .toList()

    /** Whether you spawned one of the rare mobs around you, the debug test mode treats them as someone else's. */
    val ownMobAround: Boolean get() = targets.values.any { it.own && it.type.isEnabled && !Debug.lootshareDisplayTest }

    val lootsharedAny: Boolean get() = targets.values.any { it.isLabeled && it.isLootshared }

    /** Queue the damage report for this fight and return whether it earned a new lootshare. */
    internal fun onMobDeath(name: String, deathStand: ArmorStand): Boolean {
        val type = RareMob.fromName(name) ?: return false
        if (pendingHits.isNotEmpty()) checkPendingMobs(System.nanoTime())
        val candidates = trackedTargets().filter { it.type == type && it.mob.level() === deathStand.level() }
        val target = candidates.firstOrNull { it.nameStand === deathStand }
            ?: candidates.filter { (it.nameStand == null || it.nameStand?.isRemoved == true && !it.damage.deathConfirmed) &&
                    it.mob.distanceToSqr(deathStand) <= NAME_STAND_MAX_DISTANCE_SQ }
                .minByOrNull { it.mob.distanceToSqr(deathStand) }
            ?: return false
        target.nameStand = deathStand
        target.damage.confirmDeath()
        if (!target.isLabeled || !target.isLootshared || target.lootshareConsumed) return false
        target.lootshareConsumed = true
        return true
    }

    /** Whether labels and overlay status are shown right now. */
    private fun isShown() = RareMobs.lootshareDisplay && (PartyFinderManager.isInParty || Debug.lootshareDisplayTest)

    private fun isTrackingEnabled() = RareMobs.lootshareDisplay || RareMobs.lootshareDamageMessage

    /** Lootshare status line shown under the mythos mob overlay line of [nameStand], null when that mob has no label. */
    fun overlayStatus(nameStand: ArmorStand): String? {
        if (!isShown()) return null
        val target = targets.values.firstOrNull { it.nameStand == nameStand && it.isLabeled } ?: return null
        return if (target.isLootshared) "§bLootshared" else "§7§mLootshared"
    }

    @SboEvent
    fun onEntityLoad(event: EntityLoadEvent) {
        if (!isTrackingEnabled() || !World.isInHub()) return
        val entity = event.entity
        if (entity is ArmorStand) {
            // Damage splashes get their name a moment after spawning, so check them over the next ticks
            val now = System.nanoTime()
            if (trackedTargets().any { it.damage.hasHitFor(now) } || pendingHits.values.any { now - it.last() <= ATTACK_WINDOW_NS }) {
                pendingSplashes[entity] = now
            }
            return
        }
        if (entity !is LivingEntity) return
        if (entity is Player && entity.uuid.version() == 4) return
        pendingMobs[entity] = System.nanoTime()
    }

    @SboEvent
    fun onEntityUnload(event: EntityUnloadEvent) {
        if (event.entity in pendingHits) checkPendingMobs(System.nanoTime())
        removeTarget(event.entity.id)
        pendingMobs.remove(event.entity)
        pendingHits.remove(event.entity)
        val stand = event.entity as? ArmorStand ?: return
        val loaded = pendingSplashes.remove(stand) ?: return
        if (System.nanoTime() - loaded <= NAME_CHECK_TIMEOUT_NS) matchDamageSplash(stand, loaded)
    }

    @SboEvent
    fun onEntityHit(event: EntityHitEvent) {
        if (event.player != mc.player) return
        val now = System.nanoTime()
        val mob = event.entity as? LivingEntity ?: return
        if (mob in pendingMobs) {
            pendingHits.getOrPut(mob) { mutableListOf() }.add(now)
            return
        }
        val target = targets[mob.id] ?: targets.values.firstOrNull { it.nameStand === mob } ?: return
        if (RareMobs.lootshareDamageMessage || target.isLabeled) target.damage.recordHit(now)
    }

    private fun checkPendingMobs(now: Long) {
        val iterator = pendingMobs.entries.iterator()
        while (iterator.hasNext()) {
            val (mob, loadNanos) = iterator.next()
            val name = if (mob is Player || mob is Mannequin) mob.name else mob.customName
            val type = if (name != null) RareMob.fromName(name.string) else null
            if (type != null) {
                targets[mob.id] = Target(mob, type, consumeOwnSpawn(type, mob, now)).apply {
                    takeOverRemoved(now)
                    val hits = pendingHits.remove(mob)
                    if (RareMobs.lootshareDamageMessage || isLabeled) hits?.forEach(damage::recordHit)
                }
                iterator.remove()
            } else if (!mob.isValidEntityInHub(checkInvisibility = false) || now - loadNanos > NAME_CHECK_TIMEOUT_NS) {
                pendingHits.remove(mob)
                iterator.remove()
            }
        }
    }

    private fun consumeOwnSpawn(type: RareMob, mob: LivingEntity, now: Long): Boolean {
        val player = mc.player ?: return false
        if (ownSpawn != type || now - ownSpawnNanos > OWN_SPAWN_WINDOW_NS) return false
        if (player.distanceToSqr(mob) > OWN_SPAWN_MAX_DISTANCE_SQ) return false
        ownSpawn = null
        return true
    }

    // Keep damage dealt to the old entity when the same mob shows up again as a new entity
    private fun Target.takeOverRemoved(now: Long) {
        val old = removedTargets
            .asSequence()
            .filter { !it.damage.deathConfirmed && it.type == type && now - it.removedNanos <= RESPAWN_WINDOW_NS && it.mob.distanceToSqr(mob) <= RESPAWN_MAX_DISTANCE_SQ }
            .minByOrNull { it.mob.distanceToSqr(mob) }
            ?: return
        removedTargets.remove(old)
        own = own || old.own
        damage = old.damage
        maxHealth = old.maxHealth
        announced = old.announced
    }

    private fun Target.announceLootshare() {
        // Wait until labels are shown, so a lootshare while the party state is still unknown is sent once it is known
        if (announced || !isLabeled || !isLootshared || !isShown()) return
        announced = true
        if (!RareMobs.lootshareMessage) return
        val text = TextUtil.joinLines(RareMobs.lootshareText).ifEmpty { DEFAULT_TEXT }.replace("{mob}", type.display).replace('&', '§')
        // The debug test mode only tells you, it does not message the party
        if (Debug.lootshareDisplayTest) Chat.chat("§6[SBO] §b$text §7$MARKER")
        else if (PartyFinderManager.isInParty) Chat.pc("${text.removeFormatting()} $MARKER")
    }

    private fun Target.updateNameStand() {
        if (damage.deathConfirmed) return
        val stand = nameStand?.takeIf { it.isValidEntityInHub(checkInvisibility = false) } ?: findNameStand()?.also { nameStand = it } ?: return
        val name = stand.customName ?: return

        val match = healthRegex.find(name.string.removeFormatting()) ?: return
        parseNumber(match.groupValues[2])?.let { maxHealth = it }

        // Smooth the height so the trailing stand can't make the label jitter, the position itself comes from the mob
        val nameTag = stand.attachments.get(EntityAttachment.NAME_TAG, 0, stand.yRot)
        val height = stand.y + nameTag.y + DEFAULT_NAME_TAG_HEIGHT - mob.y
        labelHeight = if (hasLabelHeight) labelHeight + (height - labelHeight) * LABEL_HEIGHT_SMOOTHING else height
        hasLabelHeight = true
    }

    // The name stand's entity id is the mob's id ±1 to 5 on Hypixel, see the RareMobHighlight notes
    private fun Target.findNameStand(): ArmorStand? {
        val world = mc.level ?: return null
        for (offset in 1..NAME_STAND_MAX_ID_OFFSET) {
            for (id in intArrayOf(mob.id + offset, mob.id - offset)) {
                val stand = world.getEntity(id) as? ArmorStand ?: continue
                if (stand.distanceToSqr(mob) > NAME_STAND_MAX_DISTANCE_SQ) continue
                val name = stand.customName ?: continue
                if (name.string.contains(type.display)) return stand
            }
        }
        return null
    }

    private fun checkPendingSplashes(now: Long) {
        val iterator = pendingSplashes.entries.iterator()
        while (iterator.hasNext()) {
            val (stand, loadNanos) = iterator.next()
            if (!stand.isValidEntityInHub(checkInvisibility = false) || now - loadNanos > NAME_CHECK_TIMEOUT_NS) {
                iterator.remove()
                continue
            }
            if (matchDamageSplash(stand, loadNanos)) iterator.remove()
        }
    }

    private fun matchDamageSplash(stand: ArmorStand, loadNanos: Long): Boolean {
        val name = stand.customName?.string?.removeFormatting() ?: return false
        val match = damageSplashRegex.matchEntire(name.replace(",", "")) ?: return false
        val damage = parseNumber(match.groupValues[1]) ?: return false
        val target = trackedTargets()
            .filter { it.damage.hasHitFor(loadNanos) && stand.distanceToSqr(it.mob) <= SPLASH_MAX_DISTANCE_SQ }
            .minByOrNull { stand.distanceToSqr(it.mob) } ?: return false
        return target.damage.matchSplash(loadNanos, damage)
    }

    private fun parseNumber(raw: String): Double? {
        val value = raw.replace(",", "")
        val multiplier = when (value.lastOrNull()?.uppercaseChar()) {
            'K' -> 1_000.0
            'M' -> 1_000_000.0
            'B' -> 1_000_000_000.0
            else -> return value.toDoubleOrNull()
        }
        return value.dropLast(1).toDoubleOrNull()?.times(multiplier)
    }

    override fun collectSubmits(context: LevelRenderContext) {
        if (!isShown() || targets.isEmpty()) return
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)

        targets.values.forEach { target ->
            if (!target.isLabeled || target.mob.isInvisible) return@forEach
            val pos = target.mob.getPosition(partialTick)
            RenderUtils3D.drawLabel(
                context,
                Vec3(pos.x, pos.y + target.labelHeight + LABEL_GAP, pos.z),
                if (target.isLootshared) lootshared else notLootshared
            )
        }
    }
}
