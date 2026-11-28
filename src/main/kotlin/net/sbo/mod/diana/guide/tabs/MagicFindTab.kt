package net.sbo.mod.diana.guide.tabs

import java.util.Locale
import net.sbo.guilib.core.dom.component
import net.sbo.guilib.core.dsl.NodeBuilder
import net.sbo.guilib.core.dsl.button
import net.sbo.guilib.core.dsl.details
import net.sbo.guilib.core.dsl.div
import net.sbo.guilib.core.dsl.span
import net.sbo.guilib.core.dsl.tooltip
import net.sbo.mod.diana.guide.DianaGuide
import net.sbo.mod.diana.guide.GearScan
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.diana.guide.MfSource
import net.sbo.mod.diana.guide.ScannedSlot
import net.sbo.mod.diana.guide.SlotState
import net.sbo.mod.diana.guide.ago
import net.sbo.mod.diana.guide.attributes.AttributeShopping
import net.sbo.mod.diana.guide.attributes.ATTRIBUTE_SHARDS
import net.sbo.mod.diana.guide.attributes.AttrRow
import net.sbo.mod.diana.guide.attributes.attrRows
import net.sbo.mod.diana.guide.menus.BestiaryReader
import net.sbo.mod.diana.guide.menus.EventTasksReader
import net.sbo.mod.diana.guide.menus.MenuGuide
import net.sbo.mod.diana.guide.menus.MenuPath
import net.sbo.mod.diana.guide.menus.StatsMenuReader
import net.sbo.mod.utils.game.ItemPrices

/** Whether the player has a Magic Find source. Sometimes is for sources that only count some of the time. */
internal enum class MfState { HAVE, MISSING, UNKNOWN, SOMETIMES }

/** The guide group of the sources that only count some of the time. They are never in the total. */
private const val SOMETIMES_GROUP = "Only sometimes"

/**
 * One row of the Magic Find table.
 *
 * @property from where the state comes from: "/stats" or "Item" or "Guide"
 * @property value the read Magic Find when known and the guide value otherwise
 * @property price the price of the source when it is missing and can be bought
 * @property scope the mob type the source only counts against. Such a row is left out of the total
 * @property buy the command that searches the missing item like "bz Booster Cookie" or "ahs Golden Fleece"
 * @property priceNote where a price that is not from the bazaar or the auction house comes from
 * @property extra the source is on an item but not in the /stats read, like a weapon that was not held. It is added to
 * the /stats total
 */
internal data class MfRow(
    val name: String,
    val group: String,
    val from: String,
    val value: Double,
    val state: MfState,
    val price: Long?,
    val grind: Boolean,
    val scope: String? = null,
    val extra: Boolean = false,
    val buy: String? = null,
    val priceNote: String? = null
) {
    val perMf: Double? get() = price?.takeIf { value > 0 }?.let { it / value }
}

private enum class MfSort(val label: String, val firstDir: Int, val numeric: Boolean) {
    NAME("Source", 1, false), FROM("From", 1, false), MF("MF", -1, true),
    STATUS("Status", 1, false), PRICE("Price", 1, true), PER_MF("Per MF", 1, true)
}

private data class MfProps(val guide: DianaGuide, val scanned: List<ScannedSlot>, val owned: Set<String>?, val now: Long)

internal fun NodeBuilder.magicFindTab(guide: DianaGuide, scanned: List<ScannedSlot>, owned: Set<String>?, now: Long) {
    MagicFindView(MfProps(guide, scanned, owned, now))
}

/**
 * The Magic Find tab. Every source of the guide with whether the player has it, its price and coins per Magic Find.
 * Sources from the /stats pages that the guide does not list are added at the end. The header buttons sort the table.
 * The first click uses the useful direction, the second flips it and the third goes back to the groups.
 */
