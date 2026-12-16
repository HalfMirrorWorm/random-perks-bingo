package com.randomperks.client.screen

import net.minecraft.client.StringSplitter
import net.minecraft.network.chat.Style
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerkGridLayoutTest {
    @Test
    fun `wheel scrolling reaches every visible choice including the final partial row`() {
        for ((width, height) in listOf(320 to 240, 360 to 240, 480 to 270, 640 to 360, 960 to 540)) {
            for (count in listOf(1, 2, 5, 13, 14, 54)) {
                for (hintLines in 1..2) {
                    val grid = PerkGridLayout(width, height, count, hintLines)
                    assertTrue(grid.left >= 0 && grid.right <= width)
                    assertTrue(grid.top >= PerkGridLayout.HINT_Y + hintLines * PerkGridLayout.LINE_HEIGHT)
                    assertTrue(grid.maxLines >= 3)
                    assertTrue(PerkGridLayout.DESCRIPTION_Y + grid.maxLines * 10 <= grid.cardHeight - 4)
                    val reached = mutableSetOf<Int>()
                    for (step in 0..count) {
                        for (i in 0 until count) {
                            val y = grid.cardY(i)
                            if (y < grid.top || y + grid.cardHeight > grid.bottom) continue
                            assertTrue(i >= grid.firstVisibleIndex)
                            val hit = grid.cardAt(grid.cardX(i) + grid.cardWidth / 2.0, y + grid.cardHeight / 2.0)
                            assertEquals(i, hit)
                            reached.add(hit)
                        }
                        if (grid.scrollOffset == grid.maxScroll) break
                        assertTrue(grid.scroll(-1.0))
                    }
                    assertEquals((0 until count).toSet(), reached, "$width x $height, $count choices")
                    if (grid.maxScroll > 0) {
                        assertEquals(grid.bottom, grid.cardY(count - 1) + grid.cardHeight)
                        grid.scroll(1000.0)
                        assertEquals(0, grid.scrollOffset)
                    }
                }
            }
        }
    }

    @Test
    fun `thumb dragging and track clicks cannot select cards`() {
        val grid = PerkGridLayout(480, 270, 14, 1)
        val x = grid.barX.toDouble()
        assertTrue(grid.maxScroll > 0)
        assertTrue(grid.beginDrag(x, grid.thumbTop + 3.0))
        grid.dragTo(grid.bottom + 100.0)
        assertEquals(grid.maxScroll, grid.scrollOffset)
        assertEquals(grid.bottom, grid.thumbTop + grid.thumbHeight)
        assertEquals(-1, grid.cardAt(grid.cardX(13).toDouble(), grid.cardY(13).toDouble()))
        grid.endDrag()
        assertEquals(13, grid.cardAt(grid.cardX(13).toDouble(), grid.cardY(13).toDouble()))
        assertEquals(-1, grid.cardAt(x, grid.bottom - 1.0))
        assertTrue(grid.beginDrag(x, grid.top.toDouble()))
        assertEquals(0, grid.scrollOffset)
        grid.endDrag()
        assertFalse(grid.dragging)
    }

    @Test
    fun `clipped rows gaps and unoccupied cells never receive clicks`() {
        val grid = PerkGridLayout(480, 270, 13, 1)
        assertEquals(4, grid.columns)
        assertFalse(grid.beginDrag(grid.left.toDouble(), grid.top.toDouble()))
        grid.scroll(-0.5)
        val x = grid.left.toDouble()
        assertEquals(-1, grid.cardAt(x, grid.top - 1.0))
        assertEquals(-1, grid.cardAt(x, grid.bottom.toDouble()))
        assertEquals(-1, grid.cardAt(x + grid.cardWidth, grid.top.toDouble()))
        assertEquals(-1, grid.cardAt(x, grid.cardY(0) + grid.cardHeight.toDouble()))
        grid.scroll(-100.0)
        assertEquals(12, grid.cardAt(x, grid.bottom - 1.0))
        assertEquals(-1, grid.cardAt(grid.cardX(1).toDouble(), grid.bottom - 1.0))
    }

    @Test
    fun `resize keeps the previous first visible option in view and clamps the offset`() {
        val small = PerkGridLayout(320, 240, 13, 2)
        small.scroll(-100.0)
        val anchor = small.firstVisibleIndex
        val wide = PerkGridLayout(640, 360, 13, 1, anchor)
        assertEquals(0, wide.maxScroll)
        assertFalse(wide.scroll(-1.0))
        assertFalse(wide.beginDrag(wide.barX.toDouble(), wide.top.toDouble()))
        assertEquals(anchor, wide.cardAt(wide.cardX(anchor).toDouble(), wide.cardY(anchor).toDouble()))
        assertTrue(wide.columns > small.columns)
    }

    @Test
    fun `long text leaves room for the ellipsis without changing the full text`() {
        val grid = PerkGridLayout(320, 240, 13, 2)
        val font = StringSplitter { code, _ -> if (code < 128) 6f else 9f }
        val text = "选择一个词条类型。之后每选择 3 个该类型词条，下一次普通三选一必定出现一个该类型的紫色或金色词条。".repeat(2)
        val full = font.splitLines(text, grid.textWidth, Style.EMPTY).map { it.string }
        val visible = font.visibleLines(full, grid.textWidth, grid.maxLines)
        assertTrue(visible.size < full.size)
        assertTrue(visible.last().endsWith("…"))
        assertTrue(visible.all { font.stringWidth(it) <= grid.textWidth })
        assertFalse(full.last().endsWith("…"))
        assertEquals(listOf("短描述"), font.visibleLines(listOf("短描述"), grid.textWidth, grid.maxLines))
    }
}
