package com.randomperks.game

import kotlin.test.Test
import kotlin.test.assertEquals

class LuckyFishingTest {
    @Test
    fun `unenchanted rods and lure I through III get the vanilla lure III reduction`() {
        for (ticks in listOf(0, 100, 200, 300)) {
            assertEquals(300, PerkBoostQuery.luckyFishingReductionTicks(ticks), "original ticks = $ticks")
        }
    }

    @Test
    fun `stronger fishing time reductions are preserved`() {
        assertEquals(400, PerkBoostQuery.luckyFishingReductionTicks(400))
    }
}
