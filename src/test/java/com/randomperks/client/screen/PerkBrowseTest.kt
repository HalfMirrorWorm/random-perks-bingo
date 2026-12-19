package com.randomperks.client.screen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerkBrowseTest {
    @Test
    fun `short screens reclaim space for description lines without overlapping the battery`() {
        val split = net.minecraft.client.StringSplitter { _, _ -> 6f }
        val card = PerkChoiceLayout.Card("Example", "A".repeat(160), true)
        val layout = PerkChoiceLayout(320, 240, true, List(3) { card }, split)
        assertTrue(layout.lines.first().size >= 7)
        assertTrue(layout.iconTop + layout.iconSize < layout.nameY - layout.cardY)
        assertTrue(layout.batteryY + 8 < layout.descriptionY(true))
        assertTrue(layout.needsTooltip(0))
    }

    @Test
    fun `catalog adapts to localized names and narrow viewports`() {
        assertEquals(2, catalogColumns(280, 123))
        assertEquals(2, catalogColumns(440, 123))
        assertEquals(3, catalogColumns(480, 123))
        assertEquals(3, catalogColumns(440, 57))
        assertEquals(1, catalogColumns(140, 123))
    }

    @Test
    fun `search matches names descriptions and ids without case sensitivity`() {
        fun find(query: String) = CatalogEntry("顺风而行", "移动速度 +18%", "swift_tailwind").matches(query)
        for (query in listOf("", " 风而 ", "速度", "18%", "TAILWIND")) assertTrue(find(query))
        assertFalse(find("矿石"))
    }

    @Test
    fun `mouse coordinates skip gaps and incomplete rows`() {
        fun hit(x: Double, y: Double) = slotAt(x, y, 60, 70, 9, 20, 13, 2)
        assertEquals(0, hit(60.0, 70.0))
        assertEquals(-1, hit(59.9, 70.0))
        assertEquals(-1, hit(78.0, 70.0))
        assertEquals(-1, hit(60.0, 88.0))
        assertEquals(12, hit(120.0, 90.0))
        assertEquals(-1, hit(140.0, 90.0))
        assertEquals(-1, hit(240.0, 70.0))
    }

    @Test fun `catalog supports pinyin initials and contextual readings`() {
        for ((name, query) in listOf("连锁挖矿" to "LSWK", "顺风而行" to "shunfengerxing",
            "细嚼慢咽" to "xijiaomanyan", "大狗嚼" to "dagoujiao", "手长" to "sc", "弹簧腿" to "tht", "末影补给" to "mybj")) {
            assertTrue(CatalogEntry(name, "", "").matches(query), name)
        }
    }

    @Test fun `catalog distinguishes ownership activation and cleansing`() {
        assertTrue(CatalogFilter.OWNED.accepts("swift_speed", true, false))
        assertFalse(CatalogFilter.MISSING.accepts("swift_speed", true, false))
        assertTrue(CatalogFilter.ACTIVE.accepts("summon_resonance", false, false))
        assertTrue(CatalogFilter.ACTIVE.accepts("summon_swap", true, true))
        assertFalse(CatalogFilter.ACTIVE.accepts("swift_speed", true, false))
        assertTrue(CatalogFilter.CLEANSE.accepts("artisan_nya_axe", false, false))
        assertFalse(CatalogFilter.CLEANSE.accepts("swift_speed", true, false))
    }

    @Test fun `crowded tabs stay on one row and every player is reachable`() {
        for (width in listOf(260, 420, 460)) for (n in listOf(1, 2, 20, 80)) {
            val sizes = List(n) { if (it % 7 == 0) 500 else 99 }
            val seen = mutableListOf<Int>()
            var index = 0
            while (true) {
                val page = TabPage.fit(sizes, width, 4, index)
                assertTrue(index in page.items)
                val available = width - 2 * page.inset
                assertTrue(page.items.sumOf { minOf(sizes[it], available) } + (page.items.count() - 1) * 4 <= available)
                seen.addAll(page.items)
                val next = page.next ?: break
                assertTrue(next > index)
                assertEquals(index, TabPage.fit(sizes, width, 4, next).previous)
                index = next
            }
            assertEquals(sizes.indices.toList(), seen)
        }
    }

    @Test fun `small wheel movements accumulate and reverse cleanly`() {
        val wheel = WheelSteps()
        assertEquals(1, List(4) { wheel.take(0.25) }.sum())
        assertEquals(0, wheel.take(0.75))
        assertEquals(-1, wheel.take(-1.0))
    }
}
