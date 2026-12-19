package net.sbo.mod.diana.guide.tabs

import java.lang.management.ManagementFactory
import java.util.Locale
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.details
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.tooltip
import net.sbo.mod.diana.guide.CakeRead
import net.sbo.mod.diana.guide.CenturyCakes
import net.sbo.mod.diana.guide.DianaGuide
import net.sbo.mod.diana.guide.GearScan
import net.sbo.mod.diana.guide.GuideApi
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.diana.guide.MfSource
import net.sbo.mod.diana.guide.PET_TIERS
import net.sbo.mod.diana.guide.ScannedSlot
import net.sbo.mod.diana.guide.SlotState
import net.sbo.mod.diana.guide.ago
import net.sbo.mod.diana.guide.attributes.AttributeShopping
import net.sbo.mod.diana.guide.attributes.ATTRIBUTE_SHARDS
import net.sbo.mod.diana.guide.attributes.AttrRow
import net.sbo.mod.diana.guide.attributes.attrRows
import net.sbo.mod.diana.guide.menus.BestiaryMob
import net.sbo.mod.diana.guide.menus.BestiaryReader
import net.sbo.mod.diana.guide.menus.EventTasksReader
import net.sbo.mod.diana.guide.menus.TaskRead
import net.sbo.mod.diana.guide.menus.MenuGuide
import net.sbo.mod.diana.guide.menus.MenuPath
import net.sbo.mod.diana.guide.menus.StatRead
import net.sbo.mod.diana.guide.menus.StatsMenuReader
import net.sbo.mod.utils.data.SkyBlockProfile
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.time.TimeUtil

/**
 * Whether the player has a Magic Find source. Partial is a source the player has below its full value like a Pet Score
 * of 11 out of 13. Sometimes is for sources that only count some of the time.
 */
internal enum class MfState {
    HAVE, PARTIAL, MISSING, UNKNOWN, SOMETIMES;

    /** True when the source adds its value to the total. */
    val counts: Boolean get() = this == HAVE || this == PARTIAL
}

/** The group of the /stats sources the guide does not list. */
private const val OTHER_GROUP = "Other sources in /stats"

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
 * @property obtain a short word for how to get a source without a price like "Brew"
 * @property guideValue the value the guide gives the source
 * @property full the value of the source when it is maxed. Shown on a partial row
 * @property extra the source is on an item but not in the /stats read, like a weapon that was not held. It is added to
 * the /stats total
 * @property cake when the Century Cake of this row was eaten. Null for other sources and while it is unknown
 * @property cakeUnknown a Century Cake that SBO did not see being eaten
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
    val priceNote: String? = null,
    val obtain: String? = null,
    val guideValue: Double = 0.0,
    val full: Double? = null,
    val cake: CakeRead? = null,
    val cakeUnknown: Boolean = false
) {
    val perMf: Double? get() = price?.takeIf { value > 0 }?.let { it / value }
}

private enum class MfSort(val firstDir: Int, val numeric: Boolean) {
    NAME(1, false), FROM(1, false), VALUE(-1, true), STATUS(1, false), PRICE(1, true), PER_VALUE(1, true);

    fun label(short: String): String = when (this) {
        NAME -> "Source"
        FROM -> "From"
        VALUE -> short
        STATUS -> "Status"
        PRICE -> "Price"
        PER_VALUE -> "Per $short"
    }
}

/**
 * A menu the sources tab can open to read it again.
 *
 * @property until where the outline leads like "until Flat Bonuses"
 * @property readAt when the menu was read last. Null before the first read
 */
internal class StatMenu(val path: MenuPath, val label: String, val command: String, val until: String, val readAt: () -> Long?)

/** When the game was started, in epoch milliseconds like the [StatMenu.readAt] of the menu readers. */
private val GAME_STARTED_AT: Long = ManagementFactory.getRuntimeMXBean().startTime

