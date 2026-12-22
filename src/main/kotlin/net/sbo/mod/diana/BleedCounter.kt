package net.sbo.mod.diana

import net.sbo.mod.utils.TextUtil.removeFormatting

/** Allow the Minotaur to arrive after the counter, or move ahead of it during a fight. */
internal class BleedCounter(private var lastSupported: Int) {
    var missingTicks = 0
        private set
    val hidden get() = missingTicks >= 100

    fun update(tick: Int, minotaurNearby: Boolean) {
        if (minotaurNearby) lastSupported = tick
        missingTicks = tick - lastSupported
    }

    companion object {
        private val counter = """☣\s*Bleeds:\s*(?:-|[0-9]+)""".toRegex()

        fun matches(name: String?): Boolean =
            name != null && "Bleeds" in name && counter.matches(name.removeFormatting().trim())

        fun near(dx: Double, dy: Double, dz: Double): Boolean =
            dx * dx + dz * dz <= 4.0 * 4.0 && dy in -5.0..5.0
    }
}
