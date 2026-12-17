package com.randomperks.game

import com.randomperks.perk.content.SummonPerks
import com.randomperks.state.PlayerPerkState
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResonanceTest {
    private val owner = UUID.randomUUID()
    private val teammate = UUID.randomUUID()

    @Test
    fun `unlinked resonance can be reopened without a stored charge`() {
        val perk = SummonPerks.Resonance
        val state = PlayerPerkState(owner)
        state.ownedPerks.add(perk)
        assertFalse(perk.isOneTime)
        assertEquals(0, state.usesRemaining(perk))
        assertTrue(perk.canActivate(state))
        assertTrue(state.usedPerks.isEmpty())
    }

    @Test
    fun `changing teams blocks selection until both are teammates again`() {
        assertFalse(ResonanceService.eligiblePair(owner, "red", false, teammate, "blue", false))
        assertFalse(ResonanceService.eligiblePair(owner, null, false, teammate, null, false))
        assertFalse(ResonanceService.eligiblePair(owner, "red", false, owner, "red", false))
        assertTrue(ResonanceService.eligiblePair(owner, "red", false, teammate, "red", false))
    }

    @Test
    fun `neither player can replace an existing link from an old picker`() {
        assertFalse(ResonanceService.eligiblePair(owner, "red", true, teammate, "red", false))
        assertFalse(ResonanceService.eligiblePair(owner, "red", false, teammate, "red", true))
        assertFalse(ResonanceService.eligiblePair(owner, "red", true, teammate, "red", true))
    }

    @Test
    fun `other passive and stored perks keep their activation rules`() {
        val state = PlayerPerkState(owner)
        val stored = SummonPerks.RemoteTransfer
        state.ownedPerks.addAll(listOf(SummonPerks.DragonTamer, stored))
        assertFalse(SummonPerks.DragonTamer.canActivate(state))
        assertTrue(stored.canActivate(state))
        state.consumeUse(stored)
        assertFalse(stored.canActivate(state))
    }
}
