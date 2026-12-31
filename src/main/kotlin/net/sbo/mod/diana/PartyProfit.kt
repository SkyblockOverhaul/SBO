package net.sbo.mod.diana

import net.sbo.mod.diana.DianaLootTables.Spade

internal object DianaSpawns {
    const val COMMON_WEIGHT = 5600

    // https://hypixelskyblock.minecraft.wiki/w/Griffin_Burrows
    fun chances(tracking: Double): Map<RareMob, Double> {
        val multiplier = 1 + tracking / 100
        // Divide all weights by the elusive multiplier before normalizing.
        val normalizedWeight = COMMON_WEIGHT / multiplier + 180
        return RareMob.entries.associateWith {
            val weight = when (it) {
                RareMob.INQ, RareMob.SPHINX -> 75
                RareMob.KING, RareMob.MANTICORE -> 15
            }
            weight / normalizedWeight
        }
    }
}

internal data class PartySettings(
    val bph: Double,
    val tracking: Double,
    val partnerBph: Double = bph,
    val partnerTracking: Double = tracking,
    val mf: Double = 250.0,
    val soloKill: Double = 2.0,
    val partyKill: Double = 10.0,
    val interruption: Double = 10.0,
    val attendance: Double = 1.0,
    val success: Double = 1.0,
    val attend: Set<RareMob> = RareMob.entries.toSet(),
    val spade: Spade = Spade.DEIFIC,
    val erudite: Boolean = true,
    val fish: Boolean = true,
    val crown: Boolean = true,
    val shurikens: Boolean = false,
    val extraCoinsPerMob: Double = 0.0,
) {
    val chain get() = spade.length + if (erudite) 2 else 0
}

internal class PartyProfit(
    val settings: PartySettings,
    crownValuePerCoin: Double?,
    private val lookup: (String) -> Long,
) {
    private val missing = linkedSetOf<String>()
    val unavailable: Set<String> get() = missing
    private fun price(id: String): Double {
        val coins = lookup(id)
        if (coins <= 0) missing.add(id)
        return coins.coerceAtLeast(0).toDouble()
    }

    private val eligible = 1 - 1.0 / settings.chain
    private val mobs = 0.75 * eligible
    private val treasures = 0.25 * eligible
    private fun perBurrow(tracking: Double) = DianaSpawns.chances(tracking).mapValues { it.value * mobs }
    private val own = perBurrow(settings.tracking)
    private val others = perBurrow(settings.partnerTracking)
    private val ownRate = own.values.sum()
    private val otherRate = others.values.sum()
    private val selectedRate = settings.attend.sumOf { others.getValue(it) }
    private val shuriken = if (settings.shurikens) price("FAKE_SHURIKEN") else 0.0
    private val mfFactor = 1 + settings.mf / 100.0
    private val taggedFactor = mfFactor + if (settings.shurikens) ShurikenProfit.bonus(settings.mf) / 100.0 else 0.0
    private val drops = RareMob.entries.associateWith { DianaLootTables.baseDrops(it, GriffinRarity.MYTHIC) }
    private val rareValue = drops.mapValues { (_, items) ->
        items.entries.sumOf { (id, quantity) -> price(id) * quantity } * taggedFactor
    }
    private val ownLoot = own.entries.sumOf { (mob, count) -> count * rareValue.getValue(mob) }
    private val sharedLoot = settings.attend.sumOf { others.getValue(it) * rareValue.getValue(it) } *
        settings.success / DianaDropChances.LOOTSHARE_DIVISOR
    private val common = (mobs - ownRate) * mfFactor * DianaLootTables.commonValue(::price)
    private val treasure = treasures * settings.spade.items(::price)
    private val coins = treasures * settings.spade.coins + mobs * settings.extraCoinsPerMob +
        if (settings.fish) 2000 * (1 + eligible) else 0.0
    private val consumed = if (settings.crown) coins * 5 else 0.0
    private val coinValue = if (!settings.crown) coins else {
        if (crownValuePerCoin == null) missing.add("Crown price spread")
        consumed * (crownValuePerCoin ?: 0.0)
    }
    private val revenue = ownLoot + common + treasure + coinValue - ownRate * shuriken

    data class Pace(val bph: Double, val teammateBph: Double)

    // One hour for us and one for a representative teammate. Each sees the other's
    // reduced pace. Our filters only change our travel, teammates answer every type.
    private fun pace(size: Int, partnerBph: Double, seconds: Double): Pace? {
        if (size == 1) return Pace(settings.bph, 0.0)
        val extra = settings.partyKill - settings.soloKill
        val travel = seconds * settings.attendance
        val a = 3600 / settings.bph + ownRate * extra
        val b = (size - 1) * selectedRate * travel
        val c = ownRate * travel
        val d = 3600 / partnerBph + otherRate * (extra + (size - 2) * travel)
        if (a <= c || d <= b) return null
        val det = a * d - b * c
        return Pace(3600 * (d - b) / det, 3600 * (a - c) / det)
    }

    inner class Result(val size: Int, val pace: Pace) {
        val bph = pace.bph
        private val attendedBurrows = pace.teammateBph * (size - 1) * settings.attendance
        val visits = selectedRate * attendedBurrows
        val ownCount = bph * ownRate
        val shares = visits * settings.success
        val ownProfit = bph * ownLoot
        val shareProfit = attendedBurrows * sharedLoot
        val commonProfit = bph * common
        val treasureProfit = bph * treasure
        val coinProfit = bph * coinValue
        val progress = bph * consumed
        val expenses = (ownCount + visits) * shuriken
        val total = bph * revenue + attendedBurrows * sharedLoot - visits * shuriken
        val delta = total - settings.bph * revenue
        fun spawned(mob: RareMob) = own.getValue(mob) * bph
        fun calls(mob: RareMob) = others.getValue(mob) * pace.teammateBph * (size - 1)
        fun shared(mob: RareMob) = if (mob in settings.attend) calls(mob) * settings.attendance * settings.success else 0.0
        fun expected(mob: RareMob): Map<String, Double> {
            val rolls = spawned(mob) + shared(mob) / DianaDropChances.LOOTSHARE_DIVISOR
            return drops.getValue(mob).mapValues { it.value * taggedFactor * rolls }
        }
    }

    fun result(size: Int, partnerBph: Double = settings.partnerBph, seconds: Double = settings.interruption): Result? =
        pace(size, partnerBph, seconds)?.let { Result(size, it) }

    // Search the same timing model as the table, keeping all other inputs fixed.
    fun minimumBph(size: Int): Double? {
        // At very high teammate rates there may be more calls than we can attend.
        // Bound the search by the feasible range before comparing profits.
        if (result(size, partnerBph = 1.0)?.delta?.let { it >= 0 } == true) return 1.0
        val upper = limit(5000.0, 1.0) { if (pace(size, it, settings.interruption) == null) -1.0 else 1.0 }
            ?: return null
        return limit(1.0, upper) { result(size, partnerBph = it)?.delta ?: -1.0 }
    }

    fun maximumSeconds(size: Int): Double? = limit(120.0, 0.0) { result(size, seconds = it)?.delta ?: -1.0 }

    private fun limit(fail: Double, pass: Double, delta: (Double) -> Double): Double? {
        if (delta(pass) < 0) return null
        if (delta(fail) >= 0) return fail
        var low = fail
        var high = pass
        repeat(24) {
            val mid = (low + high) / 2
            if (delta(mid) >= 0) high = mid else low = mid
        }
        return high
    }
}