private val MagicFindView = component<MfProps>("DianaMagicFind") { (guide, scanned, owned, now) ->
    var sort by useState<MfSort?>(null)
    var dir by useState(1)
    var missingOnly by useState(false)
    val all = mfRows(guide, scanned, owned)
    val rows = all.filter { !missingOnly || it.state == MfState.MISSING }
    val counted = all.filter { it.state == MfState.HAVE && it.scope == null && it.group != SOMETIMES_GROUP }
    val total = StatsMenuReader.total?.let { it + counted.filter { row -> row.extra }.sumOf { row -> row.value } }
        ?: counted.sumOf { it.value }
    val readAt = StatsMenuReader.readAt

    var perMobOpen by useState(MfSections.perMob)
    var sourcesOpen by useState(MfSections.sources)

    div(className = "dg-toolbar") {
        val totalParts = StatsMenuReader.sources.orEmpty().toList().sortedByDescending { it.second }
            .map { it.first to it.second } + counted.filter { it.extra }.map { "${it.name} (on the item)" to it.value }
        breakdown("Magic Find from /stats", totalParts.map { it.first to "+${number(it.second)}" }, number(total)) {
            span(className = "dg-stat") {
                span(className = "dg-stat-name") { +"Magic Find " }
                +"${number(total)} of ${number(guide.magicFind.max)} guide max"
            }
        }
        span(className = "dg-hint dg-grow") {
            +when {
                readAt == null -> "Not read yet. Open Flat Bonuses in /stats once with Group By Category and Flatten Stats Menu off."
                !StatsMenuReader.complete -> "Read ${ago(now - readAt)}. Open Flat Bonuses too for every source."
                else -> "Read from /stats ${ago(now - readAt)}."
            }
        }
    }

    details("Magic Find per mob", open = perMobOpen, onToggle = {
        perMobOpen = it
        MfSections.perMob = it
    }, className = "dg-article dg-mf-part", key = "permob") {
        perMob(guide, all, total, now)
    }

    details("Sources", open = sourcesOpen, onToggle = {
        sourcesOpen = it
        MfSections.sources = it
    }, className = "dg-article dg-mf-part", key = "sources") {
        div(className = "dg-toolbar dg-part-bar") {
            button(className = if (!missingOnly) "dg-filter on" else "dg-filter", onClick = { missingOnly = false }) { +"All" }
            button(className = if (missingOnly) "dg-filter on" else "dg-filter", onClick = { missingOnly = true }) { +"Missing only" }
            div(className = "dg-grow")
            menuButton(MenuGuide.MAGIC_FIND, "Update Magic Find", "/stats", "until Flat Bonuses")
            menuButton(MenuGuide.EVENT_TASKS, "Update Event Tasks", "/sblevel", "until the Event Tasks for the Carnival perk and the stews")
        }
        div(className = "dg-mf-row head") {
            MfSort.entries.forEach { key ->
                val active = sort == key
                button(className = "dg-sort" + (if (key.numeric) " num" else "") + (if (active) " on" else ""), key = key.name, onClick = {
                    when {
                        sort != key -> {
                            sort = key
                            dir = key.firstDir
                        }
                        dir == key.firstDir -> dir = -dir
                        else -> sort = null
                    }
                }) { +(key.label + if (active) (if (dir == 1) " ▲" else " ▼") else "") }
            }
        }
        val current = sort
        if (current == null) {
            rows.groupBy { it.group }.forEach { (group, list) ->
                div(className = "dg-section", key = "group:$group") {
                    +group
                    if (group == SOMETIMES_GROUP) span(className = "dg-hint") { +"not in the total" }
                }
                list.forEach { mfRow(it) }
            }
        } else {
            sorted(rows, current, dir).forEach { mfRow(it) }
        }
        if (rows.isEmpty()) div(className = "dg-hint") { +"Nothing missing. Your Magic Find matches the guide." }
    }
}

/** Which parts of the Magic Find tab are open. Kept until the game closes. */
private object MfSections {
    var perMob = true
    var sources = true
}

/** A button that opens [path] and outlines where to click. The guide opens on this tab again when the menu is closed. */
private fun NodeBuilder.menuButton(path: MenuPath, label: String, command: String, until: String) {
    button(
        disabled = !GearScan.onSkyblock(),
        title = if (GearScan.onSkyblock()) "Opens $command and outlines where to click $until. Reading it updates this list" else "Join SkyBlock to open $command",
        onClick = { MenuGuide.start(path) { GuideGui.open("mf") } }
    ) { +label }
}

