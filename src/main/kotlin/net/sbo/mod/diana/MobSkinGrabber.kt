package net.sbo.mod.diana

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.entity.ClientAvatarEntity
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.ClientAsset
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.World
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Base64

/**
 * Dev client only: collects the textures of all Diana mobs near you in the Hub, also the ones other players dug out.
 * The Four Seasons Griffin skin changes them, so one mob can have many.
 * Writes skins.json and one png per texture to sbo_mob_skins in the game folder. Known textures survive a restart.
 * /sbodebugmobskins shows how many textures each mob has.
 */
@SboModule
object MobSkinGrabber {
    private const val SCAN_TICKS = 10
    private const val MAX_ID_OFFSET = 5
    private const val MAX_BODY_DISTANCE_SQR = 25.0
    /** Equipment arrives after the spawn. A younger mob without a head is not final yet. */
    private const val MIN_AGE_WITHOUT_TEXTURE = 20
    private val MOB_NAMES = DianaMob.entries.map { it.display } - CommonMob.SIAMESE_LYNXES.display +
        listOf("Bagheera", "Azrael")

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    private val folder: Path by lazy { mc.gameDirectory.toPath().resolve("sbo_mob_skins") }
    private val file: Path by lazy { folder.resolve("skins.json") }
    private val skins = LinkedHashMap<String, MobSkin>()

    /**
     * @property url null when the mob is a vanilla model without a skin or head
     * @property source skin for a player model, head for a worn player head, vanilla for neither
     */
    @Serializable
    private data class MobSkin(
        val mob: String,
        val entityType: String,
        val source: String,
        val url: String?,
        val model: String?
    ) {
        val key get() = "$mob|$entityType|$source|$url"
        val fileName get() = "${mob.replace(' ', '_')}_${url?.substringAfterLast('/')}.png"
    }

    fun init() {
        if (!FabricLoader.getInstance().isDevelopmentEnvironment) return
        try {
            if (Files.exists(file)) json.decodeFromString<List<MobSkin>>(Files.readString(file)).associateByTo(skins) { it.key }
        } catch (e: Exception) {
            SBO.logger.error("[MobSkinGrabber] Could not read $file, the grabber stays off so it is not overwritten", e)
            return
        }
        Register.command("sbodebugmobskins") { report() }
        Register.onTick(SCAN_TICKS) { if (World.isInHub()) mc.level?.let(::scan) }
    }

    private fun scan(level: ClientLevel) {
        for (entity in level.entitiesForRendering()) {
            if (entity is ArmorStand) {
                val mob = mobName(entity.customName?.string) ?: continue
                bodyOf(level, entity)?.let { grab(mob, it) }
            } else if (entity is LivingEntity && !entity.isRealPlayer()) {
                mobName(entity.name.string)?.let { grab(it, entity) }
            }
        }
    }

    private fun mobName(name: String?): String? {
        val clean = name?.removeFormatting() ?: return null
        return MOB_NAMES.firstOrNull { it in clean } ?: "Siamese Lynx".takeIf { it in clean }
    }

    private fun Entity.isRealPlayer() = this is Player && uuid.version() == 4

    /** A body that carries a mob name itself is left out. The scan already takes it by that name. */
    private fun bodyOf(level: ClientLevel, stand: ArmorStand): LivingEntity? =
        (-MAX_ID_OFFSET..MAX_ID_OFFSET).asSequence()
            .mapNotNull { level.getEntity(stand.id + it) as? LivingEntity }
            .filter { it !is ArmorStand && it !== mc.player && !it.isRealPlayer() && mobName(it.name.string) == null }
            .filter { it.distanceToSqr(stand) <= MAX_BODY_DISTANCE_SQR }
            .minByOrNull { it.distanceToSqr(stand) }

    private fun grab(mob: String, body: LivingEntity) {
        val type = BuiltInRegistries.ENTITY_TYPE.getKey(body.type).toString()
        val head = headUrl(body)
        if (head != null) add(MobSkin(mob, type, "head", head, null))
        if (body is ClientAvatarEntity) {
            val skin = body.skin
            val url = (skin.body() as? ClientAsset.DownloadedTexture)?.url() ?: return
            add(MobSkin(mob, type, "skin", url, skin.model().name.lowercase()))
        } else if (head == null && body.tickCount >= MIN_AGE_WITHOUT_TEXTURE) {
            add(MobSkin(mob, type, "vanilla", null, null))
        }
    }

    private fun headUrl(body: LivingEntity): String? {
        val profile = body.getItemBySlot(EquipmentSlot.HEAD).get(DataComponents.PROFILE) ?: return null
        val textures = profile.partialProfile().properties().get("textures").firstOrNull()?.value() ?: return null
        return runCatching {
            json.parseToJsonElement(String(Base64.getDecoder().decode(textures)))
                .jsonObject["textures"]?.jsonObject?.get("SKIN")?.jsonObject?.get("url")?.jsonPrimitive?.content
        }.getOrNull()
    }

    private fun add(found: MobSkin) {
        if (skins.putIfAbsent(found.key, found) != null) return
        save()
        Chat.chat("§6[SBO] §aNew texture: §e${found.mob} §7(${found.source}, ${found.entityType})")
        if (found.url != null) download(found.url, folder.resolve(found.fileName))
    }

    private fun save() {
        try {
            Files.createDirectories(folder)
            val temp = folder.resolve("skins.json.tmp")
            Files.writeString(temp, json.encodeToString(skins.values.sortedBy { it.mob }))
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            SBO.logger.error("[MobSkinGrabber] Could not save $file", e)
        }
    }

    /** Only loads from the Mojang texture host, the url comes from the server. */
    private fun download(url: String, target: Path) {
        val uri = runCatching { URI(url) }.getOrNull()?.takeIf { it.host == "textures.minecraft.net" } ?: return
        Thread.startVirtualThread {
            try {
                URI("https", uri.host, uri.path, null).toURL().openStream().use {
                    Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (e: Exception) {
                SBO.logger.error("[MobSkinGrabber] Could not download $url", e)
            }
        }
    }

    private fun report() {
        val counts = skins.values.groupingBy { it.mob }.eachCount()
        Chat.chat("§6[SBO] §eMob textures in $folder")
        for (mob in MOB_NAMES) {
            val count = counts[mob] ?: 0
            Chat.chat("§e$mob: ${if (count == 0) "§cmissing" else "§f$count"}")
        }
    }
}
