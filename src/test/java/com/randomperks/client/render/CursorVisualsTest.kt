package com.randomperks.client.render

import com.randomperks.client.render.CursorVisuals.Panel
import com.randomperks.game.cursor.CursorFlight
import com.randomperks.game.cursor.CursorTask
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CursorVisualsTest {
    @Test fun `size is bounded from near camera to the patrol limit`() {
        for (depth in listOf(0.38, 0.8, 2.79, 2.81, 8.0, 16.0, 32.0, 60.0)) {
            val own = CursorVisuals.height(depth, true, false, false)
            assertTrue(own in 0.019..0.046)
            assertTrue(CursorVisuals.height(depth, false, false, false) < own)
            assertTrue(CursorVisuals.height(depth, true, true, false) < own)
        }
        assertTrue(abs(CursorVisuals.height(2.79, true, false, false) -
            CursorVisuals.height(2.81, true, false, false)) < 0.0001)
    }

    @Test fun `center fades smoothly and hidden positions are culled before making models`() {
        fun alpha(x: Double, z: Double = 1.0, first: Boolean = true) =
            CursorVisuals.visibility(x, 0.0, z, 1.0, 1.0, first)
        assertEquals(0.0, alpha(0.0))
        assertEquals(0.0, alpha(0.09))
        assertTrue(alpha(0.13) in 0.01..0.99)
        assertTrue(alpha(0.13) < alpha(0.17))
        assertEquals(1.0, alpha(0.3))
        assertEquals(1.0, alpha(0.0, first = false))
        assertEquals(0.0, alpha(0.3, -1.0))
        assertEquals(0.0, alpha(0.03, 0.1))
        assertEquals(0.0, alpha(1.3))
        assertEquals(0.0, alpha(20.0, 64.0))
    }

    @Test fun `five simultaneous docks fit the viewport and keep recipe rows apart`() {
        for (fov in listOf(30.0, 70.0, 110.0)) for (aspect in listOf(1.0, 4.0/3, 16.0/9, 21.0/9)) {
            val fy = 1 / tan(Math.toRadians(fov / 2))
            val fx = fy / aspect
            val d = CursorVisuals.DOCK_DEPTH
            val unit = 2 * CursorVisuals.height(d, true, false, true) / CursorVisuals.HEIGHT
            for (i in 0 until CursorFlight.COUNT) {
                val side = CursorVisuals.side(i)
                val x = -side * CursorVisuals.DOCK_X * d / fx
                val y = CursorVisuals.row(i) * d / fy
                assertEquals(1.0, CursorVisuals.visibility(x, y, d, fx, fy, true))
                assertTrue(abs(x * fx / d) + 9 * unit / aspect < 1)
                assertTrue(abs(x * fx / d) - 55 * unit / aspect > 0.25)
                if (i >= 2) assertTrue(CursorVisuals.row(i - 2) - CursorVisuals.row(i) > 28 * unit + 0.018)
            }
        }
    }

    @Test fun `item centers remain aligned with the two side panels as the field of view changes`() {
        for (fov in listOf(30.0, 70.0, 110.0)) {
            val fy = 1 / tan(Math.toRadians(fov / 2))
            val unit = 2 * 0.048 / (fy * CursorVisuals.HEIGHT)
            for (axis in listOf(-2.0, -0.4, 0.0, 0.4, 2.0)) for (x in listOf(-46.0, -7.0, 7.0, 46.0)) {
                val lift = 6.6
                val ratio = CursorVisuals.depthRatio(unit, lift)
                val local = CursorVisuals.align(x, axis, lift, ratio)
                assertEquals(axis + x * unit, (axis + local * unit) / ratio, 1e-8)
            }
        }
    }

    @Test fun `only the owner sees active recipes and single input tasks have no empty grid`() {
        val f = CursorFlight(Vec3.ZERO, 0, 1, 0L, 5, false, CursorTask.MAKE, 2, 20, listOf(1, 0, 3))
        assertEquals(Panel.RECIPE, CursorVisuals.panel(f, true))
        assertEquals(Panel.PROCESS, CursorVisuals.panel(f.copy(grid = listOf(1)), true))
        assertEquals(Panel.PROCESS, CursorVisuals.panel(f.copy(task = CursorTask.RECYCLE, grid = emptyList()), true))
        assertEquals(Panel.FURNACE, CursorVisuals.panel(f.copy(task = CursorTask.SMELT), true))
        assertEquals(Panel.NONE, CursorVisuals.panel(f.copy(returning = true), true))
        assertEquals(Panel.NONE, CursorVisuals.panel(f, false))
        assertEquals(Panel.NONE, CursorVisuals.panel(null, true))
    }

    @Test fun `long jobs fold to their output and short recipes stay open`() {
        assertEquals(1f, CursorVisuals.detail(20.0, 20))
        assertEquals(1f, CursorVisuals.detail(18.0, 400))
        assertEquals(0.5f, CursorVisuals.detail(24.0, 400))
        assertEquals(0f, CursorVisuals.detail(28.0, 400))
        assertEquals(0f, CursorVisuals.detail(399.0, 400))
        assertEquals(0f, CursorVisuals.inputScale(0.5f))
        for (panel in listOf(Panel.PROCESS, Panel.FURNACE, Panel.RECIPE)) {
            assertEquals(CursorVisuals.CARGO_X, CursorVisuals.outputX(panel, 0f))
            assertTrue(CursorVisuals.outputX(panel, 0.5f) < CursorVisuals.outputX(panel, 1f))
        }
        // 交付物品放大到 15 单位宽时，也要与指针保持间距。
        assertTrue(CursorVisuals.CARGO_X - 7.5f > 8f)
    }

    @Test fun `crossing fades a passing cursor without obscuring a working one`() {
        val job = CursorFlight(Vec3.ZERO, 0, 1, 1L, 10, false, CursorTask.MINE)
        fun box(i: Int, x: Double, arrived: Boolean, opacity: Double = 1.0) =
            CursorVisuals.bounds(i, x, 0.0, 0.04, opacity, Panel.NONE, 1f, job, arrived, false)
        val moving = box(0, 0.0, false)
        val working = box(3, 0.0, true)
        assertEquals(1.0, working.cover(listOf(moving, working)))
        assertEquals(0.0, moving.cover(listOf(working, moving)))
        assertEquals(1.0, moving.cover(listOf(box(3, 0.0, true, 0.0))))
        assertEquals(1.0, moving.cover(listOf(box(3, 0.5, true))))
        assertTrue(moving.cover(listOf(box(3, 0.185, true))) in 0.01..0.99)
        assertEquals(1.0, moving.cover(listOf(box(3, 0.0, false))))
    }

    @Test fun `five working cursors cannot mask each other even when exactly aligned`() {
        val job = CursorFlight(Vec3.ZERO, 0, 1, 1L, 10, false, CursorTask.MINE)
        val group = List(CursorFlight.COUNT) {
            CursorVisuals.bounds(it, 0.7, 0.0, 0.045, 1.0, Panel.NONE, 1f, job, true, false)
        }
        for (box in group) {
            assertTrue(box.cover(group) >= 0.67)
            assertEquals(box.cover(group), box.cover(group.reversed()))
        }
    }
}