/**
 * What a sources tab shows: Magic Find or Tracking. Both use the same table of guide sources.
 *
 * @property short the short name in the column headers like "MF"
 * @property tab the tab the guide opens on again after a menu was closed
 * @property perMob the Magic Find per mob part is shown
 * @property scopeTags every row has a tag of the mobs it counts against
 * @property rowTotal the total is the sum of the guide rows the player has and the max the sum of their guide values,
 * without the sources that only count some of the time or against some mobs and without other /stats sources. So the
 * total never goes over the max. A row read higher than the guide value counts with the read value in both
 */
internal class StatConfig(
    val label: String,
    val short: String,
    val tab: String,
    val reader: StatRead,
    val sources: (DianaGuide) -> List<MfSource>,
    val max: (DianaGuide) -> Double,
    val menus: List<StatMenu>,
    val perMob: Boolean = false,
    val scopeTags: Boolean = false,
    val rowTotal: Boolean = false
)

internal val MAGIC_FIND = StatConfig(
    "Magic Find", "MF", "mf", StatsMenuReader.magicFind, { it.magicFind.sources }, { it.magicFind.max },
    listOf(
        StatMenu(MenuGuide.MAGIC_FIND, "Update Magic Find", "/stats", "until Flat Bonuses") { StatsMenuReader.magicFind.readAt },
        StatMenu(MenuGuide.EVENT_TASKS, "Update Event Tasks", "/sblevel", "until the Event Tasks for the Carnival perk and the stews") { EventTasksReader.readAt }
    ),
    perMob = true,
    scopeTags = true,
    rowTotal = true
)

internal val TRACKING = StatConfig(
    "Tracking", "Tracking", "tracking", StatsMenuReader.tracking, { it.tracking.sources }, { it.tracking.max },
    listOf(
        StatMenu(MenuGuide.TRACKING, "Update Tracking", "/stats", "until the Tracking Flat Bonuses") { StatsMenuReader.tracking.readAt },
        StatMenu(MenuGuide.EVENT_TASKS, "Update Event Tasks", "/sblevel", "until the Event Tasks for the Carnival perk") { EventTasksReader.readAt }
    ),
    rowTotal = true
)

/** @property anywhere the slot items from anywhere the player has them, see [GearScan.anywhere] */
private data class MfProps(
    val config: StatConfig,
    val guide: DianaGuide,
    val scanned: List<ScannedSlot>,
    val anywhere: List<ScannedSlot>,
    val owned: Set<String>?,
    val now: Long
)

internal fun NodeBuilder.magicFindTab(guide: DianaGuide, scanned: List<ScannedSlot>, anywhere: List<ScannedSlot>, owned: Set<String>?, now: Long) {
    StatSourcesView(MfProps(MAGIC_FIND, guide, scanned, anywhere, owned, now))
}

/** The Tracking tab. The guide totals per scenario and then the same table as Magic Find. */
internal fun NodeBuilder.trackingTab(guide: DianaGuide, scanned: List<ScannedSlot>, anywhere: List<ScannedSlot>, owned: Set<String>?, now: Long) {
    div(className = "dg-toolbar") {
        guide.tracking.scenarios.forEach { scenario ->
            span(className = "dg-stat", key = scenario.name, title = scenario.info) {
                span(className = "dg-stat-name") { +"${scenario.name} " }
                +scenario.value
            }
        }
        span(className = "dg-hint", title = "What the guide reaches in each case. Hover a total for what it counts.") { +"guide totals" }
    }
    StatSourcesView(MfProps(TRACKING, guide, scanned, anywhere, owned, now))
}

/**
 * A sources tab. Every source of the guide with whether the player has it, its price and coins per point. Sources
 * from the /stats pages that the guide does not list are added at the end. The header buttons sort the table. The
 * first click uses the useful direction, the second flips it and the third goes back to the groups. The total is the
 * /stats total plus what the player has that /stats does not show like a held weapon or a Carnival perk.
 */
