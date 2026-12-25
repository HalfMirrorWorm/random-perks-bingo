package com.randomperks.game

import com.google.gson.JsonParser
import net.minecraft.network.chat.Component
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PerkControlsTest {
    @Test
    fun `only awake active players outside stun and soul can control actions`() {
        assertNull(PerkControls.blocked(true, false, false, false))
        assertEquals("inactive", PerkControls.blocked(false, false, false, false))
        assertEquals("inactive", PerkControls.blocked(true, true, true, true))
        assertEquals("stunned", PerkControls.blocked(true, false, true, true))
        assertEquals("soul", PerkControls.blocked(true, false, false, true))
    }

    @Test
    fun `waiting chunks cannot delay the next ice or barrier expiry`() {
        assertEquals(105L, TemporaryTerrain.nextCheck(listOf(1010L, -105L, 98L), 100L))
        assertEquals(107L, TemporaryTerrain.nextCheck(listOf(-110L, 107L, -100L), 100L))
        assertEquals(120L, TemporaryTerrain.nextCheck(listOf(-99L, 100L), 100L))
        assertEquals(Long.MAX_VALUE, TemporaryTerrain.nextCheck(emptyList(), 100L))
    }

    @Test
    fun `steps count only carried barriers and round the earliest return up`() {
        assertEquals(Component.translatable("random-perks-bingo.status.steps_left", 16),
            PerkStatus.steps(16, emptyList(), 100))
        assertEquals(Component.translatable("random-perks-bingo.status.steps_due", 11, 2, "0:02"),
            PerkStatus.steps(11, listOf(300L, 121L), 100))
    }

    @Test
    fun `perk names descriptions and status arguments match across locales`() {
        fun labels(locale: String) = checkNotNull(javaClass.getResourceAsStream(
            "/assets/random-perks-bingo/lang/$locale.json"
        )).bufferedReader().use { reader ->
            JsonParser.parseReader(reader).asJsonObject.entrySet()
                .filter { it.key.startsWith("random-perks-bingo.perk.") || it.key.startsWith("random-perks-bingo.status.") }
                .associate { it.key to it.value.asString }
        }
        val zh = labels("zh_cn")
        val en = labels("en_us")
        assertEquals(zh.keys, en.keys)
        val names = zh.keys.filter { it.endsWith(".name") }.map { it.removeSuffix(".name") }.toSet()
        assertTrue(names.isNotEmpty())
        assertEquals(names, zh.keys.filter { it.endsWith(".desc") }.map { it.removeSuffix(".desc") }.toSet())
        val placeholder = Regex("""%(?:[0-9]+\$)?s""")
        for ((key, value) in zh) {
            val translation = en.getValue(key)
            assertTrue(value.isNotBlank() && translation.isNotBlank(), key)
            assertEquals(placeholder.findAll(value).count(), placeholder.findAll(translation).count(), key)
        }
    }
}
