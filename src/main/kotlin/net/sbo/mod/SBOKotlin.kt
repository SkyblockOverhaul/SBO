package net.sbo.mod

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
//#if MC > 26.2
//$$ import com.mojang.blaze3d.Blaze3D
//$$ import java.net.URI
//#else
import net.minecraft.util.Util
//#endif
import net.sbo.mod.compat.IrisCompatibility
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.DianaState
import net.sbo.mod.diana.tracker.MayorReset
import net.sbo.mod.diana.tracker.Tracker
import net.sbo.mod.diana.LootshareDisplay
import net.sbo.mod.diana.LootshareParty
import net.sbo.mod.diana.RareMobHighlight
import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.diana.MuteBuggedSpadeSounds
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.BurrowMap
import net.sbo.mod.diana.guesses.HubBoundsScan
import net.sbo.mod.diana.guesses.PreciseGuessBurrow
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.utils.hubcache.HubChunkCache
import net.sbo.mod.diana.sphinx.SphinxSolver
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.data.AccountSwitch
import net.sbo.mod.general.HelpCommand
import net.sbo.mod.general.PartyCommands
import net.sbo.mod.general.ModConflicts
import net.sbo.mod.customizer.DevSupporterTest
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.general.Pickuplog
import net.sbo.mod.guis.AchievementsGui
import net.sbo.mod.guis.events.EventsGui
import net.sbo.mod.guis.SoundsGui
import net.sbo.mod.guis.HubGui
import net.sbo.mod.overlays.*
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.partyfinder.HypixelPartyFinder
import net.sbo.mod.partyfinder.PartyEventHints
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.partyfinder.PartyFinderSocket
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.partyfinder.EventRecord
import net.sbo.mod.partyfinder.StatReporter
import net.sbo.mod.partyfinder.gui.PartyFinderGui
import net.sbo.mod.profileviewer.ProfileViewerGui
import net.sbo.mod.partyfinder.PartyPlayer
import net.sbo.mod.qol.LoadoutKeybinds
import net.sbo.mod.qol.MessageHider
import net.sbo.mod.settings.Settings
import net.sbo.mod.settings.SettingsChanges
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.utils.*
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.*
import net.sbo.mod.utils.game.InventoryUtils
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.game.Mayor
import net.sbo.mod.utils.game.TabList
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.http.ActiveUsers
import net.sbo.mod.utils.input.KeybindConflicts
import net.sbo.mod.utils.time.TimeUtil
import net.sbo.mod.utils.overlay.OverlayManager
import net.sbo.mod.utils.version.UpdateChecker
import net.sbo.mod.utils.waypoint.WaypointManager
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.file.Path
import java.util.regex.Pattern

fun openFolder(folder: File) {
    //#if MC > 26.2
    //$$ Blaze3D.openPath(folder.toPath())
    //#else
    Util.getPlatform().openFile(folder)
    //#endif
}

fun openPath(path: Path) {
    //#if MC > 26.2
    //$$ Blaze3D.openPath(path)
    //#else
    Util.getPlatform().openPath(path)
    //#endif
}

object SBOKotlin : ClientModInitializer {
	@JvmField
	val mc: Minecraft = Minecraft.getInstance()

	const val API_URL: String = "https://api.skyblockoverhaul.com"

	internal const val MOD_ID = "sbo"
	internal val logger = LoggerFactory.getLogger(MOD_ID)

	// Before the config registers, it drops the options that moved out of it (master volume, auto sync).
	// The account folder comes first, the accounts that used an older version get a copy of its files there, and settings
	// an earlier version kept in an account folder become the shared ones.
	init {
		SboFolder.migrate()
		SoundHandler.readLegacyMasterVolume()
		CloudSync.readLegacyAutoSync()
	}

	val settings = Settings.apply { load(SboFolder.shared) }

	lateinit var version: String
	lateinit var mcVersion: String

	fun id(path: String, owner: String = MOD_ID): Identifier = Identifier.fromNamespaceAndPath(owner, path)

    fun toast(title: Component, message: Component) {
        mc.toastManager.addToast(
            SystemToast.multiline(mc, SystemToast.SystemToastId.PERIODIC_NOTIFICATION, title, message)
        )
    }

    fun openInBrowser(url: String) {
        //#if MC > 26.2
        //$$ Blaze3D.openUri(URI(url))
        //#else
        Util.getPlatform().openUri(url)
        //#endif
    }