private val StatSourcesView = component<MfProps>("DianaStatSources") { (config, guide, scanned, anywhere, owned, now) ->
    var sort by useState<MfSort?>(null)
    var dir by useState(1)
    var missingOnly by useState(false)
    val reader = config.reader
    val all = mfRows(config, guide, scanned, owned, anywhere)
    val rows = all.filter { !missingOnly || it.state == MfState.MISSING || it.state == MfState.PARTIAL || it.state == MfState.UNKNOWN }
    val counted = all.filter { it.state.counts && it.scope == null && it.group != SOMETIMES_GROUP }
    val fromProfile = config.sources(guide).any { it.api != null } && GuideApi.dataAt != null && !statsNewer(reader)
    val total = if (config.rowTotal) counted.filter { it.group != OTHER_GROUP }.sumOf { it.value }
    else reader.total?.takeIf { !fromProfile }?.let { it + counted.filter { row -> row.extra }.sumOf { row -> row.value } }
        ?: counted.sumOf { it.value }
    val liveTotal = reader.total?.let { it + counted.filter { row -> row.extra }.sumOf { row -> row.value } } ?: total
    val max = if (config.rowTotal) all.filter { it.scope == null && it.group != SOMETIMES_GROUP && it.group != OTHER_GROUP }
        .sumOf { maxOf(it.full ?: it.guideValue, if (it.state.counts) it.value else 0.0) }
    else config.max(guide)
    val readAt = reader.readAt
    val sections = MfSections.of(config.tab)

    var perMobOpen by useState(sections.perMob)
    var sourcesOpen by useState(sections.sources)

    div(className = "dg-toolbar") {
        val totalParts = if (fromProfile || config.rowTotal) counted.asSequence().filter { !config.rowTotal || it.group != OTHER_GROUP }.sortedByDescending { it.value }.map { it.name to it.value }.toList()
        else reader.sources.orEmpty().toList().sortedByDescending { it.second }
            .map { it.first to it.second } + counted.filter { it.extra }.map { "${it.name} (not in /stats)" to it.value }
        breakdown("${config.label} from " + if (config.rowTotal) "your sources" else if (fromProfile) "your profile" else "/stats", totalParts.map { it.first to "+${number(it.second)}" }, number(total)) {
            span(className = "dg-stat" + if (total >= max) " done" else "") {
                span(className = "dg-stat-name") { +"${config.label} " }
                +"${number(total)} of ${number(max)} guide max"
            }
        }
        val maxInfo = "The guide max adds every ${config.label} source that always counts at its guide value. Sources that only " +
            "count sometimes like a Beacon, a Century Cake or a mayor perk are left out." +
            if (guide.tracking.scenarios.isNotEmpty() && config.tab == "tracking") " The guide totals above count them, so they are higher." else ""
        span(className = "dg-hint dg-grow", title = if (config.rowTotal) maxInfo else null) {
            +when {
                config.rowTotal -> "Your lasting sources added up. Hover for how the max is counted."
                fromProfile -> "From your SBO profile. Update ${config.label} reads /stats right away."
                readAt == null && reader.sources != null -> "Only partly read. Open Flat Bonuses for every source."
                readAt == null -> "Not read yet. Open Flat Bonuses in /stats once with Group By Category and Flatten Stats Menu off."
                !reader.complete -> "Read ${ago(now - readAt)}. Open Flat Bonuses too for every source."
                else -> "Read from /stats ${ago(now - readAt)}."
            }
        }
    }

    if (config.perMob) {
        details("Magic Find per mob", open = perMobOpen, onToggle = {
            perMobOpen = it
            sections.perMob = it
        }, className = "dg-article dg-mf-part", key = "permob") {
            perMob(guide, all, liveTotal, now)
        }
    }

    details("Sources", open = sourcesOpen, onToggle = {
        sourcesOpen = it
        sections.sources = it
    }, className = "dg-article dg-mf-part", key = "sources") {
        div(className = "dg-toolbar dg-part-bar") {
            button(className = if (!missingOnly) "dg-filter on" else "dg-filter", onClick = { missingOnly = false }) { +"All" }
            button(className = if (missingOnly) "dg-filter on" else "dg-filter", onClick = { missingOnly = true }) { +"Missing or unknown" }
            div(className = "dg-grow")
            config.menus.forEach { menuButton(it, config.tab) }
        }
        div(className = "dg-mf-row head") {
            MfSort.entries.forEach { key ->
                val active = sort == key
                button(className = "dg-sort" + (if (key.numeric) " num" else "") + if (active) " on" else "", key = key.name, onClick = {
                    when {
                        sort != key -> {
                            sort = key
                            dir = key.firstDir
                        }
                        dir == key.firstDir -> dir = -dir
                        else -> sort = null
                    }
                }) { +(key.label(config.short) + if (active) (if (dir == 1) " ▲" else " ▼") else "") }
            }
        }
        val current = sort
        if (current == null) {
            rows.groupBy { it.group }.forEach { (group, list) ->
                div(className = "dg-section", key = "group:$group") {
                    +group
                    if (group == SOMETIMES_GROUP) span(className = "dg-hint") { +"not in the total" }
                }
                list.forEach { mfRow(it, config) }
            }
        } else {
            sorted(rows, current, dir).forEach { mfRow(it, config) }
        }
        if (rows.isEmpty()) div(className = "dg-hint") { +"Nothing missing. Your ${config.label} matches the guide." }
    }
}

