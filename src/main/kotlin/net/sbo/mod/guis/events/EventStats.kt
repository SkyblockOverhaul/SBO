package net.sbo.mod.guis.events

import net.sbo.mod.diana.DianaRates
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.math.NumberUtil
import net.sbo.mod.utils.time.TimeUtil
import kotlin.math.abs

/**
 * One line of the details: label (with § color), shown value, rate, amount per hour, an extra column and the numbers to compare with.
 * The extra column holds the coin worth of a drop or the playtime per mob. [number] is NaN when the line has no value,
 * e.g. a per hour value without playtime. Such lines are left out of the average. With [lowerBetter] a smaller value
 * than the average counts as the better one. [time] marks a duration in milliseconds. [optional] lines are hidden at 0.
 */
internal data class Stat(
    val label: String,
    val value: String,
    val number: Double,
    val rate: String? = null,
    val rateNumber: Double? = null,
    val perHour: String? = null,
    val extra: String? = null,
    val extraNumber: Double = 0.0,
    val lowerBetter: Boolean = false,
    val time: Boolean = false,
    val optional: Boolean = false,
) {
    val compared get() = rateNumber ?: number
}

/** The columns a table shows next to the value. COUNT is ITEMS without the drop rate. */
internal enum class StatColumns { ITEMS, COUNT, MOBS, VALUE }

/** One table of the details. The averages are taken per [id] over [stats] in this order. */
internal data class StatTable(val id: String, val title: String, val columns: StatColumns, val stats: List<Stat>)

/**
 * The tables of an event, by id. They are computed the same way for every event so the average can be taken per line.
 * Every count also shows its amount per hour of playtime. Drops show their worth in coins, mobs the playtime per mob.
 */