	override fun onInitializeClient() {
		version = FabricLoader.getInstance().getModContainer(MOD_ID)
			.map { it.metadata.version.friendlyString }
			.orElse("unknown")!!

		mcVersion = FabricLoader.getInstance().getModContainer("minecraft")
			.map { it.metadata.version.friendlyString }
			.orElse("unknown")!!

		logger.info("Initializing SBO, version: $version...")

		// Initialize Mayor Data
		Mayor.init()

        // Initialize scheduled tab list fetch
        TabList.init()

		// Check for updates
		UpdateChecker.init()

		// Load configuration and data
		DataManager.init()
		AccountSwitch.init()
		SettingsChanges.init()
		SboLook.init()

		// Load Custom Sound System
		SoundHandler.init()

		// Register Annotation Processor and Events
		SboEventGeneratedRegistry.registerAll()
		SBOEvent.init()
		DianaEvents.init()

		// load Main Features
		PartyCommands.init()
		val settingsWords = listOf("settings", "config")
		Register.command("sbo", argName = "settings", completions = { previous ->
			when {
				previous.isEmpty() -> settingsWords
				previous.size == 1 && previous[0].lowercase() in settingsWords -> HubGui.settingsPages
				else -> emptyList()
			}
		}) { args ->
			val settings = args.firstOrNull()?.lowercase() in settingsWords
			val rest = args.drop(1).joinToString(" ")
			mc.schedule { if (settings) HubGui.openSettings(rest) else HubGui.open() }
		}
		Register.command("sbosettings", "sboconfig", argName = "category|search", completions = { if (it.isEmpty()) HubGui.settingsPages else emptyList() }) { args ->
			mc.schedule { HubGui.openSettings(args.joinToString(" ")) }
		}

		PartyFinderGui.register()
		ProfileViewerGui.register()
		SoundsGui.register()
		GuideGui.register()
		AchievementsGui.register()
		EventsGui.register()
		HubGui.register()
		HelpCommand.init()
		HubBoundsScan.init()
		CloudSync.init()
		SboCustomizer.init()
		DevSupporterTest.init()
		ModConflicts.init()
		ClickActionManager.init()
		LoadoutKeybinds.init()
		KeybindConflicts.init()
		WaypointManager.init()
		HypixelModApi.init()
		PartyFinderManager.init()
		HypixelPartyFinder.init()
		PartyEventHints.init()
		PartyFinderSocket.init()
		OwnStats.init()
		StatReporter.init()
		EventRecord.init()
		BurrowDetector.init()
		BurrowMap.init()
		PreciseGuessBurrow.init()
		SpadeGuessOptimizer.init()
		HubChunkCache.init()
		TimeUtil.start()
		Tracker.init()
		PartyPlayer.init()
		Pickuplog.init()
		OverlayManager.init()
		SboTimerManager.init()
		DianaState.init()
		ItemPrices.init()
		ActiveUsers.init()
		Bobber.init()
		Legion.init()
		DianaStats.init()
		MagicFind.init()
		DianaMobs.init()
		DianaMobDetect.init()
		RareMobKillTime.init()
		DianaLoot.init()
		AchievementManager.init()
		MessageHider.init()
		SphinxSolver.init()
		RareMobHighlight.init()
		LootshareDisplay.init()
		LootshareParty.init()
		InventoryUtils.init()
		Chains.init()
		MuteBuggedSpadeSounds.init()
		CrownOfAvarice.init()

		Register.onTick(100) { unregister ->
			val player = mc.player
			if (player != null && World.isInSkyblock()) {
				if (UpdateChecker.isUpdateAvailable) UpdateChecker.printUpdateMessage()
				SettingsChanges.announce()
				MayorReset.check()
				PartyPlayer.load()
				unlockAchievement(38)
				if (!Debug.disableAutoTweaks) {
				    Register.onChatMessageCancelable(Pattern.compile("^§aMaximum Particles per Tick now: 50$")) { _, _, unregister ->
				        unregister()
				        false
				    }
				    Chat.command("particlequality extreme")
				}
				Register.onTick(100) { unregister ->
				    if (Debug.debugOnlyMessages) {
				        Chat.chat("§6[SBO] §cDebug messages are enabled! §eThis option is only intended to be used when instructed by a SBO developer to troubleshoot issues. Please disable the \"Debug Messages\" option from the Debug category within the /sbo settings menu unless you are troubleshooting issues. Having this option enabled WILL result in repeating, unwanted debug messages in chat during gameplay.", true)
				    }
				    val renderDist = mc.options.renderDistance().get()
				    if (renderDist < 8) {
				        Chat.chat("§6[SBO] §cLow render distance detected ($renderDist)! §eThis will negatively affect the Diana solvers. Please set your Render Distance to at least 8 from the vanilla options menu.", true)
				    }
				    unregister()
				}
				unregister()
			}
		}

		if (FabricLoader.getInstance().isModLoaded("iris")) {
		    IrisCompatibility.init()
		}

		logger.info("SBO initialized successfully!")
	}
}
