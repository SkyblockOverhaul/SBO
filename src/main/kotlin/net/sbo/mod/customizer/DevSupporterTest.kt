package net.sbo.mod.customizer

import com.mojang.authlib.GameProfile
import java.util.UUID
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.player.RemotePlayer
import net.minecraft.world.entity.Entity
import net.sbo.mod.SBO.mc
import net.sbo.mod.customizer.data.CustomizerColors
import net.sbo.mod.customizer.data.CustomizerEffect
import net.sbo.mod.customizer.data.CustomizerListResponse
import net.sbo.mod.customizer.data.CustomizerLook
import net.sbo.mod.customizer.data.CustomizerMotion
import net.sbo.mod.customizer.data.CustomizerPlaces
import net.sbo.mod.customizer.data.PartColor
import net.sbo.mod.customizer.data.PlayerCustomizer
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * Dev client only: /sbodevsupporter tests how other supporters look in singleplayer.
 * spawn puts a fake supporter with a sample customizer next to you. dungeon and leave fake the Hypixel mode for Turn off in instances.
 * remove takes the fake supporter away. Release builds never register it.
 */
@SboModule
object DevSupporterTest {
    private val uuid = UUID.fromString("00000000-0000-4000-8000-0000000000d5")
    private const val NAME = "FakeSupporter"
    private var entity: RemotePlayer? = null

    private val sample = PlayerCustomizer(
        uuid = uuid.toString(),
        name = NAME,
        rank = "supporter",
        color = "#55FFFF",
        label = "Mythos Kills",
        value = "12,345",
        places = CustomizerPlaces(
            logo = TeamTagPlace.ALL.toList(), name = TeamTagPlace.ALL.toList(), level = TeamTagPlace.LEVEL.toList(),
            rank = TeamTagPlace.ALL.toList(), stat = listOf(TeamTagPlace.HEAD),
        ),
        colors = CustomizerColors(
            stat = PartColor("#FFAA00", to = "#FF55FF", effect = CustomizerEffect.WAVE, bold = true, before = "✦ ", after = " ✦"),
            name = PartColor("#55FFFF", to = "#FF55FF", effect = CustomizerEffect.WAVE, motion = CustomizerMotion.WAVY, bold = true, before = "★", after = "★"),
            level = PartColor("#FFFF55"),
            rank = PartColor("#FF5555", effect = CustomizerEffect.PULSE),
        ),
        look = CustomizerLook(size = 0.75f),
    )

    fun init() {
        if (!FabricLoader.getInstance().isDevelopmentEnvironment) return
        Register.command("sbodevsupporter", argName = "action") { args ->
            mc.schedule {
                when (args.firstOrNull()) {
                    "spawn" -> spawn()
                    "dungeon" -> setMode("dungeon")
                    "leave" -> setMode("")
                    "remove" -> remove()
                    else -> Chat.chat("§e/sbodevsupporter spawn|dungeon|leave|remove")
                }
            }
        }
    }

    private fun spawn() {
        val level = mc.level ?: return
        val player = mc.player ?: return
        inject()
        remove()
        val fake = RemotePlayer(level, GameProfile(uuid, NAME))
        fake.id = -424242
        fake.snapTo(player.x + 2, player.y, player.z, player.yRot + 180f, 0f)
        level.addEntity(fake)
        entity = fake
        Chat.chat("§aFake supporter spawned. inInstance=${HypixelModApi.inInstance}")
    }

    private fun remove() {
        entity?.remove(Entity.RemovalReason.DISCARDED)
        entity = null
    }

    /** Adds the sample to the current list through the private apply. */
    private fun inject() {
        val listField = SboCustomizer::class.java.getDeclaredField("lastList").apply { isAccessible = true }
        val last = listField.get(SboCustomizer) as CustomizerListResponse?
        val response = CustomizerListResponse(
            success = true,
            version = last?.version,
            customizers = last?.customizers.orEmpty().filter { it.uuid != sample.uuid } + sample,
            team = last?.team.orEmpty(),
            ranks = last?.ranks.orEmpty(),
        )
        SboCustomizer::class.java.getDeclaredMethod("apply", CustomizerListResponse::class.java)
            .apply { isAccessible = true }.invoke(SboCustomizer, response)
    }

    private fun setMode(mode: String) {
        HypixelModApi::class.java.getDeclaredField("mode").apply { isAccessible = true }.set(HypixelModApi, mode)
        SboCustomizer.relook()
        Chat.chat("§aMode now '$mode', inInstance=${HypixelModApi.inInstance}")
    }
}
