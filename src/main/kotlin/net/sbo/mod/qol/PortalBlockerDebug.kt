package net.sbo.mod.qol

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.core.BlockPos
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaState
import net.sbo.mod.settings.categories.Tools
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.render.SboRenderLayers

/** Temporary floor overlay for checking the two Hub portals in game. */
@SboModule
object PortalBlockerDebug : LevelRenderEvents.CollectSubmits {
    internal val red = 0xBFFF2020.toInt()
    internal val orange = 0xBFFF9000.toInt()
    private var visible = false
    private val cells by lazy {
        highlights(PortalBlocker.spiderBlocks(), PortalBlocker.CLEARANCE) +
            highlights(RiftAccessBlocker.portalBlocks(), RiftAccessBlocker.LOOK_AHEAD.toInt())
    }

    fun init() {
        Register.command("sbodebugportalblocker") {
            visible = !visible
            if (!visible) {
                Chat.chat("§6[SBO] §ePortal block highlights off.")
                return@command
            }
            val status = when {
                !World.isInHub() -> "Outside the Hub"
                !Tools.preventRiftEntry -> "Portal Blocker is off"
                !DianaState.hasSpade -> "No Diana spade detected"
                Tools.blockedPortals.isEmpty() -> "No portals selected"
                else -> "Blocking " + Tools.blockedPortals.joinToString { it.label }
            }
            Chat.chat("§6[SBO] §cRed §7marks portal blocks. §6Orange §7marks the perimeter. §e$status.")
        }
        LevelRenderEvents.COLLECT_SUBMITS.register(this)
    }

    internal fun highlights(blocks: List<BlockPos>, radius: Int): Map<BlockPos, Int> = buildMap {
        for (block in blocks) put(block, red)
        for (block in blocks) {
            for (dx in -radius..radius) for (dz in -radius..radius) {
                putIfAbsent(block.offset(dx, 0, dz), orange)
            }
        }
    }

    override fun collectSubmits(context: LevelRenderContext) {
        if (!visible || !World.isInHub()) return
        val level = mc.level ?: return
        val camera = context.gameRenderer().mainCamera().position()
        val nearby = cells.filterKeys { camera.distanceToSqr(it.x.toDouble(), it.y.toDouble(), it.z.toDouble()) < 32 * 32 }
        if (nearby.isEmpty()) return

        // The grass behind the launch pad is one block lower. Sample it before submitting geometry.
        val tiles = nearby.map { (block, color) ->
            val floor = if (level.getBlockState(block).isAir) block.below() else block
            floor to color
        }
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), SboRenderLayers.QUADS_THROUGH_WALLS) { pose, consumer ->
            for ((block, color) in tiles) {
                val x = (block.x - camera.x).toFloat()
                val y = (block.y + 1.01 - camera.y).toFloat()
                val z = (block.z - camera.z).toFloat()
                // Leave a narrow gap so adjacent blocks can be counted from above.
                consumer.addVertex(pose, x + 0.02f, y, z + 0.02f).setColor(color)
                consumer.addVertex(pose, x + 0.02f, y, z + 0.98f).setColor(color)
                consumer.addVertex(pose, x + 0.98f, y, z + 0.98f).setColor(color)
                consumer.addVertex(pose, x + 0.98f, y, z + 0.02f).setColor(color)
            }
        }
    }
}
