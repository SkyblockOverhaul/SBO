package net.sbo.mod.diana

import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.game.ItemPrices
import java.util.Locale

internal object ShurikenProfit {
    private const val CAP = 500
    private const val BONUS = 5

    fun register() {
        Register.command("sboshuriken", argName = "mf> <griffinrarity> <cost", completions = {
            if (it.size == 1) listOf("legendary", "mythic") else emptyList()
        }) { args ->
            val mf = (args.getOrNull(0) ?: "250").toIntOrNull()
            val rarity = GriffinRarity.parse(args.getOrNull(1) ?: "mythic")
            val cost = args.getOrNull(2)?.toLongOrNull()
            if (mf == null || mf !in 0..CAP || rarity == null || rarity == GriffinRarity.EPIC ||
                args.size > 3 || args.size == 3 && (cost == null || cost < 0)
            ) {
                Chat.chat("§6[SBO] §e/sboshuriken [MF 0-500] [legendary|mythic] [cost in coins]")
                return@command
            }
            show(mf, rarity, cost ?: ItemPrices.getItemPrice("FAKE_SHURIKEN").takeIf { it > 0 })
        }
    }

    internal fun bonus(mf: Double) = (CAP - mf).coerceIn(0.0, BONUS.toDouble())

    fun gains(mob: RareMob, mf: Int, rarity: GriffinRarity): Map<String, Double> {
        val factor = bonus(mf.toDouble()) / 100.0
        return DianaLootTables.baseDrops(mob, rarity).mapValues { it.value * factor }
    }

    private fun Double.coins() = "%,.1f".format(Locale.ROOT, this)

    private fun show(mf: Int, rarity: GriffinRarity, cost: Long?) {
        val price = cost?.toDouble()?.coins() ?: "unknown"
        Chat.chat("§6[SBO] §e${rarity.id} §b$mf → ${minOf(mf + BONUS, CAP)} MF §7| Shuriken §6$price")
        Chat.chat("§7Tracker values before tax, standard dye rates. LS assumes your tag and 20% rolls.")
        if (cost == null) Chat.chat("§cNo shuriken price. Supply a cost to see net profit.")
        for (mob in RareMob.entries) {
            val gains = gains(mob, mf, rarity)
            if (gains.isEmpty()) continue
            val missing = mutableListOf<String>()
            val value = gains.entries.sumOf { (id, amount) ->
                val unit = ItemPrices.getItemPrice(id)
                if (unit <= 0 && amount > 0) missing.add(id)
                amount * unit.coerceAtLeast(0)
            }
            Chat.chat("§e${mob.display}")
            if (missing.isNotEmpty()) Chat.chat("§cLower bounds only. Missing ${missing.joinToString()}")
            fun report(label: String, revenue: Double) {
                val net = if (cost == null) "" else {
                    val profit = revenue - cost
                    val color = if (profit >= 0) "§a" else "§c"
                    " §7| Net $color${profit.coins()}"
                }
                Chat.chat("§7  $label break-even §6${revenue.coins()}$net")
            }
            report("Own", value)
            report("LS", value / DianaDropChances.LOOTSHARE_DIVISOR)
        }
    }
}