/** The coins to max an attribute. All its shards when the level is not known or it reads as maxed. */
private fun attrCoins(row: AttrRow): Long? {
    val price = row.price ?: return null
    val shards = row.shards?.takeIf { it > 0 } ?: ATTRIBUTE_SHARDS[row.attr.rarity].orEmpty().sum()
    return (shards * price).takeIf { it > 0 }
}

/** Whether the item of the slot of [source] is there and has its enchant at the level the guide wants. */
private fun slotState(source: MfSource, scanned: List<ScannedSlot>): MfState {
    val slot = scanned.firstOrNull { it.slot.key == source.slot }
    return when {
        slot == null || slot.state == SlotState.UNKNOWN -> MfState.UNKNOWN
        slot.state == SlotState.MISSING -> MfState.MISSING
        source.enchant != null -> if ((slot.enchants?.get(source.enchant) ?: 0) >= (source.level ?: 1)) MfState.HAVE else MfState.MISSING
        else -> MfState.HAVE
    }
}

/**
 * One line per Diana mob from the Bestiary. Its Magic Find is the /stats [total] plus its Bestiary Magic Find plus every
 * source the player has that only counts against one of its mob types like the Daedalus Blade or the Carnival perk.
 * The fortune attributes like Mythological Fortune add their Magic Find against their mob type too.
 */
private fun NodeBuilder.perMob(guide: DianaGuide, all: List<MfRow>, total: Double, now: Long) {
    val mobs = BestiaryReader.mobs
    val fortunes = attrRows(guide, AttributeShopping.profileLevels).filter { it.attr.magicFindAgainst != null && (it.level ?: 0) > 0 }
    val readAt = BestiaryReader.readAt
    div(className = "dg-toolbar dg-part-bar") {
        span(className = "dg-hint dg-grow") {
            +if (readAt == null) "Open the Mythological Creatures in /bestiary once." else "/stats plus Bestiary plus what only counts against the mob. Bestiary read ${ago(now - readAt)}."
        }
        menuButton(MenuGuide.BESTIARY, "Update Bestiary", "/bestiary", "until the Mythological Creatures")
    }
    if (mobs.isNullOrEmpty()) return
    div(className = "dg-mob-row head", key = "mob:head") {
        span { +"Mob" }
        span { +"Types" }
        span(className = "dg-value") { +"Bestiary" }
        span(className = "dg-value", title = "Magic Find not in /stats that only counts against this mob, like the Daedalus Blade or the Carnival perk") { +"Diana only" }
        span(className = "dg-value") { +"Total" }
    }
    mobs.forEach { (name, mob) ->
        val scoped = all.filter { row ->
            row.state == MfState.HAVE && row.scope != null && mob.types.any { it.equals(row.scope, ignoreCase = true) }
        }.map { it.name to it.value } + fortunes.filter { row ->
            mob.types.any { it.equals(row.attr.magicFindAgainst, ignoreCase = true) }
        }.map { "${it.attr.name} Shard (Level ${it.level})" to (it.level ?: 0) * it.attr.magicFindPerLevel }
        val extras = scoped.sumOf { it.second }
        val max = mob.maxMagicFind?.takeIf { it > mob.magicFind }
        div(className = "dg-mob-row" + if (max != null) " low" else "", key = "mob:$name") {
            span(className = "dg-name") { +name }
            span(className = "dg-hint") { +mob.types.filter { it != "Mythological" }.joinToString(", ") }
            val bestiaryParts = listOfNotNull(
                "Tier" to mob.tier.toString(),
                "Magic Find" to "+${number(mob.magicFind)}",
                if (mob.tier > 0) "Per tier" to "+${number(mob.magicFind / mob.tier)}" else null,
                mob.maxMagicFind?.let { "At the highest tier" to "+${number(it)}" }
            )
            breakdown("$name Bestiary", bestiaryParts, null) {
                span(className = "dg-value") { +("+${number(mob.magicFind)}" + (max?.let { " of ${number(it)}" } ?: "")) }
            }
            breakdown("Only against $name", scoped.map { it.first to "+${number(it.second)}" }, number(extras)) {
                span(className = "dg-value") { +"+${number(extras)}" }
            }
            val sum = total + mob.magicFind + extras
            val sumParts = listOf("/stats" to total, "Bestiary" to mob.magicFind) + scoped
            breakdown("Magic Find against $name", sumParts.map { it.first to "+${number(it.second)}" }, number(sum)) {
                span(className = "dg-value total") { +number(sum) }
            }
        }
    }
}

