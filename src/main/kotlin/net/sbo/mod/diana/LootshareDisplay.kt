package net.sbo.mod.diana

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.gui.Font
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityAttachment
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaMobDetect.RareMobOwnership
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.game.World.isValidEntityInHub
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.EntityHitEvent
import net.sbo.mod.utils.events.impl.entity.EntityLoadEvent
import net.sbo.mod.utils.events.impl.entity.EntityUnloadEvent
import net.sbo.mod.utils.events.impl.game.StartAttackingEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.render.FontMetrics
import net.sbo.mod.utils.render.RenderUtils3D
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.events.annotations.SboModule

private val NAME_CHECK_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(1L)
private val ATTACK_WINDOW_NS = TimeUnit.MILLISECONDS.toNanos(900L)

/**
 * Shows "Lootshared" above rare Diana mobs while in a party: gray and struck through until you dealt
 * enough damage for loot share (1% of the mob's max HP), aqua after that. Mobs you spawned yourself are skipped.
 *
 * Damage is counted from the damage splash armor stands that appear right after you hit the mob, like Skysoft does.
 * Each melee attempt can consume only the first eligible critical splash after it.
 *
 * The label follows the real mob entity at its interpolated render position instead of the name armor stand,
 * so it does not lag behind when the mob moves. Only its height comes from the name stand, smoothed over time.
 */
@SboModule
object LootshareDisplay : LevelRenderEvents.CollectSubmits {
    const val DEFAULT_TEXT = "Lootshare Secured"
    /** Ends every lootshare message, whatever text it has, so [LootshareParty] knows who lootshared. */
    const val MARKER = "[SBO-LS]"

    private const val LOOTSHARE_DAMAGE_FRACTION = 0.01
    private const val NAME_STAND_MAX_ID_OFFSET = 5
    private const val NAME_STAND_MAX_DISTANCE = 6.0
    private const val NAME_STAND_MAX_DISTANCE_SQ = NAME_STAND_MAX_DISTANCE * NAME_STAND_MAX_DISTANCE
    private const val SPLASH_MAX_DISTANCE_SQ = 5.0 * 5.0
    private const val LABEL_HEIGHT_SMOOTHING = 0.1
    private const val LABEL_GAP = 0.03
    // Where vanilla puts a name tag on top of an entity, used until the name stand is found
    private const val DEFAULT_NAME_TAG_HEIGHT = 0.5
    internal val RESPAWN_WINDOW_NS = TimeUnit.SECONDS.toNanos(3L)
    private const val RESPAWN_MAX_DISTANCE_SQ = 8.0 * 8.0
    private const val MAX_RECENT_DIAGNOSTIC_TARGETS = 10

    private val healthRegex = """[\d,.]+[KMB]?\s*/\s*([\d,.]+[KMB]?)\s*[❤♥]""".toRegex()
    // Adapted from https://github.com/Akinsoft/Skysoft/blob/main/src/main/kotlin/com/skysoft/features/combat/DamageSplashText.kt
    private val damageSplashRegex = """^[✧✯]?([0-9.]+[KMBkmb]?)[⚔+✧❤♞☄✷ﬗ✯]*$""".toRegex()

    internal enum class LootshareStatus(text: String, format: String, color: Int, strikethrough: Boolean = false) {
        UNSECURED("Lootshared", "§7§m", 0xAAAAAA, strikethrough = true),
        SECURED("Lootshared", "§b", 0x55FFFF),
        ;

        val overlayText = format + text
        private val label: Component = Component.literal(text).withStyle { it.withColor(color).withStrikethrough(strikethrough) }
        private var labelLanguage: Language? = null
        private var labelFont: Font? = null
        private var labelFontGeneration = -1
        private var visualOrderText = FormattedCharSequence.EMPTY
        private var labelWidth = 0

        fun drawLabel(context: LevelRenderContext, pos: Vec3) {
            val language = Language.getInstance()
            val font = mc.font
            val generation = FontMetrics.generation
            if (language !== labelLanguage || font !== labelFont || generation != labelFontGeneration) {
                visualOrderText = label.visualOrderText
                labelWidth = font.width(visualOrderText)
                labelLanguage = language
                labelFont = font
                labelFontGeneration = generation
            }
            RenderUtils3D.drawLabel(context, pos, visualOrderText, labelWidth, displayMode = Font.DisplayMode.NORMAL)
        }
    }

