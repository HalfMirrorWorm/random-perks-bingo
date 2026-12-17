package com.randomperks.game

import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DashRulesTest {
    private val forward = Vec3(0.0, 0.0, 1.0)

    private fun airborne(look: Vec3, now: Long = 0, readyAt: Long = 0) =
        DashRules.velocityIfReady(look, onGround = false, riding = false, now = now, readyAt = readyAt)

    @Test
    fun `level dash sets horizontal speed and clears vertical movement`() {
        assertEquals(Vec3(0.0, 0.0, 0.9), airborne(forward))
    }

    @Test
    fun `looking straight up or down does not fall back to horizontal movement`() {
        for (y in listOf(-1.0, 1.0)) {
            assertEquals(Vec3(0.0, y * 0.9, 0.0), airborne(Vec3(0.0, y, 0.0)))
        }
    }

    @Test
    fun `diagonal dash follows pitch and yaw at unchanged total speed`() {
        for (pitch in listOf(-45f, 30f)) {
            val look = Vec3.directionFromRotation(pitch, 60f)
            val velocity = assertNotNull(airborne(look))
            assertEquals(0.9, velocity.length(), 0.0001)
            assertEquals(look.x * 0.9, velocity.x, 1e-8)
            assertEquals(look.y * 0.9, velocity.y, 1e-8)
            assertEquals(look.z * 0.9, velocity.z, 1e-8)
        }
    }

    @Test
    fun `another dash is available after sixty ticks without landing`() {
        val first = assertNotNull(airborne(forward, now = 100))
        val readyAt = 100 + DashRules.COOLDOWN_TICKS
        assertNull(airborne(forward, now = 159, readyAt = readyAt))
        assertEquals(first, airborne(forward, now = 160, readyAt = readyAt))
    }

    @Test
    fun `ground and mounts block a dash even when the cooldown is over`() {
        assertNull(DashRules.velocityIfReady(forward, onGround = true, riding = false, now = 200, readyAt = 160))
        assertNull(DashRules.velocityIfReady(forward, onGround = false, riding = true, now = 200, readyAt = 160))
    }
}
