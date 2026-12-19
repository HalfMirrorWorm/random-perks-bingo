package com.randomperks.client.screen

import com.randomperks.client.screen.PerkChoiceLayout.Card
import net.minecraft.client.StringSplitter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerkChoiceLayoutTest {
    // 使用原版换行器和固定字宽，测试不需要启动游戏或载入资源包。
    private val splitter = StringSplitter { codePoint, _ -> if (codePoint < 128) 6f else 9f }
    private val short = Card("轻装疾行", "移动速度 +8%。", false)
    private val long = Card("超长测试", "需要换行的描述".repeat(13), false)

    @Test
    fun `short choices keep the original dimensions and gaps`() {
        val layout = PerkChoiceLayout(480, 270, false, List(3) { short }, splitter)
        assertEquals(130, layout.cardWidth)
        assertEquals(190, layout.cardHeight)
        assertEquals(144, layout.cardX(1) - layout.cardX(0))
        assertEquals(0, layout.headerShift)
        assertFalse(layout.needsTooltip(0))
        assertFalse(layout.overRefresh(240.0, layout.refreshY.toDouble()))
    }

    @Test
    fun `eight lines fit at 480 by 270 alongside a refresh button and a battery`() {
        val cards = listOf(short, long, long.copy(battery = true))
        val layout = PerkChoiceLayout(480, 270, true, cards, splitter)
        assertTrue(layout.cardHeight > 190)
        assertEquals(8, layout.lines[1].size)
        assertEquals(7, layout.descriptionY(true) - layout.descriptionY(false))
        for (index in cards.indices) {
            assertFalse(layout.needsTooltip(index))
            assertEquals(cards[index].description, layout.lines[index].joinToString(""))
        }
        assertFits(layout, 480, 270, true)
    }

    @Test
    fun `only clipped cards need a tooltip and resizing restores the full text`() {
        val veryLong = Card("Long Sample", "description ".repeat(22).trim(), true)
        val longName = short.copy(name = "An unusually long name")
        val cards = listOf(short, veryLong, longName)
        val narrow = PerkChoiceLayout(320, 240, true, cards, splitter)
        assertFalse(narrow.needsTooltip(0))
        assertTrue(narrow.needsTooltip(1))
        assertTrue(narrow.lines[1].last().endsWith("…"))
        assertTrue(narrow.needsTooltip(2))
        assertTrue(narrow.names[2].endsWith("…"))
        assertFits(narrow, 320, 240, true)

        val tall = PerkChoiceLayout(640, 480, true, cards, splitter)
        assertFalse(tall.needsTooltip(1))
        assertFalse(tall.needsTooltip(2))
        assertEquals(longName.name, tall.names[2])
        assertEquals(veryLong.description, tall.lines[1].joinToString(" "))
        assertFits(tall, 640, 480, true)
    }

    @Test
    fun `cards stay centered clickable and separate from refresh across window sizes`() {
        for (width in listOf(320, 360, 400, 417, 418, 432, 480, 640)) {
            for (height in listOf(240, 270, 360)) {
                for (count in 1..3) {
                    for (refresh in listOf(true, false)) {
                        val cards = List(count) { long.copy(battery = it == 1) }
                        val layout = PerkChoiceLayout(width, height, refresh, cards, splitter)
                        assertFits(layout, width, height, refresh)
                    }
                }
            }
        }
    }

    private fun assertFits(layout: PerkChoiceLayout, width: Int, height: Int, refresh: Boolean) {
        val left = layout.cardX(0)
        val right = layout.cardX(layout.cards.lastIndex) + layout.cardWidth
        val bottom = layout.cardY + layout.cardHeight
        assertTrue(left >= 0 && right <= width && width - right - left in 0..1)
        assertTrue(layout.cardY >= 30 && bottom <= height)
        assertTrue(layout.iconTop >= 9 && layout.iconSize >= 16)
        for ((index, card) in layout.cards.withIndex()) {
            val x = layout.cardX(index).toDouble()
            val y = layout.cardY.toDouble()
            assertEquals(index, layout.cardAt(x, y))
            assertEquals(index, layout.cardAt(x + layout.cardWidth - 0.5, bottom - 0.5))
            assertEquals(-1, layout.cardAt(x + layout.cardWidth, y))
            assertEquals(-1, layout.cardAt(x, bottom.toDouble()))
            assertTrue(layout.descriptionY(card.battery) + layout.lines[index].size * 10 <= bottom - 6)
            assertTrue(layout.lines[index].all { splitter.stringWidth(it) <= layout.textWidth })
            assertTrue(splitter.stringWidth(layout.names[index]) <= layout.cardWidth - 12)
        }
        if (refresh) {
            assertTrue(layout.refreshY > bottom && layout.refreshY + layout.refreshHeight <= height)
            val center = width / 2.0
            assertTrue(layout.overRefresh(center, layout.refreshY.toDouble()))
            assertEquals(-1, layout.cardAt(center, layout.refreshY.toDouble()))
        }
    }
}
