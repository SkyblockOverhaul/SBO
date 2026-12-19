/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

@file:CommonCode

package net.sbo.mod.config

import net.sbo.mod.utils.events.annotations.CommonCode
/** "1.2.3" or "1.2.3-beta.4", build metadata after "+" is ignored. A beta comes before its release. */
class ModVersion private constructor(private val numbers: List<Int>, val beta: Int?) : Comparable<ModVersion> {

    val isBeta: Boolean get() = beta != null

    /**
     * Settings after this one are new in the release line of this version: for a beta the ones of that beta,
     * for a release the ones of all its betas and the release itself.
     */
    val lineStart: ModVersion get() = ModVersion(numbers, (beta ?: 1) - 1)

    override fun compareTo(other: ModVersion): Int {
        for (i in 0..<maxOf(numbers.size, other.numbers.size)) {
            val diff = numbers.getOrElse(i) { 0 } - other.numbers.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        if (beta == other.beta) return 0
        if (beta == null) return 1
        if (other.beta == null) return -1
        return beta.compareTo(other.beta)
    }

    override fun equals(other: Any?) = other is ModVersion && compareTo(other) == 0
    override fun hashCode() = numbers.dropLastWhile { it == 0 }.hashCode() * 31 + (beta ?: -1)
    override fun toString() = numbers.joinToString(".") + beta?.let { "-beta.$it" }.orEmpty()

    companion object {
        private val FORMAT = Regex("""(\d+(?:\.\d+)*)(?:-beta\.?(\d+))?""")

        fun parse(text: String?): ModVersion? {
            val match = FORMAT.matchEntire(text?.substringBefore('+')?.trim() ?: return null) ?: return null
            return ModVersion(match.groupValues[1].split('.').map { it.toInt() }, match.groupValues[2].toIntOrNull())
        }
    }
}
