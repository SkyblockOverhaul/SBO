package net.sbo.mod.test

import net.sbo.mod.diana.DianaMobDetect.OwnSpawn
import net.sbo.mod.diana.DianaMobDetect.RareMobOwnership
import net.sbo.mod.diana.LootshareDisplay
import net.sbo.mod.diana.LootshareDisplay.LootshareStatus
import net.sbo.mod.diana.RareMob
import net.sbo.mod.utils.math.SboVec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

class LootshareOwnershipTest {
    private val first = UUID(0, 1)
    private val second = UUID(0, 2)
    private val start = TimeUnit.SECONDS.toNanos(10L)
    private val settle = TimeUnit.MILLISECONDS.toNanos(500L)

    @Test
    fun brieflyWaitsForTheSecondStandAndMatchesTheStandNearTheDig() {
        val spawn = OwnSpawn(RareMob.INQ, SboVec.ZERO, start)
        spawn.observeCandidate(second, 12.0, start, start)
        assertNull(spawn.findMatch(start + settle / 2, emptySet()))

        spawn.observeCandidate(first, 2.0, start + settle / 2, start + settle / 2)
        assertEquals(first, spawn.findMatch(start + settle, emptySet()))
        assertEquals(setOf(first, second), spawn.candidateUuids)
    }

    @Test
    fun arrivalTimeCanDistinguishTwoNearbyInquisitors() {
        val spawn = OwnSpawn(RareMob.INQ, SboVec.ZERO, start)
        spawn.observeCandidate(first, 3.0, start, start)
        spawn.observeCandidate(second, 2.5, start + settle, start + settle)

        assertEquals(first, spawn.findMatch(start + settle, emptySet()))
    }

    @Test
    fun tiedStandsStayAmbiguousAndAClaimedStandCannotMatchAgain() {
        val spawn = OwnSpawn(RareMob.INQ, SboVec.ZERO, start)
        spawn.observeCandidate(first, 3.0, start, start)
        spawn.observeCandidate(second, 3.0, start, start)

        assertNull(spawn.findMatch(start + settle, emptySet()))
        assertNull(spawn.findMatch(start + spawn.matchWindowNs + 1, emptySet()))
        assertEquals(second, spawn.findMatch(start + settle, setOf(first)))
    }

    @Test
    fun arrivalTimeAloneDoesNotResolveDelayedCombatStands() {
        for (spawn in listOf(OwnSpawn(RareMob.SPHINX, SboVec.ZERO, start), OwnSpawn(RareMob.INQ, SboVec.ZERO, start, fromCocoon = true))) {
            spawn.observeCandidate(first, 3.0, start, start)
            spawn.observeCandidate(second, 3.0, start + settle, start + settle)
            assertNull(spawn.findMatch(start + settle, emptySet()))
        }
    }

    @Test
    fun pendingOwnershipKeepsTheLabelHiddenEvenAfterReachingTheDamageThreshold() {
        assertNull(LootshareDisplay.statusFor(RareMobOwnership.POSSIBLY_OWN, damageMet = false, debug = false))
        assertNull(LootshareDisplay.statusFor(RareMobOwnership.POSSIBLY_OWN, damageMet = true, debug = false))
        assertEquals(LootshareStatus.SECURED, LootshareDisplay.statusFor(RareMobOwnership.OTHER, damageMet = true, debug = false))
        assertNull(LootshareDisplay.statusFor(RareMobOwnership.OWN, damageMet = true, debug = false))
    }
}
