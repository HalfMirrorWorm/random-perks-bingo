package com.randomperks.game.cursor

import me.jfenn.bingo.common.card.BingoCard
import me.jfenn.bingo.common.card.objective.BingoObjective
import me.jfenn.bingo.common.team.BingoTeam
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import me.jfenn.bingo.api.options.BingoGoal

internal data class CursorBoard @JvmOverloads constructor(
    val goals: Map<Item, Int>, val priority: Map<Item, Int>,
    val alternatives: List<Set<Item>> = emptyList(), val direct: Set<Item> = emptySet(),
) {
    fun needed(item: Item, count: (Item) -> Int): Boolean =
        count(item) < (goals[item] ?: 0) && (item in direct || alternatives.none { group ->
            item in group && group.any { count(it) >= goals.getValue(it) }
        })
}

private fun BingoObjective.ItemEntry.plainItem(): Item? {
    if (!itemComponents.isNullOrEmpty()) return null
    val key = Identifier.tryParse(itemId) ?: return null
    return BuiltInRegistries.ITEM.getOptional(key).orElse(null)?.takeUnless { it === Items.AIR }
}

internal fun cursorBoard(card: BingoCard, team: BingoTeam): CursorBoard {
    val goals = linkedMapOf<Item, Int>()
    val priority = mutableMapOf<Item, Int>()
    val choices = mutableListOf<Set<Item>>()
    val direct = mutableSetOf<Item>()
    val lines = card.lines().map { line ->
        line.map { it.objectiveId }.filter { card.objectives[it]?.hasTeamAchieved(team.key) != true }
    }.toList()
    val completed = lines.count { it.isEmpty() }
    val items = card.countItems(team)
    for (entry in card.entries) {
        val goal = card.objectives[entry.objectiveId] ?: continue
        if (card.options.isHiddenItemsMode && !goal.hasSeen(team.key)) continue
        if (goal.hasTeamAchieved(team.key) || card.options.isLockoutMode && goal.hasAnyAchieved()) continue
        val targets = when (goal) {
            is BingoObjective.ItemEntry -> listOf(goal)
            is BingoObjective.SomeOfEntry -> {
                // 只处理任意一种即可完成的格子。子项取自 Bingo 已解析的目标，不能用展示图标代替。
                if (goal.valueMin != 1 || goal.valueMax < goal.someOfObjectives.size) continue
                val children = goal.someOfObjectives.mapNotNull { card.objectives[it] }
                if (children.any { it.hasTeamAchieved(team.key) }) continue
                children.filterIsInstance<BingoObjective.ItemEntry>()
            }
            else -> continue
        }
        val gained = lines.count { it.isNotEmpty() && it.all { id -> id == goal.id } }
        val wins = when (val rule = card.options.goal) {
            is BingoGoal.Lines -> gained > 0 && completed + gained >= rule.lines
            is BingoGoal.Items -> items + 1 >= rule.items
        }
        val group = linkedSetOf<Item>()
        for (target in targets) {
            val item = target.plainItem() ?: continue
            group.add(item)
            goals[item] = maxOf(goals[item] ?: 0, target.itemCount)
            priority[item] = maxOf(priority[item] ?: 0, if (wins) 2 else if (gained > 0) 1 else 0)
        }
        if (goal is BingoObjective.ItemEntry) direct.addAll(group)
        else if (group.size > 1) choices.add(group)
    }
    // 相同物品另有独立任务时，它仍应在任意一格完成后继续可选。
    return CursorBoard(goals, priority, choices, direct)
}
