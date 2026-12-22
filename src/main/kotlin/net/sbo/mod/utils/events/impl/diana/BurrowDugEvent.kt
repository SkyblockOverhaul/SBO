@file:CommonCode

package net.sbo.mod.utils.events.impl.diana

import net.sbo.mod.utils.events.annotations.CommonCode
/**
 * Event emitted for Griffin burrow chat that includes numbered chain progress.
 * The unnumbered mob spawn and treasure drop messages are handled in BurrowDetector.
 *
 * @param currentBurrow The current number of burrows dug.
 * @param maxBurrow     The maximum number of burrows that can be dug.
 * @param fromChainFinish Whether the numbered message was the chain completion announcement.
 */
class BurrowDugEvent (
    val currentBurrow: Int,
    val maxBurrow: Int,
    val fromChainFinish: Boolean = false
)