    internal fun statusFor(ownership: RareMobOwnership?, damageMet: Boolean, debug: Boolean): LootshareStatus? = when {
        ownership == RareMobOwnership.OTHER || debug -> if (damageMet) LootshareStatus.SECURED else LootshareStatus.UNSECURED
        else -> null
    }

    /** Your melee hits on one mob and the damage of the splashes matched to them. */
    internal class MeleeDamage {
        var total = 0.0
            private set
        var deathConfirmed = false
            private set
        var reportConsumed = false
            private set
        private val hits = ArrayDeque<Long>()

        val pendingHitCount: Int get() = hits.size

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

    internal class TargetDiagnostics {
        private class Hit(val number: Int, val time: Long, var matched: Boolean = false)
        private val hits = ArrayDeque<Hit>()
        private val candidates = linkedMapOf<Long, String>()

        fun recordHit(now: Long) {
            if (hits.size == 32) hits.removeFirst()
            hits.addLast(Hit(++meleeHits, now))
        }

        fun watching(now: Long) = hits.lastOrNull()?.let { now - it.time in 0..ATTACK_WINDOW_NS } == true

        fun observe(loaded: Long, id: Int, name: String?, distanceSq: Double, removed: Boolean, result: String?) {
            val pending = hits.firstOrNull { !it.matched && loaded - it.time in 0..ATTACK_WINDOW_NS }
            val hit = pending ?: hits.lastOrNull { loaded - it.time in 0..ATTACK_WINDOW_NS } ?: return
            if (result == "MATCHED") hit.matched = true
            val reason = result ?: when {
                distanceSq > SPLASH_MAX_DISTANCE_SQ -> "TOO_FAR"
                pending == null -> "NO_PENDING_HIT"
                else -> "UNMATCHED"
            }
            val delay = TimeUnit.NANOSECONDS.toMillis(loaded - hit.time)
            val distance = String.format(Locale.ROOT, "%.2f", Math.sqrt(distanceSq))
            val label = name?.take(80) ?: "<unnamed>"
            candidates[loaded] = "Hit #${hit.number} +${delay}ms stand=#$id ${distance}m '$label' $reason removed=$removed"
            if (candidates.size > 32) candidates.remove(candidates.keys.first())
        }

        fun trace() = candidates.values.joinToString("") { "\n  $it" }

        var meleeHits = 0
        var matchedSplashes = 0
        var previousBodyId: Int? = null
        var clicksNearby = 0
        var lastClick = ""
        var callbacksNearby = 0
        var lastCallback = ""
    }

    internal class Encounter(val id: Long, val type: RareMob)

    private var nextEncounterId = 0L

    private class Target(val mob: LivingEntity, val type: RareMob) {
        var ownership: RareMobOwnership? = null
        var nameStand: ArmorStand? = null
            set(value) {
                if (field !== value && !own) ownership = null
                field = value
            }
        var maxHealth: Double? = null
        var diagnostics: TargetDiagnostics? = null
        var encounter = Encounter(++nextEncounterId, type)
        var damage = MeleeDamage()
        var announced = false
        var lootshareConsumed = false
        var removedNanos = 0L
        var labelHeight = mob.bbHeight + DEFAULT_NAME_TAG_HEIGHT
        var hasLabelHeight = false

        val own: Boolean get() = ownership == RareMobOwnership.OWN

        // Sharing controls your spawns. Receiving controls mobs you assist.
        val isEnabled: Boolean
            get() = if (own) type in RareMobs.ShareMobs else type in RareMobs.ReceiveMobs

        val lootshareStatus: LootshareStatus?
            get() = if (isEnabled) statusFor(ownership, damageMet, Debug.lootshareDisplayTest) else null

        // The first hit can arrive before the ownership lookup can classify the nametag.
        val shouldRecordDamage: Boolean
            get() = RareMobs.lootshareDamageMessage || isEnabled && (!own || Debug.lootshareDisplayTest)

        val damageMet: Boolean
            get() = maxHealth?.let { damage.total >= it * LOOTSHARE_DAMAGE_FRACTION } == true

        fun updateOwnership(now: Long) {
            if (own) return
            val stand = nameStand ?: return
            // Keep the last result for this stand if it unloaded before the death event.
            ownership = DianaMobDetect.rareMobOwnership(stand, type, now) ?: ownership
        }
    }

