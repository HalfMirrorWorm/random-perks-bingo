package com.randomperks.client.render

import com.randomperks.game.cursor.CursorFlight
import com.randomperks.game.cursor.CursorTask
import net.minecraft.world.phys.Vec3
import kotlin.test.*

class CursorMotionTest {
    private val first = CursorFlight(Vec3(5.0, 0.0, -8.0), 0, 1, 0L, 8, false, CursorTask.MINE, 1, 80)
    private val home = Vec3(-0.4, 0.0, -0.38)
    private val patrol = Vec3(-4.0, 0.5, -12.0)
    private val forward = Vec3(0.0, 0.0, -1.0)
    private fun CursorMotion.frame(t: Double, f: CursorFlight?, owner: Vec3 = Vec3.ZERO, fp: Boolean = true) =
        step(t, f, owner, patrol.add(owner), home, f?.destination ?: home, Vec3.ZERO, 0.0, fp, Vec3.ZERO, forward)

    @Test fun `retarget and return keep the last world position instead of jumping to patrol`() {
        val motion = CursorMotion()
        val a = (0..4).map { motion.frame(it.toDouble(), first) }.last()
        val next = first.copy(start = 4, destination = Vec3(8.0, 0.0, -3.0), travel = 4, task = CursorTask.FIGHT)
        assertEquals(a, motion.frame(4.0, next))
        val b = (5..8).map { motion.frame(it.toDouble(), next) }.last()
        assertTrue(b.distanceTo(next.destination) < 0.00001)
        val back = next.copy(start = 8, travel = 10, returning = true)
        assertEquals(b, motion.frame(8.0, back))
        for (time in 9..14) motion.frame(time.toDouble(), back)
        assertTrue(motion.frame(14.5, back).distanceTo(home) < 0.00001)
        for (time in 15..17) motion.frame(time.toDouble(), back)
        assertTrue(motion.frame(18.0, back).distanceTo(patrol) < 0.00001)
    }

    @Test fun `moving target coordinates do not repeatedly restart the flight`() {
        val motion = CursorMotion()
        motion.frame(0.0, null)
        for (i in 1..15) {
            val destination = Vec3(3.0 + i / 10.0, 1.0, -5.0)
            val at = motion.frame(i.toDouble(), first.copy(destination = destination, entity = 13))
            if (i >= first.travel) assertTrue(at.distanceTo(destination) < 0.00001)
        }
    }

    @Test fun `trails follow previous frames and reset across teleports camera changes and time jumps`() {
        val motion = CursorMotion()
        for (i in 0..10) motion.frame(i * 0.2, null, Vec3(i * 0.2, 0.0, 0.0))
        assertEquals(patrol.x + 1.3, assertNotNull(motion.past(0.7)).x, 0.00001)
        motion.frame(2.2, null, Vec3(50.0, 0.0, 0.0))
        assertNull(motion.past(0.1))
        motion.frame(2.4, null, Vec3(50.0, 0.0, 0.0), false)
        assertNull(motion.past(0.1))
        motion.frame(20.0, null)
        assertNull(motion.past(0.1))
        motion.frame(1.0, first)
        assertNull(motion.past(0.1))
    }

    @Test fun `perspective interpolation stays linear in screen space at every depth`() {
        for (from in listOf(0.38, 1.0, 32.0)) for (to in listOf(0.38, 5.0, 64.0)) {
            for (i in 0..20) {
                val f = i / 20.0
                val t = CursorMotion.perspective(f, from, to)
                val projected = t * to / ((1 - t) * from + t * to)
                assertEquals(f, projected, 0.000001)
            }
        }
        assertEquals(0.5, CursorMotion.perspective(0.5, -1.0, 0.38))
    }

    @Test fun `ingredient entry is independent of recipe duration and the delivery pulse is brief`() {
        assertEquals(0f, CursorVisuals.ingredientEntry(0.0, 0))
        assertEquals(1f, CursorVisuals.ingredientEntry(5.0, 8))
        assertEquals(0f, CursorVisuals.delivery(0.0))
        assertEquals(1f, CursorVisuals.delivery(0.64))
        assertEquals(0f, CursorVisuals.delivery(1.0))
        assertEquals(0.0, CursorVisuals.separation(0.15))
        assertTrue(CursorVisuals.separation(0.0) > CursorVisuals.separation(0.08))
    }

    @Test fun `delivery arcs separate above and below the same route and reach the same dock`() {
        val back = first.copy(returning = true, travel = 20)
        val upper = CursorMotion()
        val lower = CursorMotion()
        fun sample(track: CursorMotion, time: Double, bend: Double) =
            track.step(time, back, Vec3.ZERO, patrol, home, first.destination, Vec3.ZERO, 0.0, true,
                Vec3.ZERO, forward, Vec3(0.0, bend, 0.0))
        for (tick in 0..20) {
            val a = sample(upper, tick.toDouble(), 0.15)
            val b = sample(lower, tick.toDouble(), -0.15)
            assertEquals(a.z, b.z, 1e-6)
            if (tick == 6) assertTrue((a.y - b.y) / -a.z > 0.29)
            if (tick == 13) assertTrue(a.distanceTo(home) < 1e-6 && b.distanceTo(home) < 1e-6)
            if (tick == 20) assertTrue(a.distanceTo(patrol) < 1e-6 && b.distanceTo(patrol) < 1e-6)
        }
    }
}
