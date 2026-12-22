package com.randomperks.game

import net.minecraft.world.item.crafting.CraftingInput
import net.minecraft.world.item.crafting.CraftingRecipe
import net.minecraft.world.item.crafting.Ingredient
import net.minecraft.world.item.crafting.Recipe
import net.minecraft.world.item.crafting.ShapedRecipe
import net.minecraft.world.item.crafting.ShapelessRecipe

/** 鼠标与拆解台只解析输出固定的普通配方。保留有序配方的空格，无序配方按行摆放。 */
internal class CraftingPattern(val recipe: CraftingRecipe, val slots: List<Ingredient?>, val width: Int) {
    val result = recipe.assemble(CraftingInput.EMPTY)

    companion object {
        fun of(recipe: Recipe<*>): CraftingPattern? {
            if (recipe.isSpecial) return null
            return when (recipe.javaClass) {
                ShapedRecipe::class.java -> {
                    recipe as ShapedRecipe
                    if (recipe.width !in 1..3 || recipe.height !in 1..3) return null
                    CraftingPattern(recipe, recipe.ingredients.map { it.orElse(null) }, recipe.width)
                }
                ShapelessRecipe::class.java -> {
                    recipe as ShapelessRecipe
                    val inputs = recipe.placementInfo().ingredients()
                    if (inputs.size !in 1..9) return null
                    CraftingPattern(recipe, inputs + List((3 - inputs.size % 3) % 3) { null }, 3)
                }
                else -> null
            }
        }
    }
}
