package com.randomperks.game

import com.randomperks.client.SneakTaps
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SwiftPerks
import com.randomperks.state.PlayerPerkState
import net.minecraft.world.entity.Pose
import java.util.UUID
import kotlin.test.*

class CrawlTest {
    private val taps = SneakTaps()

    private fun press(time: Long): Boolean {
        val result = taps.update(true, time)
        assertFalse(taps.update(false, time + 5))
        return result
    }

    @Test fun `only the fourth press toggles and the next four can exit`() {
        val hits = (1..8).filter { press(it * 180L) }
        assertEquals(listOf(4, 8), hits)
    }

    @Test fun `held keys and auto repeat never count as new taps`() {
        assertFalse(taps.update(true, 0))
        repeat(40) { assertFalse(taps.update(true, it * 10L)) }
        assertFalse(taps.update(false, 405))
        assertFalse(press(420))
        assertFalse(press(440))
        assertTrue(press(465))
    }

    @Test fun `slow presses and interrupted sequences expire`() {
        repeat(3) { assertFalse(press(it * 100L)) }
        assertFalse(press(701))
        assertFalse(press(800))
        assertFalse(press(900))
        taps.reset()
        repeat(3) { assertFalse(press(1000 + it * 500L)) }
        assertTrue(press(2500))
    }

    @Test fun `only upright poses may be replaced`() {
        assertTrue(CrawlService.overrideable(Pose.STANDING))
        assertTrue(CrawlService.overrideable(Pose.CROUCHING))
        for (pose in listOf(Pose.SLEEPING, Pose.DYING, Pose.FALL_FLYING, Pose.SPIN_ATTACK, Pose.SWIMMING))
            assertFalse(CrawlService.overrideable(pose))
    }

    @Test fun `crawl clears on disconnect and reset without consuming stored uses`() {
        val state = PlayerPerkState(UUID.randomUUID())
        val perk = SwiftPerks.Crawl
        assertEquals(PerkArchetype.SWIFT, perk.archetype)
        assertEquals(PerkRarity.BLUE, perk.rarity)
        assertFalse(perk.isOneTime)
        state.ownedPerks.add(perk)
        state.crawling = true
        state.clearViews()
        assertTrue(state.hasPerk(CrawlService.PERK_ID))
        assertFalse(state.crawling)
        state.crawling = true
        state.reset()
        assertFalse(state.crawling)
        assertFalse(state.hasSavedData())
    }
}
