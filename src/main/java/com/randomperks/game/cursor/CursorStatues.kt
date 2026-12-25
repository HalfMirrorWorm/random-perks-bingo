package com.randomperks.game.cursor

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.WeatheringCopper

/** 雕像在原版掉落时会带姿势。只允许这一种附加数据，仍保护命名、涂蜡和其他自定义物品。 */
internal object CursorStatues {
    val stages by lazy {
        val statues = Items.COPPER_GOLEM_STATUE.weathering()
        listOf(statues.unaffected(), statues.exposed(), statues.weathered(), statues.oxidized())
    }

    fun poseOnly(stack: ItemStack): Boolean {
        if (stack.item !in stages || stack.componentsPatch.size() != 1) return false
        val state = stack.get(DataComponents.BLOCK_STATE) ?: return false
        return state.properties().keys == setOf("copper_golem_pose")
    }

    fun next(input: Item, goal: Item): Item? {
        if (goal !in stages || stages.indexOf(input) <= stages.indexOf(goal)) return null
        return WeatheringCopper.getPrevious(Block.byItem(input)).orElse(null)?.asItem()
    }

    fun prepare(inventory: List<ItemStack>, reserve: Map<Item, Int>, input: Item, goal: Item): List<ItemStack>? {
        val output = next(input, goal) ?: return null
        val available = CursorRecipes.available(inventory, reserve, allowPose = true)
        val index = inventory.indices.firstOrNull { available[it] > 0 && inventory[it].item === input } ?: return null
        val stacks = inventory.map { it.copy() }.toMutableList()
        val converted = stacks[index].split(1).transmuteCopy(output)
        return stacks.takeIf { CursorRecipes.insert(it, converted) }
    }
}