    private val targets = mutableMapOf<Int, Target>()
    private val pendingMobs = mutableMapOf<LivingEntity, Long>()
    /** Hits on mobs whose name has not arrived yet. The first hit can land before it. */
    private val pendingHits = mutableMapOf<LivingEntity, MutableList<Long>>()
    private val pendingSplashes = mutableMapOf<ArmorStand, Long>()
    // Targets whose entity just went away, in case the server replaces the mob with a new entity right after spawning
    private val removedTargets = mutableListOf<Target>()
    private fun trackedTargets() = targets.values.asSequence() + removedTargets.asSequence()

    internal fun awaitingDamage(stand: UUID): Boolean = trackedTargets().any {
        it.nameStand?.uuid == stand && !it.damage.reportConsumed
    }

    // Separate from pendingSplashes so observing a consumed hit cannot create a match.
    private var observedStands: MutableMap<ArmorStand, Long>? = null
    private val diagnosticsEnabled get() = observedStands != null
    private val recentDiagnostics = ArrayDeque<String>()

    fun init() {
        Register.command("sbodebuglootshare", argName = "off", completions = { if (it.isEmpty()) listOf("off") else emptyList() }) { args ->
            when {
                args.singleOrNull()?.equals("off", ignoreCase = true) == true -> {
                    observedStands = null
                    trackedTargets().forEach { it.diagnostics = null }
                    recentDiagnostics.clear()
                    Chat.chat("§6[SBO] §eLootshare diagnostics disabled.")
                }
                args.isNotEmpty() -> Chat.chat("§6[SBO] §eUsage: /sbodebuglootshare [off]")
                !diagnosticsEnabled -> {
                    observedStands = mutableMapOf()
                    trackedTargets().forEach { it.diagnostics = TargetDiagnostics() }
                    Chat.chat("§6[SBO] §eLootshare diagnostics enabled. Reproduce the issue, then run /sbodebuglootshare again.")
                }
                else -> printDiagnostics()
            }
        }

        Register.onTick {
            if (!isTrackingEnabled() || mc.level == null || !World.isInHub()) {
                clear()
                return@onTick
            }

            val now = System.nanoTime()

            targets.values.toList().forEach { if (!it.mob.isValidEntityInHub()) removeTarget(it.mob) }
            checkPendingMobs(now)
            targets.values.forEach {
                it.updateNameStand()
                it.updateOwnership(now)
            }

            checkPendingSplashes(now)
            observedStands?.entries?.removeIf { (stand, loaded) ->
                val expired = now - loaded > NAME_CHECK_TIMEOUT_NS || !stand.isValidEntityInHub()
                observeSplash(stand, loaded, expired)
                expired || stand !in pendingSplashes && stand.customName != null
            }
            targets.values.forEach { it.announceLootshare() }
            for (target in trackedTargets()) {
                val total = target.damage.takeDeathTotal(now) ?: continue
                val stand = target.nameStand ?: continue
                val shares = DianaMobDetect.partyShares(stand) ?: continue
                fun canReport() = RareMobs.lootshareDamageMessage && PartyFinderManager.isInParty &&
                    DianaMobDetect.canReportPartyDamage(shares, stand, target.type, target.ownership)
                if (canReport()) {
                    sleep(200) {
                        Chat.pc("Dealt ${formatNumber(total)} damage", sendIf = ::canReport)
                    }
                }
            }
            removedTargets.removeIf {
                if (now - it.removedNanos <= RESPAWN_WINDOW_NS) return@removeIf false
                rememberDiagnostics(it)
                true
            }
        }

        LevelRenderEvents.COLLECT_SUBMITS.register(this)
    }

