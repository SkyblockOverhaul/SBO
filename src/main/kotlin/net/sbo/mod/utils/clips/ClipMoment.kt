package net.sbo.mod.utils.clips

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

/** The drops and achievements of one moment, so they make one clip. Thread safe. */
class ClipMoment<T> {
    private val items = mutableListOf<T>()

    /** Adds [item], true if it is the first one: the caller then takes the clip later. */
    @Synchronized
    fun add(item: T): Boolean {
        items.add(item)
        return items.size == 1
    }

    @Synchronized
    fun take(): List<T> = items.toList().also { items.clear() }
}
