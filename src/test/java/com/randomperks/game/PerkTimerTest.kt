package com.randomperks.game

import com.randomperks.state.PlayerPerkState
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PerkTimerTest {
    private val state = PlayerPerkState(UUID.randomUUID())

    @Test
    fun `supplies keep thirty seconds even after countdown and block restoration`() {
        val keys = listOf(
            "seeker_supply_line", "seeker_ender_supply", "seeker_ender_cache",
            "seeker_alchemist", "artisan_enchanter",
        )
        for (key in keys) state.cooldowns[key] = 12_600L
        // 检查点后过了 5 分钟，另有 200 tick 倒计时和 54 tick 方块恢复。
        val now = 18_254
        state.rebaseTimers(savedAtTick = 12_000L, currentTick = now)
        for (key in keys) assertEquals(600L, state.cooldowns.getValue(key) - now, key)
    }

    @Test
    fun `expired and ready abilities stay ready while active cooldowns retain their own delays`() {
        state.cooldowns["dragon_tamer_mount"] = 99L
        state.cooldowns["summon_dragon_tamer"] = 100L
        state.cooldowns["waypoint_clock_cooldown"] = 160L
        state.cooldowns["harvest_cat_aura"] = 117L
        state.rebaseTimers(100L, 5_000)
        assertTrue(state.cooldowns.getValue("dragon_tamer_mount") <= 5_000L)
        assertEquals(5_000L, state.cooldowns["summon_dragon_tamer"])
        assertEquals(5_060L, state.cooldowns["waypoint_clock_cooldown"])
        assertEquals(5_017L, state.cooldowns["harvest_cat_aura"])
    }

    @Test
    fun `dash prediction receives remaining ticks or clears an obsolete deadline`() {
        state.cooldowns[DashRules.PERK_ID] = 127L
        state.rebaseTimers(100L, 8_000)
        val readyAt = state.cooldowns.getValue(DashRules.PERK_ID)
        val packet = DashRules.cooldownPacket(8_000L, readyAt)
        assertEquals(DashRules.COOLDOWN_GROUP, packet.cooldownGroup())
        assertEquals(27, packet.duration())
        assertEquals(0, DashRules.cooldownPacket(8_027L, readyAt).duration())
        assertEquals(0, DashRules.cooldownPacket(8_050L, 0L).duration())
    }

    @Test
    fun `shift previous arrow refill and effect end without shifting durations or counters`() {
        state.memory.putAll(
            mapOf(
                "homing_quiver_tick" to "10200", "soul_out_end" to "12150",
                "doomsday_remaining" to "500", "big_dog_timer" to "240", "streak_current" to "2",
            ),
        )
        state.rebaseTimers(12_000L, 18_254)
        assertEquals(600L, state.memory.getValue("homing_quiver_tick").toLong() + 2_400L - 18_254L)
        assertEquals("18404", state.memory["soul_out_end"])
        assertEquals("500", state.memory["doomsday_remaining"])
        assertEquals("240", state.memory["big_dog_timer"])
        assertEquals("2", state.memory["streak_current"])
    }

    @Test
    fun `a restart followed by rewind preserves time already spent waiting for arrows`() {
        state.memory["homing_quiver_tick"] = "10200"
        state.cooldowns["seeker_supply_line"] = 12_600L
        state.rebaseTimers(12_000L, 20)
        assertEquals("-1780", state.memory["homing_quiver_tick"])
        assertEquals(620L, state.cooldowns["seeker_supply_line"])
        // 重启后再等 200 tick 记录检查点，补给和补箭都还剩 400 tick。
        state.rebaseTimers(220L, 3_000)
        assertEquals(3_400L, state.memory.getValue("homing_quiver_tick").toLong() + 2_400L)
        assertEquals(3_400L, state.cooldowns["seeker_supply_line"])
    }

    @Test
    fun `legacy saves and unparseable memory remain untouched`() {
        state.cooldowns["seeker_supply_line"] = 123L
        state.memory["homing_quiver_tick"] = "20"
        state.memory["soul_out_end"] = "invalid"
        state.rebaseTimers(-1L, 5_000)
        assertEquals(123L, state.cooldowns["seeker_supply_line"])
        assertEquals("20", state.memory["homing_quiver_tick"])
        state.rebaseTimers(4_000L, 1)
        assertEquals(0L, state.cooldowns["seeker_supply_line"])
        assertEquals("invalid", state.memory["soul_out_end"])
    }
}
