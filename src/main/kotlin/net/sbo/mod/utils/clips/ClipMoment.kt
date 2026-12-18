package net.sbo.mod.utils.clips

import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** One drop or achievement of a clip. [title] leads the clip name, [short] lists it after another drop. */
data class ClipPart(val title: String, val short: String, val isDrop: Boolean) {
    companion object {
        /** [name] like "Chimera Drop", [number] its count. */
        fun drop(name: String, number: Int) = ClipPart("$name #$number", name.removeSuffix(" Drop"), isDrop = true)

        fun achievement(name: String) = ClipPart("Achievement $name", name, isDrop = false)

        /**
         * The name of a clip of [parts]: the first drop leads, the other drops follow by name and achievements only as
         * a count ("Chimera Drop #2 + Mythological Dye, 3 achievements"). Without a drop the first achievement leads.
         */
        fun title(parts: List<ClipPart>): String {
            val drops = parts.filter { it.isDrop }
            val achievements = parts.filterNot { it.isDrop }
            val lead = drops.firstOrNull() ?: achievements.firstOrNull() ?: return "Clip"
            if (!lead.isDrop) return lead.title + if (achievements.size > 1) " + ${achievements.size - 1} more" else ""
            val extras = drops.drop(1).map { it.short } + when (achievements.size) {
                0 -> emptyList()
                1 -> listOf("1 achievement")
                else -> listOf("${achievements.size} achievements")
            }
            return lead.title + if (extras.isEmpty()) "" else " + " + extras.joinToString(", ")
        }
    }
}

/**
 * The drops and achievements of one moment, so they make one clip. Achievements unlock one a second after their drop,
 * so the moment stays open [QUIET_MS] after its latest part, at least the hold of its first and at most [MAX_MS].
 * Thread safe.
 */
class ClipMoment<T>(private val clock: () -> Long = System::currentTimeMillis) {
    private val items = mutableListOf<T>()
    private var firstAt = 0L
    private var lastAt = 0L
    private var holdMs = 0L

    /** [openMs]: how long after the first part it closed. */
    data class Closed<T>(val items: List<T>, val openMs: Long)

    /** Adds [item], true if it opens the moment: the caller then calls [takeWhenClosed]. */
    @Synchronized
    fun add(item: T, holdMs: Long = 0): Boolean {
        val now = clock()
        items.add(item)
        lastAt = now
        if (items.size > 1) return false
        firstAt = now
        this.holdMs = holdMs
        return true
    }

    @Synchronized
    fun closesAt(): Long = maxOf(firstAt + holdMs, minOf(lastAt + QUIET_MS, firstAt + MAX_MS))

    /** The parts if the moment has closed, null while it is still open. */
    @Synchronized
    fun takeIfClosed(): Closed<T>? {
        val now = clock()
        if (now < closesAt()) return null
        return Closed(items.toList(), now - firstAt).also { items.clear() }
    }

    fun takeWhenClosed(executor: ScheduledExecutorService, onClosed: (Closed<T>) -> Unit) {
        executor.schedule({
            val closed = takeIfClosed() ?: return@schedule takeWhenClosed(executor, onClosed)
            onClosed(closed)
        }, maxOf(0L, closesAt() - clock()), TimeUnit.MILLISECONDS)
    }

    companion object {
        const val QUIET_MS = 2_000L
        const val MAX_MS = 10_000L
    }
}
