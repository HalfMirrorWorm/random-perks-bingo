package com.randomperks.game

import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SwiftPerks
import net.minecraft.world.phys.Vec3
import kotlin.math.*
import kotlin.test.*

class BhopRulesTest {
    private val forward = Vec3(0.0, 0.0, 0.98)
    private val left = Vec3(0.98, 0.0, 0.0)

    private fun step(
        v: Vec3, keys: Vec3 = forward, yaw: Float = 0f, speed: Float = 0.13f,
        ground: Boolean = true, block: Float = 0.6f,
    ) = BhopRules.move(v, keys, yaw, speed, ground, block)

    @Test fun `passive purple swift perk`() {
        assertEquals("swift_bhop", SwiftPerks.Bhop.id)
        assertEquals(PerkArchetype.SWIFT, SwiftPerks.Bhop.archetype)
        assertEquals(PerkRarity.PURPLE, SwiftPerks.Bhop.rarity)
        assertFalse(SwiftPerks.Bhop.isOneTime)
    }

    @Test fun `ground accelerates to attribute based speed and respects reduced input`() {
        fun terminal(speed: Float, keys: Vec3 = forward): Double {
            var v = Vec3.ZERO
            repeat(15) { v = step(v, keys, speed = speed) }
            return v.horizontalDistance()
        }
        val sprint = terminal(0.13f)
        assertTrue(step(Vec3.ZERO).z in 0.0..sprint * 0.51)
        assertEquals(5.61, sprint * 20, 0.01)
        assertEquals(1.3, sprint / terminal(0.1f), 1e-6)
        assertEquals(1.08, terminal(0.108f) / terminal(0.1f), 1e-6)
        assertEquals(sprint * 0.2, terminal(0.13f, forward.scale(0.2)), 1e-6)
    }

    @Test fun `diagonal movement is normalized and turns follow yaw`() {
        val diagonal = step(Vec3.ZERO, Vec3(1.0, 0.0, 1.0))
        assertEquals(step(Vec3.ZERO, Vec3(0.0, 0.0, 1.0)).length(), diagonal.length(), 1e-9)
        val west = step(Vec3.ZERO, yaw = 90f)
        assertTrue(west.x < 0)
        assertEquals(0.0, west.z, 1e-9)
        assertEquals(-west.x, step(Vec3.ZERO, left).x, 1e-9)
    }

    @Test fun `coasting preserves airborne speed and ground braking stops without reversing`() {
        val v = Vec3(0.2, -0.3, -0.45)
        assertEquals(v, step(v, Vec3.ZERO, ground = false))
        val braked = step(v, Vec3.ZERO)
        assertEquals(v.x * 0.8, braked.x, 1e-7)
        assertEquals(v.z * 0.8, braked.z, 1e-7)
        assertEquals(v.y, braked.y)
        assertTrue(step(v, Vec3.ZERO, block = 0.98f).horizontalDistance() > braked.horizontalDistance())
        assertEquals(Vec3.ZERO, step(Vec3(0.001, 0.0, 0.0), Vec3.ZERO))
    }

    @Test fun `takeoff bypasses friction without adding a second sprint boost`() {
        val launch = Vec3(0.0, 0.42, 0.45)
        assertEquals(launch, step(launch))
        assertEquals(launch, step(launch, Vec3.ZERO))
        assertTrue(step(Vec3(0.0, 0.0, 0.45)).z < launch.z)
    }

    @Test fun `only the wish direction is capped while dashing and double jumping`() {
        val dash = Vec3(0.0, 0.55, 0.9)
        val next = step(dash, left, ground = false)
        assertEquals(0.03, next.x, 1e-9)
        assertEquals(dash.z, next.z)
        assertEquals(dash.y, next.y)
        assertEquals(next, step(next, left, ground = false))
        assertTrue(next.horizontalDistance() > dash.horizontalDistance())
        assertEquals(0.9, step(dash, ground = false).z)
    }

    @Test fun `alternating air strafes build speed but holding forward does not`() {
        var v = Vec3(0.0, 0.0, 0.28)
        var straight = v
        repeat(60) { tick ->
            val yaw = Math.toDegrees(atan2(-v.x, v.z)).toFloat()
            val keys = if (tick / 6 % 2 == 0) left else left.scale(-1.0)
            v = step(v, keys, yaw, ground = false)
            straight = step(straight, ground = false)
        }
        assertEquals(0.28, straight.z, 1e-9)
        assertEquals(sqrt(0.28 * 0.28 + 60 * 0.03 * 0.03), v.horizontalDistance(), 1e-6)
    }
}
