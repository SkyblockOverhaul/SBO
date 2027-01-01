package net.sbo.mod.test

import net.sbo.mod.diana.DianaMobDetect.OwnSpawn
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.achievements.CocoonAchievements
import net.sbo.mod.diana.tracker.RareDrops
import net.sbo.mod.utils.math.SboVec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

class CocoonAchievementsTest {
    private val unlocked = mutableSetOf<Int>()
    private val cocoons = CocoonAchievements { unlocked.add(it) }
    private val mob = RareMob.INQ
    private val hatch = UUID.randomUUID()
    private val second = TimeUnit.SECONDS.toNanos(1)

    @Test
    fun catchingTheHatchAndGettingItsDropCanBothCount() {
        cocoons.caught(mob, 0)
        assertEquals(setOf(139), unlocked)
        cocoons.hatched(mob, hatch, second)
        cocoons.died(mob, hatch, 5 * second)
        cocoons.dropped(mob, 5 * second + 1)
        assertEquals(setOf(139, 141), unlocked)
        cocoons.caught(mob, 5 * second + 2)
        assertEquals(setOf(139, 140, 141), unlocked)
    }

    @Test
    fun fastKillCanSendChatBeforeDeathAndOwnershipConfirmation() {
        cocoons.caught(mob, 0)
        val spawn = OwnSpawn(mob, SboVec.ZERO, 0, fromCocoon = true)
        spawn.observeCandidate(hatch, 1.0, second, second)
        cocoons.caught(mob, second + 1)
        cocoons.dropped(mob, second + 2)
        cocoons.died(mob, hatch, second + 3)
        assertNull(spawn.findMatch(second + 4, emptySet()))
        val match = spawn.findMatch(second + 4, emptySet(), lastChance = true)!!
        cocoons.hatched(mob, match, spawn.hatchTimeNs(match))
        assertEquals(setOf(139, 140, 141), unlocked)
    }

    @Test
    fun originalLootAndOtherMobsDoNotCount() {
        cocoons.caught(mob, 0)
        cocoons.hatched(mob, hatch, second)
        cocoons.died(mob, hatch, second + 1)
        cocoons.dropped(mob, second - 1) // helmet resolved the parent's loot after the hatch died
        cocoons.dropped(RareMob.KING, second + 2)
        cocoons.died(mob, UUID.randomUUID(), second + 3)
        cocoons.dropped(mob, second + 4)
        cocoons.caught(mob, second + 5)
        assertEquals(setOf(139), unlocked)
    }

    @Test
    fun aFreshDigBreaksTheChain() = checkReset { cocoons.dug(mob) }

    @Test
    fun aWorldChangeBreaksTheChain() = checkReset { cocoons.clear() }

    private fun checkReset(reset: () -> Unit) {
        cocoons.caught(mob, 0)
        cocoons.hatched(mob, hatch, second)
        cocoons.died(mob, hatch, 2 * second)
        reset()
        cocoons.caught(mob, 2 * second + 1)
        cocoons.dropped(mob, 2 * second + 2)
        assertEquals(setOf(139), unlocked)
    }

    @Test
    fun oldKillsDoNotQualifyLaterCatchesOrDrops() {
        cocoons.caught(mob, 0)
        cocoons.hatched(mob, hatch, second)
        cocoons.died(mob, hatch, 2 * second)
        cocoons.caught(mob, 5 * second)
        cocoons.dropped(mob, 5 * second)
        assertEquals(setOf(139), unlocked)
    }

    @Test
    fun rareDropsHaveTheRightMob() {
        assertEquals(mapOf(
            "Chimera" to RareMob.INQ, "Shimmering Wool" to RareMob.KING,
            "Manti-core" to RareMob.MANTICORE, "Fateful Stinger" to RareMob.MANTICORE,
            "Brain Food" to RareMob.SPHINX, "Looting 7" to RareMob.SPHINX,
        ), RareDrops.rareDrops.associate { it.name to it.mob })
    }
}