internal fun eventStats(data: DianaTracker, total: Boolean): Map<String, StatTable> {
    val i = data.items
    val m = data.mobs
    val hours = if (i.TIME < 60_000) null else i.TIME / 3_600_000.0
    fun pct(count: Int, of: Int) = if (of <= 0) 0.0 else count * 100.0 / of
    fun hourly(value: Number) = hours?.let { value.toDouble() / it }
    fun worth(id: String?, value: Int, loss: Boolean): Long {
        if (id == null || value <= 0) return 0L
        val price = ItemPrices.getItemPrice(id, value).coerceAtLeast(0L)
        return if (loss) -price else price
    }
    fun withWorth(s: Stat, coins: Long) =
        if (coins == 0L) s else s.copy(extra = (if (coins < 0) "-" else "") + NumberUtil.formatNumber(abs(coins)), extraNumber = coins.toDouble())
    fun count(label: String, value: Int, id: String? = null, withCommas: Boolean = true, loss: Boolean = false, optional: Boolean = false) = withWorth(
        Stat(label, NumberUtil.formatNumber(value, withCommas), value.toDouble(), perHour = formatRate(hourly(value)), optional = optional),
        worth(id, value, loss),
    )
    fun coins(label: String, value: Long) =
        Stat(label, NumberUtil.formatNumber(value), value.toDouble(), perHour = formatRate(hourly(value)))
    fun drop(label: String, id: String, value: Int, of: Int, optional: Boolean = false) = withWorth(
        Stat(
            label, NumberUtil.formatNumber(value, true), value.toDouble(), "${DianaRates.calcPercentOne(value, of)}%", pct(value, of),
            formatRate(hourly(value)), optional = optional,
        ),
        worth(id, value, false),
    )
    fun every(of: Int): String? = if (of <= 0 || i.TIME <= 0) null else formatDuration(i.TIME / of)

    val rareDrops = listOf(
        drop("§dChimeras", "CHIMERA", i.CHIMERA, m.MINOS_INQUISITOR),
        drop("§dChimeras (LS)", "CHIMERA", i.CHIMERA_LS, m.MINOS_INQUISITOR_LS, optional = true),
        drop("§cWools", "SHIMMERING_WOOL", i.SHIMMERING_WOOL, m.KING_MINOS),
        drop("§cWools (LS)", "SHIMMERING_WOOL", i.SHIMMERING_WOOL_LS, m.KING_MINOS_LS, optional = true),
        drop("§cManti-cores", "MANTI_CORE", i.MANTI_CORE, m.MANTICORE),
        drop("§cManti-cores (LS)", "MANTI_CORE", i.MANTI_CORE_LS, m.MANTICORE_LS, optional = true),
        drop("§6Fateful Stingers", "FATEFUL_STINGER", i.FATEFUL_STINGER, m.MANTICORE),
        drop("§6Fateful Stingers (LS)", "FATEFUL_STINGER", i.FATEFUL_STINGER_LS, m.MANTICORE_LS, optional = true),
        drop("§5Brain Food", "BRAIN_FOOD", i.BRAIN_FOOD, m.SPHINX),
        drop("§5Brain Food (LS)", "BRAIN_FOOD", i.BRAIN_FOOD_LS, m.SPHINX_LS, optional = true),
        drop("§5Looting 7", "LOOTING_7", i.LOOTING_7, m.SPHINX),
        drop("§5Looting 7 (LS)", "LOOTING_7", i.LOOTING_7_LS, m.SPHINX_LS, optional = true),
        drop("§6Sticks", "DAEDALUS_STICK", i.DAEDALUS_STICK, m.MINOTAUR),
        drop("§5Relics", "MINOS_RELIC", i.MINOS_RELIC, m.MINOS_CHAMPION),
        count("§5Braided Feathers", i.BRAIDED_GRIFFIN_FEATHER, "BRAIDED_GRIFFIN_FEATHER"),
        count("§cDyes", i.MYTHOLOGICAL_DYE, "MYTHOLOGICAL_DYE", optional = true),
        count("§cMyth the Fishes", i.MYTH_THE_FISH, "MYTH_THE_FISH", optional = true),
    )
    val otherDrops = listOf(
        count("§5Hilts", i.HILT_OF_REVELATIONS, "HILT_OF_REVELATIONS"),
        count("§2Cretan Urns", i.CRETAN_URN, "CRETAN_URN"),
        count("§6Crowns", i.CROWN_OF_GREED, "CROWN_OF_GREED"),
        count("§6Souvenirs", i.WASHED_UP_SOUVENIR, "WASHED_UP_SOUVENIR"),
        count("§2Shelmets", i.DWARF_TURTLE_SHELMET, "DWARF_TURTLE_SHELMET"),
        count("§2Remedies", i.ANTIQUE_REMEDIES, "ANTIQUE_REMEDIES"),
        count("§2Plushies", i.CROCHET_TIGER_PLUSHIE, "CROCHET_TIGER_PLUSHIE"),
        count("§6Feathers", i.GRIFFIN_FEATHER, "GRIFFIN_FEATHER", withCommas = false),
        count("§7Claws", i.ANCIENT_CLAW, "ANCIENT_CLAW", withCommas = false),
        count("§7Ench. Claws", i.ENCHANTED_ANCIENT_CLAW, "ENCHANTED_ANCIENT_CLAW"),
        count("§7Ench. Gold", i.ENCHANTED_GOLD, "ENCHANTED_GOLD", withCommas = false),
        count("§7Fragments", i.MYTHOS_FRAGMENT, "MYTHOS_FRAGMENT", withCommas = false),
        count("§cShurikens", i.FAKE_SHURIKEN, "FAKE_SHURIKEN", loss = true),
    )
    val shards = listOf(
        count("§bKing Minos Shards", i.KING_MINOS_SHARD, "KING_MINOS_SHARD"),
        count("§bSphinx Shards", i.SPHINX_SHARD, "SPHINX_SHARD"),
        count("§bMinotaur Shards", i.MINOTAUR_SHARD, "MINOTAUR_SHARD"),
        count("§bCretan Bull Shards", i.CRETAN_BULL_SHARD, "CRETAN_BULL_SHARD"),
        count("§bHarpy Shards", i.HARPY_SHARD, "HARPY_SHARD"),
        count("§bMinos Hunter Shards", i.MINOS_HUNTER_SHARD, "MINOS_HUNTER_SHARD"),
    )
    val coinLines = listOf(
        coins("§6Treasure", i.COINS - (i.FISH_COINS + i.SCAVENGER_COINS)),
        coins("§6Fish Coins", i.FISH_COINS),
        coins("§6Scavenger", i.SCAVENGER_COINS),
    )
    fun mob(label: String, value: Int, optional: Boolean = false) = Stat(
        label, NumberUtil.formatNumber(value, true), value.toDouble(), "${DianaRates.calcPercentOne(value, m.TOTAL_MOBS)}%",
        pct(value, m.TOTAL_MOBS), formatRate(hourly(value)), every(value), optional = optional,
    )
    val rareMobs = listOf(
        mob("§dInquisitors", m.MINOS_INQUISITOR),
        mob("§dInquisitors (LS)", m.MINOS_INQUISITOR_LS, optional = true),
        mob("§cKings", m.KING_MINOS),
        mob("§cKings (LS)", m.KING_MINOS_LS, optional = true),
        mob("§cMantis", m.MANTICORE),
        mob("§cMantis (LS)", m.MANTICORE_LS, optional = true),
        mob("§dSphinxes", m.SPHINX),
        mob("§dSphinxes (LS)", m.SPHINX_LS, optional = true),
    )
    val mobs = listOf(
        mob("§5Champions", m.MINOS_CHAMPION),
        mob("§6Minotaurs", m.MINOTAUR),
        mob("§2Gaias", m.GAIA_CONSTRUCT),
        mob("§2Harpy", m.HARPY),
        mob("§2Cretan Bulls", m.CRETAN_BULL),
        mob("§2Stranded Nymph", m.STRANDED_NYMPH),
        mob("§2Siamese", m.SIAMESE_LYNXES),
        mob("§2Hunters", m.MINOS_HUNTER),
        Stat("§eTotal Mobs", NumberUtil.formatNumber(m.TOTAL_MOBS, true), m.TOTAL_MOBS.toDouble(), perHour = formatRate(hourly(m.TOTAL_MOBS)), extra = every(m.TOTAL_MOBS)),
    )

    val coa = DianaLoot.coaProfit(data)
    val dropValue = DianaLoot.profitByItem(data).values.sum()
    val profit = DianaLoot.totalProfit(data) + coa
    val inqs = m.MINOS_INQUISITOR + m.MINOS_INQUISITOR_LS
    val kings = m.KING_MINOS + m.KING_MINOS_LS
    val mantis = m.MANTICORE + m.MANTICORE_LS
    val sphinxes = m.SPHINX + m.SPHINX_LS
    val rareMobCount = kings + mantis + inqs + sphinxes
    val chimeras = i.CHIMERA + i.CHIMERA_LS
    val rareDropCount = chimeras + i.SHIMMERING_WOOL + i.SHIMMERING_WOOL_LS + i.MANTI_CORE + i.MANTI_CORE_LS +
        i.FATEFUL_STINGER + i.FATEFUL_STINGER_LS + i.BRAIN_FOOD + i.BRAIN_FOOD_LS + i.LOOTING_7 + i.LOOTING_7_LS +
        i.DAEDALUS_STICK + i.MINOS_RELIC + i.BRAIDED_GRIFFIN_FEATHER
    val petItems = i.DWARF_TURTLE_SHELMET + i.ANTIQUE_REMEDIES + i.CROCHET_TIGER_PLUSHIE + i.WASHED_UP_SOUVENIR
    val shardCount = i.KING_MINOS_SHARD + i.SPHINX_SHARD + i.MINOTAUR_SHARD + i.CRETAN_BULL_SHARD + i.HARPY_SHARD + i.MINOS_HUNTER_SHARD
    fun money(label: String, value: Long) = Stat(label, NumberUtil.formatNumber(value), value.toDouble())
    fun moneyRate(label: String, value: Long) = hourly(value).let { Stat(label, formatPerHour(it), it ?: Double.NaN) }
    fun rate(label: String, value: Int) = hourly(value).let { Stat(label, formatRate(it), it ?: Double.NaN) }
    fun per(label: String, value: Number, of: Int, lowerBetter: Boolean = false, format: (Double) -> String = ::formatRatio) =
        if (of <= 0) Stat(label, "–", Double.NaN, lowerBetter = lowerBetter)
        else (value.toDouble() / of).let { Stat(label, format(it), it, lowerBetter = lowerBetter) }
    fun coinsPer(label: String, value: Long, of: Int) = per(label, value, of) { NumberUtil.formatNumber(it) }
    fun timePer(label: String, of: Int) =
        if (of <= 0 || i.TIME <= 0) Stat(label, "–", Double.NaN, lowerBetter = true, time = true)
        else (i.TIME.toDouble() / of).let { Stat(label, formatDuration(it.toLong()), it, lowerBetter = true, time = true) }

    val profitLines = buildList {
        add(Stat("§ePlaytime", TimeUtil.formatTime(i.TIME), i.TIME.toDouble(), time = true))
        if (total) add(Stat("§eEvents", DataManager.pastDianaEventsData.events.size.toString(), 0.0))
        add(money("§6Total Profit", profit))
        add(moneyRate("§6Profit/h", profit))
        add(money("§6Drop Value", dropValue))
        add(moneyRate("§6Drop Value/h", dropValue))
        add(money("§6Coins", i.COINS))
        add(moneyRate("§6Coins/h", i.COINS))
        add(coinsPer("§6Profit per Burrow", profit, i.TOTAL_BURROWS))
        add(coinsPer("§6Profit per Mob", profit, m.TOTAL_MOBS))
        add(coinsPer("§6Profit per Inquisitor", profit, inqs))
    }
    val burrowLines = listOf(
        Stat("§eBurrows", NumberUtil.formatNumber(i.TOTAL_BURROWS, true), i.TOTAL_BURROWS.toDouble()),
        rate("§eBurrows/h", i.TOTAL_BURROWS),
        rate("§eMobs/h", m.TOTAL_MOBS),
        per("§eMobs per Burrow", m.TOTAL_MOBS, i.TOTAL_BURROWS),
        per("§eBurrows per Rare Mob", i.TOTAL_BURROWS, rareMobCount, lowerBetter = true),
        per("§eBurrows per Inquisitor", i.TOTAL_BURROWS, inqs, lowerBetter = true),
        per("§eInquisitors per Chimera", inqs, chimeras, lowerBetter = true),
    )
    val perHourLines = listOf(
        rate("§dRare Mobs", rareMobCount),
        timePer("§dTime per Rare Mob", rareMobCount),
        rate("§dInquisitors (all)", inqs),
        rate("§cKings (all)", kings),
        rate("§cMantis (all)", mantis),
        rate("§dSphinxes (all)", sphinxes),
        rate("§dRare Drops", rareDropCount),
        rate("§dChimeras (all)", chimeras),
        rate("§cWools (all)", i.SHIMMERING_WOOL + i.SHIMMERING_WOOL_LS),
        rate("§cManti-cores (all)", i.MANTI_CORE + i.MANTI_CORE_LS),
        rate("§2Pet Items", petItems),
        rate("§bShards", shardCount),
    )
    val coaHours = if (i.coaTime < 60_000) null else i.coaTime / 3_600_000.0
    fun coaRate(value: Long) = coaHours?.let { value / it }
    val coaLines = listOf(
        Stat("§6CoA Coins", NumberUtil.formatNumber(i.COA_COINS), i.COA_COINS.toDouble()),
        coaRate(i.COA_COINS).let { Stat("§6CoA Coins/h", formatPerHour(it), it ?: Double.NaN) },
        money("§6CoA Profit", coa),
        coaRate(coa).let { Stat("§6CoA Profit/h", formatPerHour(it), it ?: Double.NaN) },
        Stat("§6CoAs Maxed", NumberUtil.formatNumber(i.COA_MAXED, true), i.COA_MAXED.toDouble()),
        Stat("§eCoA Playtime", TimeUtil.formatTime(i.coaTime), i.coaTime.toDouble(), time = true),
    )
    val timePerDrop = listOf(
        timePer("§dChimera", chimeras),
        timePer("§dChimera (LS)", i.CHIMERA_LS),
        timePer("§cWool", i.SHIMMERING_WOOL + i.SHIMMERING_WOOL_LS),
        timePer("§cManti-core", i.MANTI_CORE + i.MANTI_CORE_LS),
        timePer("§6Fateful Stinger", i.FATEFUL_STINGER + i.FATEFUL_STINGER_LS),
        timePer("§5Brain Food", i.BRAIN_FOOD + i.BRAIN_FOOD_LS),
        timePer("§5Looting 7", i.LOOTING_7 + i.LOOTING_7_LS),
        timePer("§6Stick", i.DAEDALUS_STICK),
        timePer("§5Relic", i.MINOS_RELIC),
        timePer("§5Braided Feather", i.BRAIDED_GRIFFIN_FEATHER),
        timePer("§5Hilt", i.HILT_OF_REVELATIONS),
    )
    return listOf(
        StatTable("profit", "Profit", StatColumns.VALUE, profitLines),
        StatTable("burrows", "Burrows", StatColumns.VALUE, burrowLines),
        StatTable("coa", "Crown of Avarice", StatColumns.VALUE, coaLines),
        StatTable("rareDrops", "Rare Drops", StatColumns.ITEMS, rareDrops),
        StatTable("otherDrops", "Other Drops", StatColumns.COUNT, otherDrops),
        StatTable("shards", "Shards", StatColumns.COUNT, shards),
        StatTable("coins", "Coins", StatColumns.COUNT, coinLines),
        StatTable("rareMobs", "Rare Mobs", StatColumns.MOBS, rareMobs),
        StatTable("mobs", "Mobs", StatColumns.MOBS, mobs),
        StatTable("perHour", "Per Hour", StatColumns.VALUE, perHourLines),
        StatTable("timePerDrop", "Playtime per Drop", StatColumns.VALUE, timePerDrop),
    ).associateBy { it.id }
}

