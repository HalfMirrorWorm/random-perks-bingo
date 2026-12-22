package com.randomperks.game.cursor

import me.jfenn.bingo.common.card.BingoCard
import me.jfenn.bingo.common.card.objective.BingoObjective
import me.jfenn.bingo.common.team.BingoTeam
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items

/** 只读本队当前棋盘格，不把卡池、隐藏依赖或带特殊组件的物品当作普通物品。 */
internal fun cursorGoals(card: BingoCard, team: BingoTeam): Map<Item, Int> = buildMap {
    for (entry in card.entries) {
        val goal = card.objectives[entry.objectiveId] as? BingoObjective.ItemEntry ?: continue
        if (goal.hasTeamAchieved(team.key) || card.options.isLockoutMode && goal.hasAnyAchieved() ||
            card.options.isHiddenItemsMode && !goal.hasSeen(team.key) || !goal.itemComponents.isNullOrEmpty()) continue
        val key = Identifier.tryParse(goal.itemId) ?: continue
        val item = BuiltInRegistries.ITEM.getOptional(key).orElse(null) ?: continue
        if (item != Items.AIR) put(item, maxOf(get(item) ?: 0, goal.itemCount))
    }
}