/** Which parts of a sources tab are open. Kept per tab until the game closes. */
private class MfSections {
    var perMob = true
    var sources = true

    companion object {
        private val byTab = HashMap<String, MfSections>()

        fun of(tab: String): MfSections = byTab.getOrPut(tab) { MfSections() }
    }
}

/**
 * A button that opens a menu and outlines where to click. The guide opens on [tab] again when the menu is closed.
 * It pulses until the menu was read since the game started. Values saved from an earlier session can be out of date.
 */
private fun NodeBuilder.menuButton(menu: StatMenu, tab: String) {
    val readThisSession = menu.readAt()?.let { it >= GAME_STARTED_AT } == true
    button(
        className = if (!readThisSession && GearScan.onSkyblock()) "dg-update-due" else null,
        disabled = !GearScan.onSkyblock(),
        key = menu.label,
        title = if (GearScan.onSkyblock()) "Opens ${menu.command} and outlines where to click ${menu.until}. Reading it updates this list" else "Join SkyBlock to open ${menu.command}",
        onClick = { MenuGuide.start(menu.path) { GuideGui.open(tab) } }
    ) { +menu.label }
}

/**
 * True when /stats was read with its sources later than the profile data. Opening /stats alone only reads the total,
 * that does not count.
 */
private fun statsNewer(reader: StatRead): Boolean = reader.sources != null && !GuideApi.fresher(reader.readAt)

/** The key of a Mythological Ritual perk in `dianaPerks` like "dianas_favor" for "Diana's Favor". */
private fun perkKey(name: String): String = name.lowercase().replace("'", "").replace(' ', '_')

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
        source.enchant != null -> if (slot.enchants?.get(source.enchant) ?: 0 >= source.level ?: 1) MfState.HAVE else MfState.MISSING
        else -> MfState.HAVE
    }
}

/**
 * One line per Diana mob from the Bestiary. Its Magic Find is the /stats [total] plus its Bestiary Magic Find plus every
 * source the player has that only counts against one of its mob types like the Daedalus Blade or the Carnival perk.
 * The fortune attributes like Mythological Fortune add their Magic Find against their mob type too.
 */