/**
 * The slices of the profit donut, best first: every drop worth coins (lootshare drops added to their drop),
 * each kind of coins and the CoA profit. Used up items like shurikens are left out.
 */
internal fun profitSlices(data: DianaTracker, tables: Map<String, StatTable>): List<Slice> {
    val drops = listOf("rareDrops", "otherDrops", "shards").asSequence().flatMap { tables[it]?.stats.orEmpty() }
        .filter { it.extraNumber > 0 }
        .groupBy { it.label.removeSuffix(" (LS)") }
        .map { (label, lines) -> Slice(label, lines.sumOf { it.extraNumber.toLong() }, NumberUtil.formatNumber(lines.sumOf { it.number })) }
    val coins = tables["coins"]?.stats?.asSequence().orEmpty()
        .filter { it.number > 0 }
        .map { Slice(it.label, it.number.toLong()) }
    val coa = DianaLoot.coaProfit(data).takeIf { it > 0 }?.let { Slice("§6CoA Profit", it) }
    return (drops + coins + listOfNotNull(coa)).sortedByDescending { it.coins }
}

/** Per table id and line the average over the past events (of the rate where there is one), or null without events. Lines without a value are skipped, NaN if no event has one. */
internal fun eventAverages(events: List<DianaTracker>): Map<String, List<Double>>? {
    if (events.isEmpty()) return null
    val all = events.map { eventStats(it, total = false) }
    return all.first().mapValues { (id, table) ->
        table.stats.indices.map { n ->
            val values = all.mapNotNull { it[id]?.stats?.getOrNull(n)?.compared }.filterNot { it.isNaN() }
            if (values.isEmpty()) Double.NaN else values.average()
        }
    }
}
