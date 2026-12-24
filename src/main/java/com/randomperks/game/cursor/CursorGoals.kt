package com.randomperks.game.cursor

import me.jfenn.bingo.common.card.BingoCard
import me.jfenn.bingo.common.card.objective.BingoObjective
import me.jfenn.bingo.common.team.BingoTeam
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import me.jfenn.bingo.api.options.BingoGoal

internal data class CursorBoard(val goals: Map<Item, Int>, val priority: Map<Item, Int>)

internal fun cursorBoard(card: BingoCard, team: BingoTeam): CursorBoard {
    val goals = linkedMapOf<Item, Int>()
    val priority = mutableMapOf<Item, Int>()
    val lines = card.lines().map { line ->
        line.map { it.objectiveId }.filter { card.objectives[it]?.hasTeamAchieved(team.key) != true }
    }.toList()
    val completed = lines.count { it.isEmpty() }
    val items = card.countItems(team)
    for (entry in card.entries) {
        val goal = card.objectives[entry.objectiveId] as? BingoObjective.ItemEntry ?: continue
        if (card.options.isHiddenItemsMode && !goal.hasSeen(team.key) || !goal.itemComponents.isNullOrEmpty()) continue
        val key = Identifier.tryParse(goal.itemId) ?: continue
        val item = BuiltInRegistries.ITEM.getOptional(key).orElse(null) ?: continue
        if (item === Items.AIR) continue
        if (goal.hasTeamAchieved(team.key) || card.options.isLockoutMode && goal.hasAnyAchieved()) continue
        val gained = lines.count { it.isNotEmpty() && it.all { id -> id == goal.id } }
        val wins = when (val rule = card.options.goal) {
            is BingoGoal.Lines -> gained > 0 && completed + gained >= rule.lines
            is BingoGoal.Items -> items + 1 >= rule.items
        }
        goals[item] = maxOf(goals[item] ?: 0, goal.itemCount)
        priority[item] = maxOf(priority[item] ?: 0, if (wins) 2 else if (gained > 0) 1 else 0)
    }
    return CursorBoard(goals, priority)
}