    private fun clear() {
        if (diagnosticsEnabled) trackedTargets().forEach(::rememberDiagnostics)
        targets.clear()
        pendingMobs.clear()
        pendingHits.clear()
        pendingSplashes.clear()
        observedStands?.clear()
        removedTargets.clear()
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = clear()

    private fun removeTarget(entity: Entity) {
        val target = targets[entity.id] ?: return
        if (target.mob !== entity) return
        targets.remove(entity.id)
        if (target.mob.health <= 0f || target.mob.deathTime > 0) target.damage.confirmDeath()
        target.removedNanos = System.nanoTime()
        removedTargets.add(target)
    }

    internal val newestEncounter: Encounter?
        get() = targets.values.asSequence().filter { it.isEnabled }.maxByOrNull { it.encounter.id }?.encounter

    /** Rare mobs around you right now, including your own, for the party overlay. */
    internal val rareMobsAround: List<RareMob> get() = targets.values.asSequence().filter { it.isEnabled }.map { it.type }
        .toList()

    internal fun ownsEncounter(id: Long) = !Debug.lootshareDisplayTest &&
        targets.values.any { it.encounter.id == id && it.own && it.isEnabled }

    internal fun lootsharedEncounter(id: Long) =
        targets.values.any { it.encounter.id == id && it.lootshareStatus == LootshareStatus.SECURED }

    /** Queue the damage report for this fight and return whether it earned a new lootshare. */
    internal fun onMobDeath(name: String, deathStand: ArmorStand): Boolean {
        val type = RareMob.fromName(name) ?: return false
        val now = System.nanoTime()
        if (pendingHits.isNotEmpty()) checkPendingMobs(now)
        val candidates = trackedTargets().filter { it.type == type && it.mob.level() === deathStand.level() }
        val target = candidates.firstOrNull { it.nameStand === deathStand }
            ?: candidates.filter { (it.nameStand == null || it.nameStand?.isRemoved == true && !it.damage.deathConfirmed) &&
                    it.mob.distanceToSqr(deathStand) <= NAME_STAND_MAX_DISTANCE_SQ }
                .minByOrNull { it.mob.distanceToSqr(deathStand) }
            ?: return false
        target.nameStand = deathStand
        target.updateOwnership(now)
        target.damage.confirmDeath()
        if (target.lootshareStatus != LootshareStatus.SECURED || target.lootshareConsumed) return false
        target.announceLootshare()
        target.lootshareConsumed = true
        return true
    }

    /** Whether labels and overlay status are shown right now. */
    private fun isShown() = RareMobs.lootshareDisplay && (PartyFinderManager.isInParty || Debug.lootshareDisplayTest)

    private fun isTrackingEnabled() = RareMobs.lootshareDisplay || RareMobs.lootshareMessage || RareMobs.lootshareDamageMessage

    /** Lootshare status line shown under the mythos mob overlay line of [nameStand], null when that mob has no label. */
    fun overlayStatus(nameStand: ArmorStand): String? {
        if (!isShown()) return null
        return targets.values.firstOrNull { it.nameStand === nameStand && !DianaMobBodies.skipVisuals(it.mob) }?.lootshareStatus?.overlayText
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
            observedStands?.let { stands ->
                if (entity in pendingSplashes || trackedTargets().any { it.diagnostics?.watching(now) == true }) {
                    stands[entity] = now
                }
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
        removeTarget(event.entity)
        pendingMobs.remove(event.entity)
        pendingHits.remove(event.entity)
        val stand = event.entity as? ArmorStand ?: return
        val loaded = pendingSplashes.remove(stand)
        if (loaded != null && System.nanoTime() - loaded <= NAME_CHECK_TIMEOUT_NS) matchDamageSplash(stand, loaded)
        observedStands?.remove(stand)?.let { observeSplash(stand, it, true) }
    }

    // Keep what vanilla aimed at separately from what Fabric reported, even if the attack hit a different entity.
    private fun nearbySphinx(player: Player): Target? = targets.values.asSequence()
        .filter { it.type == RareMob.SPHINX && player.distanceToSqr(it.mob) <= SPLASH_MAX_DISTANCE_SQ }
        .minByOrNull { player.distanceToSqr(it.mob) }

    private fun Entity.debugHitName() = "${javaClass.simpleName}#$id"

    @SboEvent
    fun onAttackStart(event: StartAttackingEvent) {
        if (!diagnosticsEnabled || event.player !== mc.player) return
        val stats = nearbySphinx(event.player)?.diagnostics ?: return
        stats.clicksNearby++
        stats.lastClick = (event.target as? EntityHitResult)?.entity?.debugHitName() ?: event.target.type.name
    }

    @SboEvent
    fun onEntityHit(event: EntityHitEvent) {
        if (event.player != mc.player || !isTrackingEnabled() || !World.isInHub()) return
        if (diagnosticsEnabled) {
            nearbySphinx(event.player)?.diagnostics?.let {
                it.callbacksNearby++
                it.lastCallback = event.entity.debugHitName()
            }
        }
        val mob = event.entity
        val now = System.nanoTime()
        val target = targets[mob.id]?.takeIf { it.mob === mob } ?: targets.values.firstOrNull {
            it.nameStand === mob || it.type == RareMob.SPHINX && (mob.vehicle === it.mob || it.mob.vehicle === mob)
        } ?: run {
            if (mob !is LivingEntity || mob is ArmorStand || mob is Player && mob.uuid.version() == 4) return
            // A Sphinx can become attackable after its initial one-second name check expired.
            val namedType = mob.rareMobType()
            val stand = if (namedType == null) {
                val sphinxStand = if (mob is Player || mob is Mannequin) {
                    // Only claim a nametag directly over the body that was hit.
                    findNearbyHealthStand(mob, RareMob.SPHINX, 1.0)
                } else null
                if (sphinxStand == null) {
                    if (mob in pendingMobs) pendingHits.getOrPut(mob) { mutableListOf() }.add(now)
                    return
                }
                sphinxStand
            } else null
            pendingMobs.remove(mob)
            trackMob(mob, namedType ?: RareMob.SPHINX, now).also { it.nameStand = stand }
        }
        if (target.shouldRecordDamage) {
            target.diagnostics?.recordHit(now)
            target.damage.recordHit(now)
        }
    }

    private fun LivingEntity.rareMobType(): RareMob? {
        val mobName = if (this is Player || this is Mannequin) name else customName
        return mobName?.let { RareMob.fromName(it.string) }
    }

    private fun trackMob(mob: LivingEntity, type: RareMob, now: Long): Target {
        targets[mob.id]?.let { previous ->
            if (previous.mob === mob) return previous
            removeTarget(previous.mob)
        }
        val target = Target(mob, type)
        if (diagnosticsEnabled) target.diagnostics = TargetDiagnostics()
        target.takeOverRemoved(now)
        targets[mob.id] = target
        val hits = pendingHits.remove(mob)
        if (target.shouldRecordDamage) {
            if (hits != null) target.diagnostics?.let { hits.forEach(it::recordHit) }
            hits?.forEach(target.damage::recordHit)
        }
        return target
    }

    private fun Target.debugStatus(): String? {
        val stats = diagnostics ?: return null
        return "${type.display} body=${mob.debugHitName()}, own=$own, ownership=$ownership, stand=${nameStand?.id}, damage=${damage.total}, maxHealth=$maxHealth, damageMet=$damageMet, " +
            "meleeHits=${stats.meleeHits}, matchedSplashes=${stats.matchedSplashes}, pendingHits=${damage.pendingHitCount}, " +
            "previousBody=${stats.previousBodyId}, nearbyClicks=${stats.clicksNearby}(last=${stats.lastClick}), " +
            "nearbyCallbacks=${stats.callbacksNearby}(last=${stats.lastCallback}), " +
            "announced=$announced, share=${type in RareMobs.ShareMobs}, receive=${type in RareMobs.ReceiveMobs}, shown=${isShown()}, message=${RareMobs.lootshareMessage}${stats.trace()}"
    }

    private fun rememberDiagnostics(target: Target) {
        val status = target.debugStatus() ?: return
        if (recentDiagnostics.size == MAX_RECENT_DIAGNOSTIC_TARGETS) recentDiagnostics.removeFirst()
        recentDiagnostics.addLast(status)
    }

    private fun printDiagnostics() {
        Chat.chat("§6[SBO] §eLootshare diagnostics §7(overlay=${RareMobs.lootshareDisplay}, " +
            "damageMessage=${RareMobs.lootshareDamageMessage}, inParty=${PartyFinderManager.isInParty}, inHub=${World.isInHub()})")
        if (targets.isEmpty() && removedTargets.isEmpty() && recentDiagnostics.isEmpty()) {
            Chat.chat("§6[SBO] §eNo rare mob targets captured.")
        }
        recentDiagnostics.forEach { Chat.chat("§7Recent: $it") }
        removedTargets.forEach { target -> target.debugStatus()?.let { Chat.chat("§7Recent: $it") } }
        targets.values.forEach { target -> target.debugStatus()?.let { Chat.chat("§eActive: $it") } }
    }

    private fun checkPendingMobs(now: Long) {
        val iterator = pendingMobs.entries.iterator()
        while (iterator.hasNext()) {
            val (mob, loadNanos) = iterator.next()
            if (!mob.isValidEntityInHub()) {
                pendingHits.remove(mob)
                iterator.remove()
                continue
            }
            val type = mob.rareMobType()
            if (type != null) {
                trackMob(mob, type, now)
                iterator.remove()
            } else if (now - loadNanos > NAME_CHECK_TIMEOUT_NS) {
                pendingHits.remove(mob)
                iterator.remove()
            }
        }
    }

    // Keep damage dealt to the old entity when the same mob shows up again as a new entity
    private fun Target.takeOverRemoved(now: Long) {
        val old = removedTargets
            .asSequence()
            .filter { !it.damage.deathConfirmed && it.type == type && now - it.removedNanos <= RESPAWN_WINDOW_NS && it.mob.distanceToSqr(mob) <= RESPAWN_MAX_DISTANCE_SQ }
            .minByOrNull { it.mob.distanceToSqr(mob) }
            ?: return
        removedTargets.remove(old)
        diagnostics = old.diagnostics ?: diagnostics
        diagnostics?.previousBodyId = old.mob.id
        old.updateOwnership(now)
        if (old.own) ownership = RareMobOwnership.OWN
        encounter = old.encounter
        damage = old.damage
        maxHealth = old.maxHealth
        announced = old.announced
    }

    private fun Target.announceLootshare() {
        if (announced || !RareMobs.lootshareMessage || lootshareStatus != LootshareStatus.SECURED) return
        // Party state can arrive after the first hit. Retry until we can announce.
        if (!PartyFinderManager.isInParty && !Debug.lootshareDisplayTest) return
        announced = true
        val text = TextUtil.joinLines(RareMobs.lootshareText).ifEmpty { DEFAULT_TEXT }.replace("{mob}", type.display).replace('&', '§')
        // The debug test mode only tells you, it does not message the party
        if (Debug.lootshareDisplayTest) Chat.chat("§6[SBO] §b$text §7$MARKER")
        else if (PartyFinderManager.isInParty) Chat.pc("${text.removeFormatting()} $MARKER")
    }

    private fun Target.updateNameStand() {
        if (damage.deathConfirmed) return
        // A tracked body with no match is a cached miss. Never let the legacy proximity
        // search claim another body's stand in that case. Keep the old path for other entities.
        val body = DianaMobBodies.filteredBody(mob)
        val cached = nameStand
        val cachedHealth = if (body == null && cached != null && cached.isValidEntityInHub()) healthOn(cached, type) else null
        val stand = when {
            body != null -> body.stand?.takeIf { it.isValidEntityInHub() }
            cachedHealth != null -> cached
            else -> findNameStand()
        }
        nameStand = stand
        if (stand == null) return
        maxHealth = cachedHealth ?: healthOn(stand, type) ?: return

        // Smooth the height so the trailing stand can't make the label jitter, the position itself comes from the mob
        val nameTag = stand.attachments.get(EntityAttachment.NAME_TAG, 0, stand.yRot)
        val height = stand.y + nameTag.y + DEFAULT_NAME_TAG_HEIGHT - mob.y
        labelHeight = if (hasLabelHeight) labelHeight + (height - labelHeight) * LABEL_HEIGHT_SMOOTHING else height
        hasLabelHeight = true
    }

    // Adjacent IDs are common, but a health stand created after the Sphinx's question can have any ID.
    private fun Target.findNameStand(): ArmorStand? {
        val world = mc.level ?: return null
        for (offset in 1..NAME_STAND_MAX_ID_OFFSET) {
            for (id in intArrayOf(mob.id + offset, mob.id - offset)) {
                val stand = world.getEntity(id) as? ArmorStand ?: continue
                if (stand.distanceToSqr(mob) > NAME_STAND_MAX_DISTANCE_SQ) continue
                if (healthOn(stand, type) != null && targets.values.none { it !== this && it.nameStand === stand }) return stand
            }
        }
        return findNearbyHealthStand(mob, type, NAME_STAND_MAX_DISTANCE)
    }

    private fun findNearbyHealthStand(mob: LivingEntity, type: RareMob, horizontalRange: Double): ArmorStand? {
        val bounds = mob.boundingBox.inflate(horizontalRange, NAME_STAND_MAX_DISTANCE, horizontalRange)
        return mob.level().getEntitiesOfClass(ArmorStand::class.java, bounds) { stand ->
            stand.distanceToSqr(mob) <= NAME_STAND_MAX_DISTANCE_SQ && healthOn(stand, type) != null &&
                targets.values.none { it.mob !== mob && it.nameStand === stand }
        }.minByOrNull { it.distanceToSqr(mob) }
    }

    private fun healthOn(stand: ArmorStand, type: RareMob): Double? =
        stand.customName?.let { maxHealthFromName(it.string, type) }

    internal fun maxHealthFromName(name: String, type: RareMob): Double? {
        val plain = name.removeFormatting()
        if (type.display !in plain) return null
        val match = healthRegex.find(plain) ?: return null
        return parseNumber(match.groupValues[1])?.takeIf { it > 0.0 }
    }

    private fun checkPendingSplashes(now: Long) {
        val iterator = pendingSplashes.entries.iterator()
        while (iterator.hasNext()) {
            val (stand, loadNanos) = iterator.next()
            if (!stand.isValidEntityInHub() || now - loadNanos > NAME_CHECK_TIMEOUT_NS) {
                iterator.remove()
                continue
            }
            if (matchDamageSplash(stand, loadNanos)) iterator.remove()
        }
    }

    private fun hasCriticalMarker(name: String) = name.startsWith('✧') || name.startsWith('✯')

    /**
     * Other mods shorten splashes and can add spaces or a decimal comma. "✧ 3,7M ✧" becomes "✧3.7M✧".
     * A comma in a number without a suffix still separates thousands.
     */
    private fun normalizeSplash(name: String): String {
        val compact = name.filterNot { it.isWhitespace() }
        val decimalComma = '.' !in compact && compact.any { it.uppercaseChar() in "KMB" }
        return if (decimalComma) compact.replace(',', '.') else compact.replace(",", "")
    }

    internal fun criticalSplashDamage(name: String): Double? {
        if (!hasCriticalMarker(name)) return null
        val match = damageSplashRegex.matchEntire(normalizeSplash(name)) ?: return null
        return parseNumber(match.groupValues[1])
    }

    /** Any damage splash, critical or not. */
    internal fun isDamageSplash(name: String): Boolean = damageSplashRegex.matches(normalizeSplash(name))

    private fun matchDamageSplash(stand: ArmorStand, loadNanos: Long): Boolean {
        val name = stand.customName?.string?.removeFormatting() ?: return false
        val damage = criticalSplashDamage(name) ?: return false
        val target = trackedTargets()
            .filter { it.damage.hasHitFor(loadNanos) && stand.distanceToSqr(it.mob) <= SPLASH_MAX_DISTANCE_SQ }
            .minByOrNull { stand.distanceToSqr(it.mob) } ?: return false
        if (!target.damage.matchSplash(loadNanos, damage)) return false
        target.diagnostics?.let {
            it.matchedSplashes++
            observedStands?.remove(stand)
            observeSplash(stand, loadNanos, false, target)
        }
        return true
    }

    private fun observeSplash(stand: ArmorStand, loaded: Long, finished: Boolean, winner: Target? = null) {
        val name = stand.customName?.string?.removeFormatting()
        if (name == null && !finished) return
        val match = name?.let { damageSplashRegex.matchEntire(normalizeSplash(it)) }
        val rejection = when {
            name == null -> "NO_NAME"
            match == null -> "FORMAT"
            parseNumber(match.groupValues[1]) == null -> "INVALID_NUMBER"
            !hasCriticalMarker(name) -> "NON_CRITICAL"
            else -> null
        }
        for (target in trackedTargets()) {
            val distance = stand.distanceToSqr(target.mob)
            if (distance > 100.0 && target !== winner) continue
            val result = when {
                target === winner -> "MATCHED"
                winner != null -> "OTHER_TARGET=#${winner.mob.id}"
                else -> rejection
            }
            target.diagnostics?.observe(loaded, stand.id, name, distance, target.removedNanos != 0L, result)
        }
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
            if (target.mob.isInvisible || DianaMobBodies.skipVisuals(target.mob)) return@forEach
            val status = target.lootshareStatus ?: return@forEach
            val pos = target.mob.getPosition(partialTick)
            status.drawLabel(context, Vec3(pos.x, pos.y + target.labelHeight + LABEL_GAP, pos.z))
        }
    }
}
