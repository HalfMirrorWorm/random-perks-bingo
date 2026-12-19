package com.randomperks.hook

import me.jfenn.bingo.api.options.BingoGoal
import me.jfenn.bingo.api.state.GameState
import me.jfenn.bingo.common.card.BingoCard
import me.jfenn.bingo.common.card.BingoCardEntry
import me.jfenn.bingo.common.card.data.ObjectiveData
import me.jfenn.bingo.common.card.objective.BingoObjective
import me.jfenn.bingo.common.options.BingoCardOptions
import me.jfenn.bingo.common.options.BingoOptions
import me.jfenn.bingo.common.state.BingoState
import me.jfenn.bingo.common.team.BingoTeam
import me.jfenn.bingo.common.team.TeamCompletedCard
import me.jfenn.bingo.common.team.TeamState
import me.jfenn.bingo.impl.TextFactoryImpl
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LineRewardTest {
    private val bingo = BingoState(options = BingoOptions(), state = GameState.PLAYING)

    private fun addTeam(id: String, completedRows: Int): BingoTeam {
        val entries = List(25) { BingoCardEntry("tile_$it", null, null) }
        val card = BingoCard(
            entries = entries,
            objectives = entries.associate { entry ->
                val item = ObjectiveData.Item("minecraft:stone")
                entry.objectiveId to BingoObjective.ItemEntry(entry.objectiveId, item)
            },
            options = BingoCardOptions(),
        )
        val team = BingoTeam(id, TextFactoryImpl().literal(id), state = TeamState.Playing(card.id))
        for (entry in entries.take(completedRows * 5)) {
            card.objectives.getValue(entry.objectiveId).teamsAchieved[team.key] = Instant.EPOCH
        }
        bingo.cards.add(card)
        bingo.teams[team.key] = team
        return team
    }

    @AfterTest
    fun reset() = RandomPerksHooks.resetLineCounts()

    @Test
    fun `capturing the corner completes a row and diagonal under either victory goal`() {
        for (goal in listOf(BingoGoal.Items(20), BingoGoal.Lines(3))) {
            val team = addTeam(goal.javaClass.simpleName, 0)
            val card = bingo.cards.last()
            card.options.goal = goal
            for (index in listOf(1, 2, 3, 4, 6, 12, 18, 24)) {
                card.objectives.getValue("tile_$index").teamsAchieved[team.key] = Instant.EPOCH
            }
            assertEquals(0, card.countLines(team))
            val corner = card.objectives.getValue("tile_0")
            corner.teamsAchieved[team.key] = Instant.EPOCH
            BingoHook.onItemCaptured(null, team, corner, card)

            assertEquals(2, card.countLines(team))
            // 拿格钩子已结算两条线，相同分数不再发奖，下一条只加一次。
            assertEquals(0, RandomPerksHooks.recordLineCount(team.id, 2))
            assertEquals(1, RandomPerksHooks.recordLineCount(team.id, 3))
        }
    }

    @Test
    fun `item goal losing one of two rows preserves the other line baseline`() {
        val team = addTeam("red", 2)
        val card = bingo.cards.single()
        card.options.goal = BingoGoal.Items(20)
        RandomPerksHooks.updateLineBaseline(team.id, 2)
        val tile = card.objectives.getValue("tile_0")
        tile.teamsAchieved.remove(team.key)
        BingoHook.onItemLost(team, card)

        tile.teamsAchieved[team.key] = Instant.EPOCH
        assertEquals(1, RandomPerksHooks.recordLineCount(team.id, card.countLines(team)))
    }

    @Test
    fun `restoring an item goal counts completed rows even when the score reports zero lines`() {
        val team = addTeam("red", 2)
        val card = bingo.cards.single()
        card.options.goal = BingoGoal.Items(20)
        assertEquals(0, card.getTeamScore(team).lines)
        BingoCardAccess.restoreLineBaselines(bingo)

        assertEquals(0, RandomPerksHooks.recordLineCount(team.id, 2))
        assertEquals(2, RandomPerksHooks.recordLineCount(team.id, 4))
    }

    @Test
    fun `restart restores each team's own card without paying for old lines`() {
        addTeam("red", 2)
        addTeam("blue", 1)
        BingoCardAccess.restoreLineBaselines(bingo)

        assertEquals(0, RandomPerksHooks.recordLineCount("red", 2))
        assertEquals(0, RandomPerksHooks.recordLineCount("blue", 1))
        assertEquals(1, RandomPerksHooks.recordLineCount("red", 3))
    }

    @Test
    fun `reloading replaces later scores and grants only newly completed lines`() {
        addTeam("red", 2)
        RandomPerksHooks.updateLineBaseline("red", 4)
        BingoCardAccess.restoreLineBaselines(bingo)

        assertEquals(2, RandomPerksHooks.recordLineCount("red", 4))
        assertEquals(0, RandomPerksHooks.recordLineCount("red", 4))
    }

    @Test
    fun `postgame restart and continuing on the same card keep the earned lines`() {
        val team = addTeam("red", 2)
        val card = bingo.cards.single()
        team.completedCards.add(TeamCompletedCard(card, Instant.EPOCH, true, null, card.getTeamScore(team)))
        team.state = TeamState.Finished(Instant.EPOCH)
        bingo.state = GameState.POSTGAME
        BingoCardAccess.restoreLineBaselines(bingo)
        assertEquals(0, RandomPerksHooks.recordLineCount("red", 2))

        team.state = TeamState.Playing(team.completedCards.removeLast().card.id)
        bingo.state = GameState.PLAYING
        BingoCardAccess.restoreLineBaselines(bingo)
        assertEquals(1, RandomPerksHooks.recordLineCount("red", 3))
    }

    @Test
    fun `losing a line and starting a new round reset the appropriate baseline`() {
        addTeam("red", 2)
        BingoCardAccess.restoreLineBaselines(bingo)
        RandomPerksHooks.updateLineBaseline("red", 1)
        assertEquals(1, RandomPerksHooks.recordLineCount("red", 2))

        RandomPerksHooks.resetLineCounts()
        assertEquals(1, RandomPerksHooks.recordLineCount("red", 1))
    }
}