private fun NodeBuilder.perMob(guide: DianaGuide, all: List<MfRow>, total: Double, now: Long) {
    val apiTiers = GuideApi.bestiary
    val fromProfile = apiTiers != null && GuideApi.fresher(BestiaryReader.readAt)
    val mobs = if (fromProfile) guide.bestiary.associate { mob ->
        val tier = apiTiers[mob.key] ?: 0
        mob.name to BestiaryMob(tier, tier * mob.magicFindPerTier, mob.maxTier * mob.magicFindPerTier, mob.types)
    } else BestiaryReader.mobs
    val fortunes = attrRows(guide, AttributeShopping.profileLevels).filter { it.attr.magicFindAgainst != null && it.level ?: 0 > 0 }
    val readAt = BestiaryReader.readAt
    div(className = "dg-toolbar dg-part-bar") {
        span(className = "dg-hint dg-grow") {
            +when {
                fromProfile -> "/stats plus Bestiary plus what only counts against the mob. Bestiary from your SBO profile."
                readAt == null -> "Open the Mythological Creatures in /bestiary once."
                else -> "/stats plus Bestiary plus what only counts against the mob. Bestiary read ${ago(now - readAt)}."
            }
        }
        menuButton(StatMenu(MenuGuide.BESTIARY, "Update Bestiary", "/bestiary", "until the Mythological Creatures") { BestiaryReader.readAt }, "mf")
    }
    if (mobs.isNullOrEmpty()) return
    div(className = "dg-mob-row head", key = "mob:head") {
        span { +"Mob" }
        span { +"Types" }
        span(className = "dg-value") { +"Bestiary" }
        span(className = "dg-value", title = "Magic Find not in /stats that only counts against this mob, like the Daedalus Blade or the Carnival perk") { +"Mob only" }
        span(className = "dg-value") { +"Total" }
    }
    mobs.forEach { (name, mob) ->
        val scoped = all.filter { row ->
            row.state.counts && row.scope != null && mob.types.any { it.equals(row.scope, ignoreCase = true) }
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
                span(className = "dg-value") { +("+${number(mob.magicFind)}" + max?.let { " of ${number(it)}" }.orEmpty()) }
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
        MfSort.VALUE -> { r -> r.value }
        MfSort.STATUS -> { r -> r.state.ordinal }
        MfSort.PRICE -> { r -> r.price }
        MfSort.PER_VALUE -> { r -> r.perMf }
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
private fun NodeBuilder.mfRow(row: MfRow, config: StatConfig) {
    val buy = row.buy?.takeIf { GearScan.onSkyblock() }
    div(
        className = "dg-mf-row" + (if (buy != null) " buy" else "") + if (row.cakeUnknown) " cake-unknown" else "",
        key = "${row.group}:${row.name}",
        title = buy?.let { if (it.startsWith("bz ")) "Search it on the bazaar" else "Search it on the auction house" },
        onClick = buy?.let { search -> { MenuGuide.follow(search) { GuideGui.open(config.tab) } } }
    ) {
        div(className = "dg-mf-name") {
            span(className = "dg-name") { +row.name }
            if (config.scopeTags) span(
                className = "dg-mf-scope" + if (row.scope != null) " only" else "",
                title = if (row.scope != null) "Only counts against ${row.scope} mobs and is not in /stats" else "Counts against every mob"
            ) { +(row.scope ?: "All mobs") }
            if (row.cakeUnknown) span(className = "dg-hint") { +"Eaten date unknown" }
        }
        span(className = "dg-hint") { +row.from }
        span(className = "dg-value") { +"+${number(row.value)}" }
        span(
            className = "dg-chip ${row.state.name.lowercase()}",
            title = when {
                row.cakeUnknown -> "SBO does not know when you last ate this cake. Eat it again and SBO reads the date from chat."
                row.cake != null -> cakeText(row.cake, TimeUtil.currentTimeMillis())
                row.state == MfState.PARTIAL -> "You have it but not maxed yet"
                row.state == MfState.UNKNOWN && row.from.startsWith("/") ->
                    "Not read yet. Press the Update button or open ${row.from} before you buy it."
                row.state == MfState.UNKNOWN -> "Not known yet. Check it in game before you buy it."
                else -> null
            }
        ) {
            +when (row.state) {
                MfState.HAVE -> "✓ Have"
                MfState.PARTIAL -> "${number(row.value)}/${number(row.full ?: row.guideValue)}"
                MfState.MISSING -> "Missing"
                MfState.UNKNOWN -> "? Unknown"
                MfState.SOMETIMES -> "Reminder"
            }
        }
        span(className = "dg-value" + if (buy != null) " dg-buy" else "", title = row.priceNote) {
            +when {
                row.state == MfState.PARTIAL && row.grind -> "Grind"
                row.state != MfState.MISSING && row.state != MfState.UNKNOWN -> "-"
                row.price != null -> short(row.price.toDouble()) + if (buy != null) " ›" else ""
                row.grind -> "Grind"
                row.obtain != null -> row.obtain
                else -> "-"
            }
        }
        span(className = "dg-value") { +(row.perMf?.let(::short) ?: "-") }
    }
}

/** When a Century Cake was eaten and how long it still lasts. */
private fun cakeText(cake: CakeRead, now: Long): String {
    val left = cake.endsAt - now
    val end = when {
        left <= 0 -> "It ran out ${ago(-left)}."
        left < 3_600_000 -> "${left / 60_000} min left."
        else -> "${left / 3_600_000} h left."
    }
    return "Eaten ${ago(now - cake.eatenAt)}. $end"
}

/**
 * The guide sources compared with what was read. A /stats source counts as missing only after the full Flat Bonuses
 * page was read. Before that it is unknown.
 * A slot source counts when the worn or carried item of [scanned] is there. Otherwise the same item from [anywhere]
 * counts, like a Crown of Avarice in the wardrobe. The Loadout passes nothing there so it keeps only what is worn.
 * A Century Cake goes by when it was eaten, because /stats only shows that it is active.
 */
internal fun mfRows(
    config: StatConfig,
    guide: DianaGuide,
    scanned: List<ScannedSlot>,
    owned: Set<String>?,
    anywhere: List<ScannedSlot> = emptyList()
): List<MfRow> {
    val items = scanned.map { worn ->
        if (worn.state == SlotState.HAVE) worn
        else anywhere.firstOrNull { it.slot.key == worn.slot.key && it.state == SlotState.HAVE } ?: worn
    }
    val read = config.reader.sources
    val attributes = attrRows(guide, AttributeShopping.profileLevels)
    val statsNewer = statsNewer(config.reader)
    val apiTracking = GuideApi.tracking?.takeIf { !statsNewer }
    val cake = CenturyCakes.find(config.reader.stat)
    val used = HashSet<String>()
    val rows = config.sources(guide).map { source ->
        var value = source.value
        var extra = false
        val apiValues = if (source.stats == null || source.profileFirst) GuideApi.tracking else apiTracking
        val apiValue = source.api?.let { ids -> apiValues?.let { values -> ids.split("|").sumOf { values[it] ?: 0.0 } } }
        source.stats?.split("|")?.let { names ->
            read?.keys?.filter { name ->
                names.any { if (source.exact) name.equals(it, ignoreCase = true) else name.contains(it, ignoreCase = true) }
            }?.let { used += it }
        }
        val profileState = if (source.sometimes || source.stats != null && statsNewer) null else when {
            source.item != null && owned != null -> if (source.item in owned) MfState.HAVE else MfState.MISSING
            source.pet != null -> GuideApi.pets?.let { pets ->
                val min = PET_TIERS.indexOf(source.petTier ?: "COMMON")
                if (pets.any { it.type == source.pet && PET_TIERS.indexOf(it.tier) >= min }) MfState.HAVE else MfState.MISSING
            }
            source.petHeld != null -> GuideApi.pets?.let { pets ->
                if (pets.any { it.heldItem?.contains(source.petHeld) == true }) MfState.HAVE else MfState.MISSING
            }
            source.skill != null -> GuideApi.skills?.get(source.skill)?.let { level ->
                if (level >= source.skillLevel ?: 0) MfState.HAVE else MfState.MISSING
            }
            else -> null
        }
        val isCake = source.stats == CenturyCakes.SOURCE
        val (found, from) = when {
            isCake -> when {
                cake != null -> if (cake.endsAt > TimeUtil.currentTimeMillis()) MfState.HAVE else MfState.MISSING
                // The saved cakes can't be read before Hypixel named the profile
                SkyBlockProfile.id == null -> MfState.SOMETIMES
                else -> MfState.UNKNOWN
            } to "Chat"
            profileState != null -> {
                if (profileState == MfState.HAVE && apiValue != null && apiValue > 0) value = apiValue
                profileState to "Profile"
            }
            apiValue != null -> {
                if (apiValue > 0) value = apiValue
                when {
                    apiValue > 0 -> MfState.HAVE
                    source.sometimes -> MfState.SOMETIMES
                    else -> MfState.MISSING
                } to "Profile"
            }
            source.stats != null -> {
                val names = source.stats.split("|")
                val hit = read?.entries?.firstOrNull { (name, _) ->
                    names.any { if (source.exact) name.equals(it, ignoreCase = true) else name.contains(it, ignoreCase = true) }
                }
                hit?.let {
                    used += it.key
                    value = it.value
                }
                val onItem = if (hit == null && source.slot != null) slotState(source, items) else null
                when {
                    hit != null -> MfState.HAVE to "/stats"
                    onItem == MfState.HAVE -> {
                        extra = true
                        MfState.HAVE to "Item"
                    }
                    source.sometimes -> MfState.SOMETIMES to "/stats"
                    read == null -> (onItem ?: MfState.UNKNOWN) to "/stats"
                    config.reader.complete -> MfState.MISSING to "/stats"
                    else -> MfState.UNKNOWN to "/stats"
                }
            }
            source.sometimes && source.item != null -> when {
                owned == null -> MfState.UNKNOWN
                source.item in owned -> MfState.HAVE
                else -> MfState.MISSING
            } to "Item"
            source.sometimes -> MfState.SOMETIMES to (source.from ?: "Guide")
            source.slot != null -> {
                if (source.enchant == null) items.firstOrNull { it.slot.key == source.slot }?.magicFind?.toDoubleOrNull()?.let { value = it }
                slotState(source, items) to "Item"
            }
            source.task != null -> {
                val read = EventTasksReader.find(source.task)
                val maxLevel = source.maxLevel
                val apiLevel = if (maxLevel != null) GuideApi.perks?.get(perkKey(source.task)) else null
                val useProfile = read == null || GuideApi.fresher(EventTasksReader.readAt)
                val task = if (maxLevel != null && apiLevel != null && useProfile) TaskRead(apiLevel >= maxLevel, apiLevel, maxLevel) else read
                val fromProfile = task !== read
                val level = task?.level
                val max = task?.max
                extra = source.scope == null
                when {
                    task == null -> MfState.UNKNOWN
                    task.done -> MfState.HAVE
                    level != null && max != null && level > 0 -> {
                        value = source.value * level / max
                        MfState.HAVE
                    }
                    else -> MfState.MISSING
                } to if (fromProfile) "Profile" else "/sblevel"
            }
            else -> MfState.UNKNOWN to "Not in /stats"
        }
        val state = if (found == MfState.HAVE && source.full != null && value < source.full) MfState.PARTIAL else found
        val attr = source.attribute?.let { key -> attributes.firstOrNull { it.attr.key == key } }
        val price = when {
            state != MfState.MISSING && state != MfState.UNKNOWN -> null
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
        MfRow(source.name, source.group, from, value, state, price, source.grind, source.scope, extra, buy, source.priceNote, source.obtain, source.value, source.full, cake.takeIf { isCake }, isCake && state == MfState.UNKNOWN)
    }
    val others = read.orEmpty().filterKeys { it !in used }.map { (name, value) ->
        MfRow(name, OTHER_GROUP, "/stats", value, MfState.HAVE, null, false)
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
