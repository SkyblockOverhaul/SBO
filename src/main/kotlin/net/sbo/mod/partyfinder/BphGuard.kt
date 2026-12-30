package net.sbo.mod.partyfinder

import net.sbo.mod.SBO.logger
import net.sbo.mod.general.ModConflicts
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged

/**
 * Reports mods hooking into the burrows per hour tracking.
 *
 * Modifying this code can get you banned from the SBO API.
 */
internal object BphGuard {
    private const val MAX_MODS = 10

    private val WATCHED = listOf(
        "net.sbo.mod.partyfinder.EventRecord",
        "net.sbo.mod.partyfinder.StatReporter",
        "net.sbo.mod.utils.SboTimerManagerKt",
        $$"net.sbo.mod.utils.SboTimerManager$SBOTimer",
        "net.sbo.mod.diana.tracker.Tracker",
        "net.sbo.mod.utils.time.TimeUtil",
        "net.sbo.mod.partyfinder.BphGuard",
        "net.sbo.mod.partyfinder.api.PartyFinderApi",
        "net.sbo.mod.partyfinder.api.BphRecordProfile",
        $$"net.sbo.mod.partyfinder.EventRecord$Counts",
        "net.sbo.mod.partyfinder.api.BphReport",
        "net.sbo.mod.partyfinder.api.StatsReportBody",
        "net.sbo.mod.utils.SboTimerManager",
        "net.sbo.mod.utils.data.ProfileData",
    )

    @Volatile
    private var found: List<String>? = null

    internal fun foreignMods(): List<String> = found ?: runCatching(::check)
        .onFailure { logger.warn("[SBO] Could not check for mods changing the burrows per hour", it) }
        .getOrDefault(emptyList())
        .also { found = it }

    private fun check(): List<String> {
        val mods = WATCHED.asSequence().flatMap(::mixinsIn).distinct()
            .map { mixinClass -> ModConflicts.mixinOwner(mixinClass)?.metadata?.id ?: mixinClass.substringBeforeLast('.') }
            .filterNot { it == "sbo" }.distinct().take(MAX_MODS).toList()

        if (mods.isNotEmpty()) logger.warn("[SBO] Mods hooking into the burrows per hour tracking: ${mods.joinToString()}")
        return mods
    }

    private fun mixinsIn(className: String): List<String> = runCatching {
        // Mixins leave @MixinMerged on every method they add or change. They are applied when a class loads, so
        // Class.forName also covers classes the game has not used so far.
        Class.forName(className, false, BphGuard::class.java.classLoader).declaredMethods
            .mapNotNull { it.getAnnotation(MixinMerged::class.java)?.mixin }
    }.onFailure { logger.warn("[SBO] Could not check $className for mods changing the burrows per hour", it) }.getOrDefault(emptyList())
}
