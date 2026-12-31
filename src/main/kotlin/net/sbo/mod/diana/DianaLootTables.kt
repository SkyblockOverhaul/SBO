package net.sbo.mod.diana

internal object DianaLootTables {
    // Hypixel 0.27.3, Mythological Creatures table. Overflow gives additional stacks.
    // Dye rates use the standard (unboosted) Mythological Dye table.
    fun baseDrops(mob: RareMob, rarity: GriffinRarity): Map<String, Double> {
        val large = mob == RareMob.KING || mob == RareMob.MANTICORE
        if (rarity == GriffinRarity.EPIC || large && rarity != GriffinRarity.MYTHIC) return emptyMap()
        val claws = when {
            large -> 64
            rarity == GriffinRarity.MYTHIC -> 32
            else -> 16
        }
        val base = DianaDropChances.getChance(0, rarity)
        return buildMap {
            put("ANCIENT_CLAW", claws.toDouble())
            put("ENCHANTED_GOLD", claws * 0.5)
            put("ENCHANTED_ANCIENT_CLAW", claws / 16 * 0.5)
            put("MYTHOLOGICAL_DYE", if (large) 0.0001 else 0.00002)
            fun add(drop: ChanceDrop) = put(drop.name, base.getValue(drop))
            when (mob) {
                RareMob.INQ -> add(ChanceDrop.CHIMERA)
                RareMob.KING -> {
                    add(ChanceDrop.SHIMMERING_WOOL)
                    put("CROWN_OF_GREED", 0.025)
                }
                RareMob.MANTICORE -> {
                    add(ChanceDrop.MANTI_CORE)
                    add(ChanceDrop.FATEFUL_STINGER)
                }
                RareMob.SPHINX -> {
                    add(ChanceDrop.BRAIN_FOOD)
                    add(ChanceDrop.LOOTING_7)
                }
            }
        }
    }

    // Expected loot per common mob, weighted across the eight non-elusive Mythic spawns.
    fun commonValue(price: (String) -> Double): Double {
        val chance = DianaDropChances.getChance(0, GriffinRarity.MYTHIC)
        val stack = price("ANCIENT_CLAW") + 0.5 * price("ENCHANTED_GOLD")
        val dye = price("MYTHOLOGICAL_DYE")
        val hunter = 0.05 * price("HILT_OF_REVELATIONS") + 0.015 * price("CROCHET_TIGER_PLUSHIE")
        val nymph = 0.015 * (price("WASHED_UP_SOUVENIR") + price("CRETAN_URN"))
        val harpy = 0.015 * (price("ANTIQUE_REMEDIES") + price("DWARF_TURTLE_SHELMET"))
        val minotaur = chance.getValue(ChanceDrop.DAEDALUS_STICK) * price("DAEDALUS_STICK") +
            chance.getValue(ChanceDrop.MINOS_RELIC) * price("MINOS_RELIC")
        return (
            1000 * (16 * stack + hunter + 0.000002 * dye) +
                800 * (20 * stack + nymph + 0.000002 * dye) +
                600 * (24 * stack + harpy + 0.000004 * dye) +
                400 * (28 * stack + minotaur + 0.000008 * dye)
            ) / DianaSpawns.COMMON_WEIGHT
    }

    // Griffin Burrows treasure tables. Coin rolls are separate so the Crown can consume them.
    enum class Spade(val length: Int, val coins: Double) {
        ANCESTRAL(4, 187500.0 / 96),
        ARCHAIC(6, 2900000.0 / 592),
        DEIFIC(8, 43750000.0 / 3221);

        fun items(price: (String) -> Double): Double {
            val feather = price("GRIFFIN_FEATHER")
            return 0.0001 * price("MYTH_THE_FISH") + when (this) {
                ANCESTRAL -> 64 * feather / 96
                ARCHAIC -> (375 * feather + 40 * price("MYTHOS_FRAGMENT")) / 592
                DEIFIC -> (2020 * feather + 300 * price("MYTHOS_FRAGMENT") + price("BRAIDED_GRIFFIN_FEATHER")) / 3221
            }
        }
    }
}
