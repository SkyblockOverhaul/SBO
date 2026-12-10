package net.sbo.mod.utils.game

import net.minecraft.world.item.ItemStack

/** Compares item and components while ignoring stack size. */
internal fun ItemStack.hasSameItemAndComponents(other: ItemStack): Boolean =
    this === other ||
        (item === other.item && components === other.components) ||
        ItemStack.isSameItemSameComponents(this, other)