/**
 * A hover breakdown around [anchor]: a title, one line per part with the value on the right and the [sum] under a
 * line. Without a sum the parts are just facts like the tier.
 */
private fun NodeBuilder.breakdown(title: String, parts: List<Pair<String, String>>, sum: String?, anchor: NodeBuilder.() -> Unit) {
    tooltip(content = {
        div(className = "dg-bd-title") { +title }
        if (parts.isEmpty()) div(className = "dg-bd-row") { span(className = "dg-bd-name") { +"Nothing" } }
        parts.forEachIndexed { i, (name, value) ->
            div(className = "dg-bd-row", key = "part$i") {
                span(className = "dg-bd-name") { +name }
                span(className = "dg-bd-value") { +value }
            }
        }
        sum?.let {
            div(className = "dg-bd-row sum") {
                span(className = "dg-bd-name") { +"Total" }
                span(className = "dg-bd-value") { +it }
            }
        }
    }, placement = "left", className = "dg-bd", children = anchor)
}

/** Rows without a value for the sorted column always go last. */
private fun sorted(rows: List<MfRow>, sort: MfSort, dir: Int): List<MfRow> {
    val key: (MfRow) -> Comparable<*>? = when (sort) {
        MfSort.NAME -> { r -> r.name.lowercase() }
        MfSort.FROM -> { r -> r.from }
        MfSort.MF -> { r -> r.value }
        MfSort.STATUS -> { r -> r.state.ordinal }
        MfSort.PRICE -> { r -> r.price }
        MfSort.PER_MF -> { r -> r.perMf }
    }
    val (known, unknown) = rows.partition { key(it) != null }
    @Suppress("UNCHECKED_CAST")
    val ordered = known.sortedWith { a, b -> (key(a) as Comparable<Any>).compareTo(key(b) as Any) * dir }
    return ordered + unknown
}

/**
 * One source with a small tag of the mobs its Magic Find counts against. A missing source with a bazaar or auction
 * house price is a button that searches it there. Closing that menu opens the guide on this tab again.
 */
private fun NodeBuilder.mfRow(row: MfRow) {
    val buy = row.buy?.takeIf { GearScan.onSkyblock() }
    div(
        className = "dg-mf-row" + if (buy != null) " buy" else "",
        key = "${row.group}:${row.name}",
        title = buy?.let { if (it.startsWith("bz ")) "Search it on the bazaar" else "Search it on the auction house" },
        onClick = if (buy != null) ({ MenuGuide.follow(buy) { GuideGui.open("mf") } }) else null
    ) {
        div(className = "dg-mf-name") {
            span(className = "dg-name") { +row.name }
            span(
                className = "dg-mf-scope" + if (row.scope != null) " only" else "",
                title = if (row.scope != null) "Only counts against ${row.scope} mobs and is not in /stats" else "Counts against every mob"
            ) { +(row.scope ?: "All mobs") }
        }
        span(className = "dg-hint") { +row.from }
        span(className = "dg-value") { +"+${number(row.value)}" }
        span(className = "dg-chip ${row.state.name.lowercase()}") {
            +when (row.state) {
                MfState.HAVE -> "✓ Have"
                MfState.MISSING -> "Missing"
                MfState.UNKNOWN -> "? Unknown"
                MfState.SOMETIMES -> "Reminder"
            }
        }
        span(className = "dg-value" + if (buy != null) " dg-buy" else "", title = row.priceNote) {
            +when {
                row.state != MfState.MISSING -> "-"
                row.price != null -> short(row.price.toDouble()) + if (buy != null) " ›" else ""
                row.grind -> "Grind"
                else -> "No price"
            }
        }
        span(className = "dg-value") { +(row.perMf?.let(::short) ?: "-") }
    }
}

