package com.randomperks.game

import com.randomperks.perk.content.MythicPerks
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerkTargetsTest {
    @Test
    fun `only living connected players outside spectator mode are available`() {
        assertTrue(PerkTargets.isActive(alive = true, removed = false, spectator = false, disconnected = false))
        assertFalse(PerkTargets.isActive(alive = false, removed = false, spectator = false, disconnected = false))
        assertFalse(PerkTargets.isActive(alive = true, removed = true, spectator = false, disconnected = false))
        assertFalse(PerkTargets.isActive(alive = true, removed = false, spectator = true, disconnected = false))
        assertFalse(PerkTargets.isActive(alive = true, removed = false, spectator = false, disconnected = true))
    }

    @Test
    fun `pickpocket loses its target when the players become teammates`() {
        val source = UUID.randomUUID()
        val target = UUID.randomUUID()
        assertTrue(PerkTargets.isEnemy(source, "red", target, "blue"))
        assertFalse(PerkTargets.isEnemy(source, "red", target, "red"))
        assertFalse(PerkTargets.isEnemy(source, "blue", target, "blue"))
    }

    @Test
    fun `unassigned players can pickpocket others but never themselves`() {
        val source = UUID.randomUUID()
        val target = UUID.randomUUID()
        assertTrue(PerkTargets.isEnemy(source, null, target, null))
        assertTrue(PerkTargets.isEnemy(source, null, target, "blue"))
        assertTrue(PerkTargets.isEnemy(source, "red", target, null))
        assertFalse(PerkTargets.isEnemy(source, null, source, null))
    }

    @Test
    fun `glitch ignores items in the hotbar armor and offhand`() {
        val outsideBackpack = (0..8) + (36..40)
        assertTrue(MythicPerks.Hodgepodge.occupiedSlots { false }.isEmpty())
        assertTrue(MythicPerks.Hodgepodge.occupiedSlots { it in outsideBackpack }.isEmpty())
    }

    @Test
    fun `glitch includes both ends of the 27 main inventory slots`() {
        assertEquals(listOf(9, 35), MythicPerks.Hodgepodge.occupiedSlots { it == 9 || it == 35 })
        assertEquals((9..35).toList(), MythicPerks.Hodgepodge.occupiedSlots { true })
    }
}
