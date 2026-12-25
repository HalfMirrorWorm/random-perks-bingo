package com.randomperks.game.cursor

import com.randomperks.game.CraftingPattern
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.tags.ItemTags
import net.minecraft.world.item.crafting.*

/** 只索引输出固定的原版配方。每次资源重载都按新的 RecipeManager 重建。 */
internal class CursorRecipes(recipes: Sequence<Recipe<*>>) {
    class Formula(
        val recipe: Recipe<*>,
        val output: Item,
        val slots: List<Ingredient?>,
        val width: Int,
        val oxidation: Boolean = false,
    ) {
        val outputCount = when (recipe) {
            is SmeltingRecipe -> recipe.assemble(SingleRecipeInput(ItemStack.EMPTY)).count
            is StonecutterRecipe -> recipe.assemble(SingleRecipeInput(ItemStack.EMPTY)).count
            is TransmuteRecipe -> 1
            is CraftingRecipe -> recipe.assemble(CraftingInput.EMPTY).count
            else -> 1
        }.coerceAtLeast(1)
        val cooking = recipe is SmeltingRecipe
        val duration = if (oxidation) CursorCopper.STAGE_TICKS
            else (recipe as? SmeltingRecipe)?.cookingTime()?.coerceAtLeast(1) ?: 20
        @Suppress("DEPRECATION") // 只用于列举候选，结算仍用 Ingredient.test 和 Recipe.matches。
        val choices = slots.map { ingredient ->
            ingredient?.items()?.map { it.value() }?.toList().orEmpty()
        }

        val order = slots.indices.sortedBy { choices[it].size }

        /** 同一格材料可重复使用至其堆叠数量。未匹配的格子供上游查找原料。 */
        fun match(inventory: List<ItemStack>, heat: Int, available: IntArray, chosen: List<Item?>): Match {
            val left = available.copyOf()
            val used = IntArray(slots.size) { -1 }
            val missing = mutableListOf<List<Item>>()
            // 先占用候选最少的格子，避免宽泛的标签抢走唯一材料。
            for (slot in order) {
                val ingredient = slots[slot] ?: continue
                val i = inventory.indices.firstOrNull { left[it] > 0 && ingredient.test(inventory[it]) &&
                    (chosen.isEmpty() || inventory[it].item === chosen[slot]) }
                if (i == null) missing.add(choices[slot]) else {
                    used[slot] = i
                    left[i]--
                }
            }
            var fuel = -1
            if (cooking && heat < duration) {
                fuel = inventory.indices.firstOrNull { left[it] > 0 && inventory[it].item in FUELS } ?: -1
                if (fuel == -1) missing.add(FUELS) else left[fuel]--
            }
            return Match(used, fuel, missing)
        }

        /** 结算时重读背包。所有输入、容器余物和产出都在副本上试放成功后才提交。 */
        fun prepare(inventory: List<ItemStack>, heat: Int, reserve: Map<Item, Int>, level: ServerLevel?, chosen: List<Item?> = emptyList()): Change? {
            val match = match(inventory, heat, available(inventory, reserve, allowPose = oxidation), chosen)
            if (match.missing.isNotEmpty()) return null
            val next = inventory.map { it.copy() }.toMutableList()
            val inputs = match.used.map { if (it < 0) ItemStack.EMPTY else next[it].split(1) }
            var remainingHeat = heat
            val result = when (recipe) {
                is SmeltingRecipe -> {
                    val grid = SingleRecipeInput(inputs.single())
                    if (level != null && !recipe.matches(grid, level)) return null
                    if (match.fuel >= 0) {
                        next[match.fuel].shrink(1)
                        remainingHeat += COAL_TICKS
                    }
                    if (remainingHeat < duration) return null
                    remainingHeat -= duration
                    recipe.assemble(grid)
                }
                is StonecutterRecipe -> {
                    val grid = SingleRecipeInput(inputs.single())
                    if (level != null && !recipe.matches(grid, level)) return null
                    recipe.assemble(grid)
                }
                is CraftingRecipe -> {
                    val grid = CraftingInput.of(width, inputs.size / width, inputs)
                    if (level != null && !recipe.matches(grid, level)) return null
                    val crafted = if (oxidation && CursorStatues.poseOnly(inputs.single()))
                        inputs.single().transmuteCopy(output) else recipe.assemble(grid)
                    for (stack in recipe.getRemainingItems(grid)) if (!insert(next, stack.copy())) return null
                    crafted
                }
                else -> return null
            }
            if (result.isEmpty || result.item !== output || !insert(next, result)) return null
            return Change(next, remainingHeat)
        }
    }

