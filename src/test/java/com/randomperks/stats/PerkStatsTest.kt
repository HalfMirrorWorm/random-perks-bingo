package com.randomperks.stats

import com.randomperks.game.PerkOfferService
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.PerkRegistry
import com.randomperks.perk.content.SwiftPerks
import com.randomperks.perk.content.TraitPerks
import com.randomperks.state.ChoiceKind
import com.randomperks.state.PlayerPerkState
import com.randomperks.stats.PerkStatsService.StatsData
import com.randomperks.stats.PerkStatsService.StatsFile
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PerkStatsTest {
    private val data = StatsData()
    private val state = PlayerPerkState(UUID.randomUUID())
    private val original = listOf("a", "b", "c")

    private fun enqueue(ids: List<String> = original) {
        state.pendingOrder.add(ChoiceKind.PERK)
        state.pendingOffers.add(ids)
    }

    @Test
    fun `only the final offer counts and reopening does not add samples`() {
        enqueue()
        val final = listOf("gold", "red", "streak")
        state.pendingOffers[0] = final
        assertTrue(data.recordDisplay(state, final))
        assertFalse(data.recordDisplay(state, final))
        assertFalse(data.recordPick(state, "a"))
        assertTrue(data.recordPick(state, "streak"))
        state.consumeOffer()
        assertEquals(final.associateWith { 1 }, data.offered)
        assertEquals(mapOf("streak" to 1), data.picked)
    }

    @Test
    fun `refresh counts its final cards once and mythic replacement only adds the changed slot`() {
        enqueue()
        data.recordDisplay(state, original)
        data.recordDisplay(state, listOf("d", "mythic", "streak"))
        data.recordDisplay(state, listOf("d", "replacement", "streak"))
        assertFalse(data.recordPick(state, "mythic"))
        assertTrue(data.recordPick(state, "replacement"))
        assertEquals(7, data.offered.size)
        assertTrue(data.offered.values.all { it == 1 })
    }

    @Test
    fun `trait choices count only remaining traits and a new choice can show them again`() {
        state.pendingOrder.addAll(listOf(ChoiceKind.TRAIT, ChoiceKind.TRAIT))
        val first = TraitPerks.available(state).map { it.id }
        assertEquals(13, first.size)
        data.recordDisplay(state, first)
        data.recordDisplay(state, first)
        assertTrue(data.recordPick(state, first.first()))
        state.consumeTraitChoice()
        state.ownedPerks.add(TraitPerks.ALL.first())
        val second = TraitPerks.available(state).map { it.id }
        data.recordDisplay(state, second)
        assertEquals(25, data.offered.values.sum())
        assertEquals(1, data.offered[first.first()])
        assertTrue(second.all { data.offered[it] == 2 })
        assertEquals(1, data.picked.values.sum())
    }

    @Test
    fun `transferring the tail preserves the head marker until that head is removed`() {
        enqueue()
        enqueue(listOf("d"))
        enqueue(listOf("e"))
        data.recordDisplay(state, original)
        assertTrue(state.removeLastPerkChoices(2))
        assertFalse(data.recordDisplay(state, original))
        assertTrue(state.removeLastPerkChoices(1))
        enqueue()
        assertTrue(data.recordDisplay(state, original))
        assertEquals(6, data.offered.values.sum())
    }

    @Test
    fun `restart preserves the display marker while rewind allows a new decision`() {
        enqueue()
        data.recordDisplay(state, original)
        val saved = Json.encodeToString(StatsFile.serializer(), StatsFile(data))
        val restarted = PerkStatsService.decode(saved).current
        val restored = PlayerPerkState(state.uuid)
        restored.pendingOrder.add(ChoiceKind.PERK)
        restored.pendingOffers.add(original)
        restored.memory.putAll(state.memory)
        assertFalse(restarted.recordDisplay(restored, original))
        assertTrue(restarted.recordPick(restored, "a"))
        restored.consumeOffer()

        restored.pendingOrder.add(ChoiceKind.PERK)
        restored.pendingOffers.add(original)
        restored.memory.putAll(state.memory)
        restored.clearDisplay()
        assertTrue(restarted.recordDisplay(restored, original))
        assertTrue(restarted.recordPick(restored, "a"))
        assertEquals(2, restarted.offered["a"])
        assertEquals(2, restarted.picked["a"])
    }

    @Test
    fun `a new statistics period or a direct pick cannot create unmatched picks`() {
        enqueue()
        assertFalse(data.recordPick(state, "a"))
        data.recordDisplay(state, original)
        val reset = StatsData(since = "new-period")
        assertFalse(reset.recordPick(state, "a"))
        assertTrue(reset.recordDisplay(state, original))
        assertTrue(reset.recordPick(state, "a"))
        state.consumeOffer()
        assertFalse(reset.recordPick(state, "a"))
        assertEquals(1, reset.picked["a"])
    }

    @Test
    fun `legacy counts survive migration without inventing missing trait impressions`() {
        val migrated = PerkStatsService.decode(
            """{"since":"old","offered":{"a":100},"picked":{"a":25,"trait_02":8}}""",
        )
        assertTrue(migrated.current.offered.isEmpty())
        assertTrue(migrated.current.picked.isEmpty())
        state.pendingOrder.add(ChoiceKind.TRAIT)
        migrated.current.recordDisplay(state, listOf("trait_02"))
        migrated.current.recordPick(state, "trait_02")
        val reloaded = PerkStatsService.decode(Json.encodeToString(StatsFile.serializer(), migrated))
        val legacy = assertNotNull(reloaded.legacy)
        assertEquals("old", legacy.since)
        assertEquals(mapOf("a" to 100), legacy.offered)
        assertEquals(mapOf("a" to 25, "trait_02" to 8), legacy.picked)
        assertEquals(mapOf("trait_02" to 1), reloaded.current.offered)
        assertEquals(mapOf("trait_02" to 1), reloaded.current.picked)
    }

    @Test
    fun `summary counts agree with normal and trait entries`() {
        val perk = SwiftPerks.Speed
        val trait = TraitPerks.ArchetypeBias
        PerkRegistry.register(perk)
        PerkRegistry.register(trait)
        state.pendingOrder.add(ChoiceKind.TRAIT)
        enqueue(listOf(perk.id))
        PerkStatsService.recordDisplay(state, listOf(trait.id))
        PerkStatsService.recordPicked(state, trait.id)
        state.consumeTraitChoice()
        PerkStatsService.recordDisplay(state, listOf(perk.id))
        assertTrue(PerkOfferService.claimOffer(state, perk))

        val entries = PerkStatsService.entries()
        assertEquals(2, PerkStatsService.totalPicked())
        assertEquals(PerkStatsService.totalPicked(), entries.sumOf { it.picked })
        assertEquals(PerkStatsService.totalOffered(), entries.sumOf { it.offered })
        val groups = PerkStatsService.raritySummaries().associateBy { it.rarity }
        assertEquals(1, groups.getValue(PerkRarity.TRAIT).picked)
        assertEquals(1, groups.getValue(PerkRarity.BLUE).picked)
    }
}
