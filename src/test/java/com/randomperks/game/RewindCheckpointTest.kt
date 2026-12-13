package com.randomperks.game

import com.randomperks.perk.content.MythicPerks
import com.randomperks.perk.content.SwiftPerks
import com.randomperks.state.ChoiceKind
import com.randomperks.state.OfferKind
import com.randomperks.state.PlayerPerkState
import me.jfenn.bingo.api.data.BingoGameStatus
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RewindCheckpointTest {
    private val schedule = RewindCheckpointSchedule()

    @Test
    fun `playing restart waits for a player snapshot and then captures every ten minutes`() {
        schedule.afterRestart(BingoGameStatus.PLAYING)
        schedule.tick(1) { false }
        schedule.tick(17_000) { false }
        assertFalse(schedule.capturing)

        val checkpoints = mutableListOf<Int>()
        fun onlineTick(now: Int) {
            schedule.tick(now) { checkpoints.add(now) }
        }
        onlineTick(17_001)
        assertTrue(schedule.capturing)
        onlineTick(17_002)
        onlineTick(29_000)
        onlineTick(29_001)
        onlineTick(41_001)
        assertEquals(listOf(17_001, 29_001, 41_001), checkpoints)
    }

    @Test
    fun `lobby countdown and postgame do not start capturing on restart`() {
        for (status in listOf(BingoGameStatus.PREGAME, BingoGameStatus.STARTING, BingoGameStatus.POSTGAME)) {
            schedule.afterRestart(status)
            schedule.tick(20_000) { error("Unexpected checkpoint during $status") }
            assertFalse(schedule.capturing)
        }
    }

    @Test
    fun `reset cancels a deferred capture and a fresh round gets its own checkpoint`() {
        schedule.afterRestart(BingoGameStatus.PLAYING)
        schedule.stop()
        schedule.tick(100) { error("A stopped game must not capture on join") }
        schedule.waitForFirstCheckpoint()
        schedule.tick(101) { true }
        assertTrue(schedule.capturing)
        schedule.afterRestart(BingoGameStatus.PLAYING)
        schedule.tick(102) { error("An active recording must not restart") }
    }

    @Test
    fun `continuing with a saved checkpoint keeps it until the next interval`() {
        schedule.waitForFirstCheckpoint()
        schedule.tick(1) { true }
        schedule.stop()
        schedule.tick(12_001) { error("Paused round must not capture") }
        schedule.resume(20_000)
        schedule.tick(31_999) { error("Existing checkpoint overwritten on resume") }
        var captured = false
        schedule.tick(32_000) {
            captured = true
            true
        }
        assertTrue(captured)
    }

    @Test
    fun `unavailable rewind preserves the offer and allows a different pick`() {
        val state = PlayerPerkState(UUID.randomUUID())
        val offer = listOf(MythicPerks.TimeRewind.id, SwiftPerks.Speed.id)
        state.pendingOffers.add(offer)
        state.pendingOfferKinds.add(OfferKind.NORMAL)
        state.pendingOrder.add(ChoiceKind.PERK)
        state.pendingOrder.add(ChoiceKind.TRAIT)

        assertFalse(PerkOfferService.claimOffer(state, MythicPerks.TimeRewind))
        assertEquals(offer, state.currentOffer())
        assertEquals(listOf(ChoiceKind.PERK, ChoiceKind.TRAIT), state.pendingOrder)
        assertEquals(listOf(OfferKind.NORMAL), state.pendingOfferKinds)
        assertTrue(state.ownedPerks.isEmpty())

        assertTrue(PerkOfferService.claimOffer(state, SwiftPerks.Speed))
        assertEquals(listOf(ChoiceKind.TRAIT), state.pendingOrder)
        assertTrue(state.pendingOffers.isEmpty())
        assertTrue(state.pendingOfferKinds.isEmpty())
        assertEquals(SwiftPerks.Speed.id, state.ownedPerks.single().id)
    }
}