/**
 * The guide sources compared with what was read. A /stats source counts as missing only after the full Flat Bonuses
 * page was read. Before that it is unknown.
 */
internal fun mfRows(guide: DianaGuide, scanned: List<ScannedSlot>, owned: Set<String>?): List<MfRow> {
    val read = StatsMenuReader.sources
    val attributes = attrRows(guide, AttributeShopping.profileLevels)
    val used = HashSet<String>()
    val rows = guide.magicFind.sources.map { source ->
        var value = source.value
        var extra = false
        val (state, from) = when {
            source.stats != null -> {
                val names = source.stats.split("|")
                val hit = read?.entries?.firstOrNull { (name, _) ->
                    names.any { if (source.exact) name.equals(it, ignoreCase = true) else name.contains(it, ignoreCase = true) }
                }
                hit?.let {
                    used += it.key
                    value = it.value
                }
                val onItem = if (hit == null && source.slot != null) slotState(source, scanned) else null
                when {
                    hit != null -> MfState.HAVE to "/stats"
                    onItem == MfState.HAVE -> {
                        extra = true
                        MfState.HAVE to "Item"
                    }
                    source.sometimes -> MfState.SOMETIMES to "/stats"
                    read == null -> (onItem ?: MfState.UNKNOWN) to "/stats"
                    StatsMenuReader.complete -> MfState.MISSING to "/stats"
                    else -> MfState.UNKNOWN to "/stats"
                }
            }
            source.sometimes && source.item != null -> when {
                owned == null -> MfState.UNKNOWN
                source.item in owned -> MfState.HAVE
                else -> MfState.MISSING
            } to "Item"
            source.sometimes -> MfState.SOMETIMES to "Guide"
            source.slot != null -> {
                if (source.enchant == null) scanned.firstOrNull { it.slot.key == source.slot }?.magicFind?.toDoubleOrNull()?.let { value = it }
                slotState(source, scanned) to "Item"
            }
            source.task != null -> {
                val task = EventTasksReader.find(source.task)
                val level = task?.level
                val max = task?.max
                when {
                    task == null -> MfState.UNKNOWN
                    task.done -> MfState.HAVE
                    level != null && max != null && level > 0 -> {
                        value = source.value * level / max
                        MfState.HAVE
                    }
                    else -> MfState.MISSING
                } to "/sblevel"
            }
            else -> MfState.UNKNOWN to "Not in /stats"
        }
        val attr = source.attribute?.let { key -> attributes.firstOrNull { it.attr.key == key } }
        val price = when {
            state != MfState.MISSING -> null
            source.fixedPrice != null -> source.fixedPrice
            attr != null -> attrCoins(attr)
            else -> source.price?.let { ItemPrices.getItemPrice(it).takeIf { p -> p > 0 } }
        }
        val buy = when {
            price == null || source.fixedPrice != null -> null
            attr != null -> "bz ${attr.attr.name} Shard"
            else -> source.price?.let { id ->
                val term = source.buy ?: source.name
                if (ItemPrices.onBazaar(id)) "bz $term" else "ahs $term"
            }
        }
        MfRow(source.name, source.group, from, value, state, price, source.grind, source.scope, extra, buy, source.priceNote)
    }
    val others = read.orEmpty().filterKeys { it !in used }.map { (name, value) ->
        MfRow(name, "Other sources in /stats", "/stats", value, MfState.HAVE, null, false)
    }
    return rows + others
}

private fun number(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.ROOT, "%.1f", value)

private fun short(value: Double): String = when {
    value >= 1e9 -> String.format(Locale.ROOT, "%.2fB", value / 1e9)
    value >= 1e6 -> String.format(Locale.ROOT, "%.1fM", value / 1e6)
    value >= 1e3 -> String.format(Locale.ROOT, "%.1fk", value / 1e3)
    else -> value.toLong().toString()
}
