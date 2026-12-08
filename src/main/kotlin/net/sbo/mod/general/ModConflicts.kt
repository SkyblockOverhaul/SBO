package net.sbo.mod.general

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.ModContainer
import net.sbo.mod.SBOKotlin
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.mixinbase.MixinHealth
import net.sbo.mod.settings.Settings
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.http.Http.getBoolean
import net.sbo.mod.utils.http.SboApi
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged
import java.io.File
import java.io.InputStreamReader
import java.nio.file.Files
import java.nio.file.Path
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * The info report: mod conflicts, i.e. SBO hooks another mod broke (see [MixinHealth]) and the mods that change the same
 * game classes, plus everything the player can set in SBO's settings and windows, so support can find wrong settings too.
 * Only the conflicting mods go in, never the whole mod list, that would tell far more about the player than needed;
 * other players' names and keys are left out of the settings.
 * Saved to info-report.json; when a hook is broken the player is told once and can send the report to the SBO Discord
 * with a click, `/sboinforeport` shows and sends it by hand.
 */
@SboModule
object ModConflicts {
    private const val COMMAND = "sboinforeport"
    private const val FILE_NAME = "info-report.json"
    // The chat isn't ready the moment the first world loads
    private const val NOTICE_DELAY_MS = 5_000L
    // The backend's limits (routes/modConflicts.ts), a longer report would be refused as a whole
    private const val MAX_TEXT = 64
    private const val MAX_SUSPECTS = 50

    @Serializable
    data class ConflictMod(val id: String, val version: String)

    @Serializable
    data class FailedHook(val feature: String, val target: String, val handler: String)

    @Serializable
    data class Suspects(val target: String, val mods: List<ConflictMod>)

    @Serializable
    data class Report(
        val player: String? = null,
        val sboVersion: String,
        val mcVersion: String,
        val failed: List<FailedHook>,
        val suspects: List<Suspects>,
        /** Taken when the report is shown or sent. */
        val settings: kotlinx.serialization.json.JsonObject? = null,
    )

    private val json = Json { prettyPrint = true }
    private val compactJson = Json { encodeDefaults = false }
    private val mixinOwners by lazy(::mixinPackages)

    private var report: Report? = null
    private var noticeScheduled = false
    private var sent = false

    fun init() {
        Register.command(COMMAND) { show(byHand = true) }
        ClientLifecycleEvents.CLIENT_STARTED.register {
            val built = runCatching(::build)
                .onFailure { SBOKotlin.logger.warn("[ModConflicts] could not check for mod conflicts", it) }
                .getOrNull() ?: return@register
            report = built
            save(built)
        }
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        if (noticeScheduled || report?.failed.isNullOrEmpty()) return
        noticeScheduled = true
        TickScheduler.sleep(NOTICE_DELAY_MS) { show(byHand = false) }
    }

    private fun build(): Report {
        // Load every watched target so Mixin runs its postApply checks before we read the failures.
        val targets = MixinHealth.watchedTargets().mapNotNull { target ->
            runCatching { Class.forName(target, false, ModConflicts::class.java.classLoader) }.getOrNull()
        }
        val failed = MixinHealth.failedHooks().map { FailedHook(it.feature(), it.targetClass(), it.handler()) }
        val brokenTargets = failed.map { it.target }.toSet()
        // Other mods' mixins leave @MixinMerged on every method they add to a class
        val suspects = targets.filter { failed.isEmpty() || it.name in brokenTargets }.map { type ->
            val mods = type.declaredMethods
                .asSequence()
                .mapNotNull { it.getAnnotation(MixinMerged::class.java)?.mixin }
                .filterNot { it.startsWith("net.sbo.mod.") }
                .distinct()
                .map { mixinClass ->
                    mixinOwner(mixinClass)?.let(::modInfo)
                        ?: ConflictMod("unknown", mixinClass.substringBeforeLast('.').take(MAX_TEXT))
                }
                .distinct()
                .take(MAX_SUSPECTS)
                .toList()
            Suspects(type.name, mods)
        }
        return Report(
            sboVersion = versionOf("sbo"),
            mcVersion = versionOf("minecraft"),
            failed = failed,
            suspects = suspects,
        )
    }

    internal fun mixinOwner(mixinClass: String): ModContainer? {
        // Check package prefixes from longest to shortest.
        var end = mixinClass.lastIndexOf('.')
        while (end >= 0) {
            mixinOwners[mixinClass.substring(0, end)]?.let { return it }
            end = mixinClass.lastIndexOf('.', end - 1)
        }
        return null
    }

    // Mixin package of every mod, read from the mixin configs its fabric.mod.json lists
    private fun mixinPackages(): Map<String, ModContainer> = buildMap {
        for (mod in FabricLoader.getInstance().allMods) {
            val meta = mod.findPath("fabric.mod.json").orElse(null)?.let(::readJson) ?: continue
            val configs = meta.getAsJsonArray("mixins") ?: continue
            for (entry in configs) {
                val config = if (entry.isJsonPrimitive) entry.asString else entry.asJsonObject.get("config")?.asString ?: continue
                val pkg = mod.findPath(config).orElse(null)?.let(::readJson)?.get("package")?.asString ?: continue
                put(pkg, mod)
            }
        }
    }

