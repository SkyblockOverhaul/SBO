package net.sbo.mod.test

import net.minecraft.world.phys.Vec3
import net.sbo.mod.diana.DianaMobDetect.OwnSpawn
import net.sbo.mod.diana.DianaMobDetect.PartyShares
import net.sbo.mod.diana.DianaMobDetect.RareMobOwnership
import net.sbo.mod.diana.DianaMobDetect.ReceivedPartyShare
import net.sbo.mod.diana.LootshareDisplay
import net.sbo.mod.diana.LootshareDisplay.LootshareStatus
import net.sbo.mod.diana.RareMob
import net.sbo.mod.utils.math.SboVec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

class LootshareOwnershipTest {
    private val first = UUID(0, 1)
    private val second = UUID(0, 2)
    private val start = TimeUnit.SECONDS.toNanos(10L)
    private val settle = TimeUnit.MILLISECONDS.toNanos(500L)

    @Test
    fun matchedSharesSurviveLongFightsAndBriefUnloadsButExpireAfterTheEncounter() {
        val shares = PartyShares(7)
        val later = start + TimeUnit.MINUTES.toNanos(2)
        val window = LootshareDisplay.RESPAWN_WINDOW_NS
        assertFalse(shares.expired(start, 7, active = true))
        assertFalse(shares.expired(later, 7, active = true))
        assertFalse(shares.expired(later, 7, active = false))
        assertFalse(shares.expired(later + window, 7, active = true))
        assertFalse(shares.expired(later + 2 * window, 7, active = false))
        assertTrue(shares.expired(later + 3 * window + 1, 7, active = false))
        assertTrue(PartyShares(7).expired(start, 8, active = true))
    }

    @Test
    fun receivedShareCannotAuthorizeUnsharedOwnOrUncertainMobs() {
        val share = ReceivedPartyShare(RareMob.INQ, SboVec.ZERO, 7, start)
        assertTrue(share.canReport(7, RareMobOwnership.OTHER, true))
        assertFalse(share.canReport(7, RareMobOwnership.OWN, true))
        assertFalse(share.canReport(7, RareMobOwnership.POSSIBLY_OWN, true))
        assertFalse(share.canReport(7, null, true))
        assertFalse(share.canReport(7, RareMobOwnership.OTHER, false))
        assertFalse(share.canReport(8, RareMobOwnership.OTHER, true))
    }

    @Test
    fun receivedShareOnlyMatchesRecentNearbyMobsOfTheSameType() {
        val share = ReceivedPartyShare(RareMob.INQ, SboVec.ZERO, 7, start)
        assertTrue(share.matches(RareMob.INQ, start - settle, Vec3.ZERO))
        assertTrue(share.matches(RareMob.INQ, start + settle, Vec3.ZERO))
        assertFalse(share.matches(RareMob.KING, start, Vec3.ZERO))
        assertFalse(share.matches(RareMob.INQ, 0L, Vec3.ZERO))
        assertFalse(share.matches(RareMob.INQ, start, Vec3(50.0, 0.0, 0.0)))
        assertFalse(share.expired(start + settle, 7))
        assertTrue(share.expired(start + settle, 8))
        assertTrue(share.expired(start + TimeUnit.SECONDS.toNanos(46), 7))
    }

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