    data class Match(val used: IntArray, val fuel: Int, val missing: List<List<Item>>)
    data class Change(val stacks: List<ItemStack>, val heat: Int)

    // 只拿全新的无色空袋染色。不能让不同颜色的袋子互相转换，也不能动有内容的袋子。
    @Suppress("DEPRECATION")
    private fun dyeBundle(recipe: TransmuteRecipe): Formula? {
        val parts = recipe.placementInfo().ingredients()
        val blank = ItemStack(Items.BUNDLE)
        if (parts.size != 2 || !parts[0].test(blank)) return null
        val dye = parts[1].items().map { it.value() }.toList().singleOrNull() ?: return null
        val sample = CraftingInput.of(2, 1, listOf(blank, ItemStack(dye)))
        val result = recipe.assemble(sample)
        if (!result.`is`(ItemTags.BUNDLES) || result.`is`(Items.BUNDLE) || result.count != 1) return null
        return Formula(recipe, result.item, listOf(Ingredient.of(Items.BUNDLE), parts[1]), 2)
    }

    private val standard = recipes.mapNotNull { recipe ->
        if (recipe is StonecutterRecipe && !recipe.isSpecial) {
            Formula(recipe, recipe.assemble(SingleRecipeInput(ItemStack.EMPTY)).item, listOf(recipe.input()), 1)
        } else if (recipe is TransmuteRecipe && !recipe.isSpecial) {
            dyeBundle(recipe)
        } else if (recipe is SmeltingRecipe && !recipe.isSpecial) {
            val output = recipe.assemble(SingleRecipeInput(ItemStack.EMPTY)).item
            // 不为一粒金属熔掉或专门制造装备。锭拆粒的合成路径正常保留。
            if (output === Items.IRON_NUGGET || output === Items.GOLD_NUGGET || output === Items.COPPER_NUGGET)
                return@mapNotNull null
            Formula(recipe, output, listOf(recipe.input()), 1)
        } else {
            val pattern = CraftingPattern.of(recipe) ?: return@mapNotNull null
            Formula(recipe, pattern.result.item, pattern.slots, pattern.width)
        }
    }.filter { it.slots.size in 1..9 && it.slots.any { slot -> slot != null } }
        .sortedBy { if (it.recipe is StonecutterRecipe) 0 else 1 }

    internal val byOutput = (standard + CursorCopper.steps.asSequence()).groupBy { it.output }

    companion object {
        fun available(inventory: List<ItemStack>, reserve: Map<Item, Int>, allowPose: Boolean = false): IntArray {
            val keep = reserve.toMutableMap()
            return IntArray(inventory.size) { i ->
                val stack = inventory[i]
                if (stack.isEmpty || stack.isDamageableItem) return@IntArray 0
                if (!stack.componentsPatch.isEmpty && !(allowPose && CursorStatues.poseOnly(stack))) return@IntArray 0
                val need = keep[stack.item] ?: return@IntArray stack.count
                val reserved = minOf(need, stack.count)
                keep[stack.item] = need - reserved
                stack.count - reserved
            }
        }

        val FUELS by lazy { listOf(Items.COAL, Items.CHARCOAL) }
        const val COAL_TICKS = 1600

        fun insert(stacks: MutableList<ItemStack>, stack: ItemStack): Boolean {
            if (stack.isEmpty) return true
            for (other in stacks) {
                if (!ItemStack.isSameItemSameComponents(stack, other)) continue
                val moved = minOf(stack.count, other.maxStackSize - other.count)
                if (moved <= 0) continue
                other.grow(moved)
                stack.shrink(moved)
                if (stack.isEmpty) return true
            }
            val i = stacks.indexOfFirst { it.isEmpty }
            if (i < 0 || stack.count > stack.maxStackSize) return false
            stacks[i] = stack
            return true
        }
    }
}
