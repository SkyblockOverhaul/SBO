package net.sbo.mod.utils.events.impl.game

import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level

enum class PlayerInteractAction { USE_ITEM, USE_BLOCK }

/**
 * Called when the player interacts with the world.
 * @param action The action performed.
 * @param pos The position of the block interacted with, can be null.
 * @param player The player performing the action.
 * @param world The world the action is performed in.
 * @param isCanceled Whether the event is canceled. Can be modified by event listeners.
 */
class PlayerInteractEvent(
    val action: PlayerInteractAction,
    val pos: BlockPos?,
    val player: LocalPlayer,
    val world: Level,
    var isCanceled: Boolean = false
)
