package com.randomperks.game.cursor

import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStackTemplate
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.CraftingBookCategory
import net.minecraft.world.item.crafting.CraftingRecipe
import net.minecraft.world.item.crafting.Ingredient
import net.minecraft.world.item.crafting.Recipe
import net.minecraft.world.item.crafting.ShapelessRecipe
import net.minecraft.world.level.block.WeatheringCopper

/** 只供鼠标内部排程。沿原版未涂蜡铜制品的单向氧化表，每次只变一件、一级。
 * 复用配方的预留和结算检查，不写入 RecipeManager，也不在世界里放置或拆除铜制品。
 */
internal object CursorCopper {
    const val STAGE_TICKS = 20 * 20

    val steps by lazy {
        WeatheringCopper.NEXT_BY_BLOCK.get().entries.mapNotNull { (before, after) ->
            val input = before.asItem()
            val output = after.asItem()
            if (input === Items.AIR || output === Items.AIR || input === output) return@mapNotNull null
            val slots = listOf(Ingredient.of(input))
            val conversion = ShapelessRecipe(Recipe.CommonInfo(false),
                CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""), ItemStackTemplate(output), slots)
            CursorRecipes.Formula(conversion, output, slots, 1, oxidation = true)
        }
    }

    val outputs by lazy { steps.mapTo(hashSetOf()) { it.output } }
}
