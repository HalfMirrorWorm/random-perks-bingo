package com.randomperks.game

import com.randomperks.state.PlayerPerkState
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PerkStatusTest {
    private val state = PlayerPerkState(UUID.randomUUID())

    @Test
    fun `relinking never multiplies the remaining pool`() {
        for (health in listOf(1.0, 5.0, 10.0, 29.0, 40.0)) {
            var pool = health
            repeat(20) {
                val a = ResonanceService.splitHealth(pool, 40.0, 16.0)
                val b = ResonanceService.splitHealth(pool, 40.0, 24.0)
                assertEquals(pool * 0.4, a.toDouble(), 0.00001)
                pool = (a + b).toDouble()
            }
            assertEquals(health, pool, 0.00001)
        }
    }

    @Test
    fun `split handles dead and overhealed players`() {
        assertEquals(0f, ResonanceService.splitHealth(0.0, 40.0, 20.0))
        assertEquals(0f, ResonanceService.splitHealth(20.0, 0.0, 20.0))
        assertEquals(24f, ResonanceService.splitHealth(80.0, 40.0, 24.0))
    }

    @Test
    fun `cooldowns round up before zero`() {
        assertEquals("0:00", PerkStatus.clock(-1))
        assertEquals("0:01", PerkStatus.clock(1))
        assertEquals("1:00", PerkStatus.clock(1200))
        assertEquals("1:01", PerkStatus.clock(1201))
    }

    @Test
    fun `periodic supplies use the actual server deadline`() {
        for (id in listOf("seeker_supply_line", "seeker_ender_supply", "seeker_ender_cache",
            "seeker_alchemist", "artisan_enchanter", "harvest_cat_aura")) {
            state.cooldowns[id] = 1440
            assertEquals(440L, PerkStatus.supplyTicks(id, state, 1000))
        }
        assertNull(PerkStatus.supplyTicks("swift_dash", state, 0))
    }

    @Test
    fun `timers distinguish elapsed seconds from remaining ticks`() {
        state.memory.putAll(mapOf("homing_quiver_tick" to "200", "big_dog_timer" to "440",
            "well_fed_seconds" to "80", "pig_carrot_seconds" to "22"))
        assertEquals(600L, PerkStatus.supplyTicks("hunter_homing_bow", state, 2000))
        assertEquals(440L, PerkStatus.supplyTicks("summon_big_dog", state, 2000))
        assertEquals(200L, PerkStatus.supplyTicks("harvest_well_fed", state, 2000))
        assertEquals(160L, PerkStatus.supplyTicks("harvest_pig_morph", state, 2000))
    }

    @Test
    fun `synergy numbers exclude the perk itself`() {
        assertEquals(18, PerkBoostQuery.tailwindPercent(0))
        assertEquals(30, PerkBoostQuery.tailwindPercent(4))
        assertEquals(0.24f, PerkBoostQuery.veinChance(2), 0.00001f)
    }

    @Test
    fun `doomsday shows remaining drops separately from its duration`() {
        val state = PlayerPerkState(java.util.UUID.randomUUID())
        assertEquals(4, PerkBoostQuery.dropsLeft(state))
        state.memory["doomsday_kills"] = "3"
        assertEquals(1, PerkBoostQuery.dropsLeft(state))
        state.memory["doomsday_kills"] = "5"
        assertEquals(0, PerkBoostQuery.dropsLeft(state))
    }
}
