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
import net.sbo.mod.settings.Settings
import net.sbo.mod.utils.SoundHandler
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.events.SBOEvent
import net.sbo.mod.utils.events.SboModules
import net.sbo.mod.utils.time.TimeUtil
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.file.Path
import kotlin.jvm.optionals.getOrNull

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

object SBO : ClientModInitializer {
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

	val version: String by lazy { versionOf(MOD_ID) }
	val mcVersion: String by lazy { versionOf("minecraft") }

	private fun versionOf(modId: String): String =
		FabricLoader.getInstance().getModContainer(modId).getOrNull()?.metadata?.version?.friendlyString ?: "unknown"

	fun id(path: String, owner: String = MOD_ID): Identifier = Identifier.fromNamespaceAndPath(owner, path)

    /** @param id sets how long the toast stays. The default is 5 seconds */
    fun toast(title: Component, message: Component, id: SystemToast.SystemToastId = SystemToast.SystemToastId.PERIODIC_NOTIFICATION) {
        mc.gui.toastManager().addToast(
            SystemToast(id, title, message)
        )
    }

    fun openInBrowser(url: String) {
        //#if MC > 26.2
        //$$ Blaze3D.openUri(URI(url))
        //#else
        Util.getPlatform().openUri(url)
        //#endif
    }

	/**
	 * Starts the clock sync, loads the data files and starts the event bus.
	 * Then every @SboModule object runs its init(). A new feature needs no line here.
	 */
	override fun onInitializeClient() {
		logger.info("Initializing SBO, version: $version...")
		TimeUtil.start()
		DataManager.init()
		SBOEvent.init()
		SboModules.initAll()
		logger.info("SBO initialized successfully!")
	}
}
