package com.randomperks.game.cursor

import me.jfenn.bingo.common.card.BingoCard
import me.jfenn.bingo.common.card.objective.BingoObjective
import me.jfenn.bingo.common.team.BingoTeam
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import me.jfenn.bingo.api.options.BingoGoal
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EntityType

internal data class CursorBoard @JvmOverloads constructor(
    val goals: Map<Item, Int>, val priority: Map<Item, Int>,
    val alternatives: List<Set<Item>> = emptyList(), val direct: Set<Item> = emptySet(),
    val hunts: Map<EntityType<*>, Int> = emptyMap(), val killHostile: Boolean = false,
    val plantSeed: Boolean = false, val seedSupplies: Set<Item> = emptySet(),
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

internal fun cursorBoard(card: BingoCard, team: BingoTeam, player: ServerPlayer? = null): CursorBoard {
    val hunts = mutableMapOf<EntityType<*>, Int>()
    var killHostile = false
    var plantSeed = false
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
        val gained = lines.count { it.isNotEmpty() && it.all { id -> id == goal.id } }
        val wins = when (val rule = card.options.goal) {
            is BingoGoal.Lines -> gained > 0 && completed + gained >= rule.lines
            is BingoGoal.Items -> items + 1 >= rule.items
        }
        val weight = if (wins) 2 else if (gained > 0) 1 else 0
        fun register(targets: List<Pair<Item, Int>>, any: Boolean) {
            val group = linkedSetOf<Item>()
            for ((item, quantity) in targets) {
                group.add(item)
                goals[item] = maxOf(goals[item] ?: 0, quantity)
                priority[item] = maxOf(priority[item] ?: 0, weight)
            }
            if (!any || group.size == 1) direct.addAll(group)
            else if (group.isNotEmpty()) choices.add(group)
        }
        when (goal) {
            is BingoObjective.ItemEntry -> goal.plainItem()?.let { register(listOf(it to goal.itemCount), false) }
            is BingoObjective.SomeOfEntry -> {
                val children = goal.someOfObjectives.mapNotNull { card.objectives[it] }
                if (children.isEmpty() || goal.valueMax < children.size) continue
                val required = goal.valueMin.coerceAtMost(children.size)
                if (required != 1 && required != children.size) continue
                if (required == 1 && children.any { it.hasTeamAchieved(team.key) }) continue
                // 全套目标要求同一玩家持有全部子项，不能用队友已经取得的子项抵扣。
                val members = children.filterIsInstance<BingoObjective.ItemEntry>().mapNotNull { child ->
                    val item = child.plainItem() ?: return@mapNotNull null
                    // Bingo 也检查副手和穿戴栏。已穿在本人身上的套装部件不需要再做一件。
                    if (required > 1 && player != null && player.uuid in child.playersHolding &&
                        player.inventory.nonEquipmentItems.none { it.item === item }) return@mapNotNull null
                    item to child.itemCount
                }
                register(members, required == 1)
            }
            is BingoObjective.StatsEntry -> {
                if (goal.data.statType != "minecraft:killed" || goal.valueMin <= 0) continue
                val name = goal.data.statName?.let(Identifier::tryParse) ?: continue
                val type = BuiltInRegistries.ENTITY_TYPE.getOptional(name).orElse(null) ?: continue
                hunts[type] = maxOf(hunts[type] ?: 0, weight)
            }
            is BingoObjective.AdvancementEntry -> {
                if (goal.advancementId == "minecraft:adventure/kill_a_mob") killHostile = true
                if (goal.advancementId == "minecraft:husbandry/plant_seed") plantSeed = true
                val key = Identifier.tryParse(goal.advancementId) ?: continue
                val advancement = player?.level()?.getServer()?.advancements?.get(key)?.value() ?: continue
                for (group in CursorAdvancements.targets(advancement)) register(group.map { it to 1 }, true)
            }
            else -> continue
        }
    }
    return CursorBoard(goals, priority, choices, direct, hunts, killHostile, plantSeed)
}