    /** What the player set in the settings, the GUIs and their own customizer; other players' names and keys are left out. */
    private fun settings(): JsonObject {
        val gson = Gson()
        val account = Player.accountUuid()
        val sboData = gson.toJsonTree(DataManager.sboData).asJsonObject.apply {
            remove("sboKey")
            remove("currentCoaUuid")
            add("partyBlacklist", JsonPrimitive(DataManager.sboData.partyBlacklist.size))
            // Per account; only this account's, without the sync hashes
            add("cloudSync", JsonObject().also { sync ->
                DataManager.sboData.cloudSync[account]?.let { state ->
                    sync.add("version", JsonPrimitive(state.version))
                    state.autoSync?.let { sync.add("autoSync", JsonPrimitive(it)) }
                    state.premium?.let { sync.add("premium", JsonPrimitive(it)) }
                }
            })
            remove("customizerAccess")
            DataManager.sboData.customizerAccess[account]?.let { add("customizerAccess", JsonPrimitive(it)) }
        }
        val partyFinder = gson.toJsonTree(DataManager.partyFinderConfigState).asJsonObject.apply {
            add("blockedPlayers", JsonPrimitive(DataManager.partyFinderConfigState.blockedPlayers.size))
            add("viewerFavorites", JsonPrimitive(DataManager.partyFinderConfigState.viewerFavorites.size))
        }
        return JsonObject().apply {
            add("settings", Settings.values())
            add("sboData", sboData)
            add("overlays", gson.toJsonTree(DataManager.overlayData))
            add("sounds", gson.toJsonTree(DataManager.soundSettingsData))
            add("partyFinder", partyFinder)
            add("alphaData", JsonPrimitive(DataManager.alphaActive))
            SboCustomizer.own()?.let { add("ownCustomizer", gson.toJsonTree(it)) }
        }
    }

    /** The report with the settings as they are right now; without them when reading them fails. */
    private fun withSettings(report: Report): Report {
        val settings = runCatching { Json.parseToJsonElement(settings().toString()).jsonObject }
            .onFailure { SBOKotlin.logger.warn("[ModConflicts] could not read the settings for the report", it) }
            .getOrNull()
        return report.copy(settings = settings)
    }

    private fun readJson(path: Path): JsonObject? = runCatching {
        // Gson already buffers characters. Keep the strict UTF-8 decoding of Files.readString.
        Files.newInputStream(path).use { stream ->
            InputStreamReader(stream, Charsets.UTF_8.newDecoder()).use { reader ->
                JsonParser.parseReader(reader).asJsonObject
            }
        }
    }.getOrNull()

    private fun modInfo(mod: ModContainer) = ConflictMod(mod.metadata.id.take(MAX_TEXT), mod.metadata.version.friendlyString.take(MAX_TEXT))

    private fun versionOf(id: String) = FabricLoader.getInstance().getModContainer(id).map { it.metadata.version.friendlyString }.orElse("?")

    private fun file() = File(File(FabricLoader.getInstance().configDir.toFile(), DataManager.dataDir), FILE_NAME)

    private fun save(report: Report) {
        runCatching { file().apply { parentFile.mkdirs() }.writeText(json.encodeToString(report)) }
            .onFailure { SBOKotlin.logger.warn("[ModConflicts] could not save $FILE_NAME", it) }
    }

    private fun show(byHand: Boolean) {
        val report = report?.let(::withSettings) ?: return Chat.chat("§6[SBO] §eThe mod conflict report is unavailable.")
        save(report)
        if (report.failed.isEmpty()) {
            if (!byHand) return
            Chat.chat("§6[SBO] §aNo SBO feature is broken by another mod.")
        } else {
            val features = report.failed.asSequence().map { it.feature }.distinct().joinToString("§c, §e")
            val likely = report.suspects.asSequence().flatMap { it.mods }.distinct()
                .joinToString("§c, §e") { "${it.id} ${it.version}" }
                .ifEmpty { "unknown" }
            Chat.chat("§6[SBO] §cAnother mod breaks: §e$features§c. Likely: §e$likely§c.")
        }
        if (sent) return Chat.chat("§6[SBO] §7Report already sent this session, saved in config/${DataManager.dataDir}/$FILE_NAME.")
        Chat.clickableChat(
            "§6[SBO] §7Saved in config/${DataManager.dataDir}/$FILE_NAME. §e§l[Send report]",
            "Sends this report to the SBO Discord so we can fix it: SBO's versions, your SBO settings and the mods changing the same game code",
        ) { send() }
    }

    private fun send() {
        val report = report?.let(::withSettings) ?: return
        if (sent) return
        sent = true
        SboApi.infoReport(compactJson.encodeToString(report.copy(player = Player.getName())))
            .toJsonObject {
                if (it.getBoolean("Success")) Chat.chat("§6[SBO] §aReport sent, thanks!")
                else {
                    sent = false
                    Chat.chat("§6[SBO] §cThe report could not be sent, try again later with /$COMMAND.")
                }
            }
            .error {
                sent = false
                Chat.chat("§6[SBO] §cThe report could not be sent, try again later with /$COMMAND.")
            }
    }
}
