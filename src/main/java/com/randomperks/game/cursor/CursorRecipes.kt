package com.randomperks.game.cursor

import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.*

/** 只索引输出固定的原版配方。每次资源重载都按新的 RecipeManager 重建。 */
internal class CursorRecipes(recipes: Sequence<Recipe<*>>) {
    class Formula(
        val recipe: Recipe<*>,
        val output: Item,
        val slots: List<Ingredient?>,
        val width: Int,
    ) {
        val cooking = recipe is SmeltingRecipe
        val duration = (recipe as? SmeltingRecipe)?.cookingTime()?.coerceAtLeast(1) ?: 20
        @Suppress("DEPRECATION") // 只用于列举候选，结算仍用 Ingredient.test 和 Recipe.matches。
        private val choices = slots.map { ingredient ->
            ingredient?.items()?.map { it.value() }?.toList().orEmpty()
        }

        private val order = slots.indices.sortedBy { choices[it].size }

        /** 同一格材料可重复使用至其堆叠数量。未匹配的格子供上游查找原料。 */
        fun match(inventory: List<ItemStack>, heat: Int, available: IntArray): Match {
            val left = available.copyOf()
            val used = IntArray(slots.size) { -1 }
            val missing = mutableListOf<List<Item>>()
            // 先占用候选最少的格子，避免宽泛的标签抢走唯一材料。
            for (slot in order) {
                val ingredient = slots[slot] ?: continue
                val i = inventory.indices.firstOrNull { left[it] > 0 && ingredient.test(inventory[it]) }
                if (i == null) missing.add(choices[slot]) else {
                    used[slot] = i
                    left[i]--
                }
            }
            var fuel = -1
            if (cooking && heat < duration) {
                fuel = inventory.indices.firstOrNull { left[it] > 0 && inventory[it].item in FUELS } ?: -1
                if (fuel == -1) missing.add(FUELS)
            }
            return Match(used, fuel, missing)
        }

        /** 结算时重读背包。所有输入、容器余物和产出都在副本上试放成功后才提交。 */
        fun prepare(inventory: List<ItemStack>, heat: Int, reserve: Map<Item, Int>, level: ServerLevel?): Change? {
            val match = match(inventory, heat, available(inventory, reserve))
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
                is CraftingRecipe -> {
                    val grid = CraftingInput.of(width, inputs.size / width, inputs)
                    if (level != null && !recipe.matches(grid, level)) return null
                    val crafted = recipe.assemble(grid)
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
    data class Step(val item: Item, val make: Formula? = null)

    private val byOutput = recipes.mapNotNull { recipe ->
        if (recipe.isSpecial) return@mapNotNull null
        when (recipe.javaClass) {
            ShapedRecipe::class.java -> {
                recipe as ShapedRecipe
                Formula(recipe, recipe.assemble(CraftingInput.EMPTY).item,
                    recipe.ingredients.map { it.orElse(null) }, recipe.width)
            }
            ShapelessRecipe::class.java -> {
                recipe as ShapelessRecipe
                val inputs = recipe.placementInfo().ingredients()
                Formula(recipe, recipe.assemble(CraftingInput.EMPTY).item,
                    inputs + List((3 - inputs.size % 3) % 3) { null }, 3)
            }
            SmeltingRecipe::class.java -> {
                recipe as SmeltingRecipe
                Formula(recipe, recipe.assemble(SingleRecipeInput(ItemStack.EMPTY)).item, listOf(recipe.input()), 1)
            }
            else -> null
        }
    }.filter { it.slots.size in 1..9 && it.slots.any { slot -> slot != null } }.groupBy { it.output }

    /** 不同格子如果需要同一份原料，先交给一个鼠标，下一轮再按实际收获分配。 */
    fun dispatch(
        inventory: List<ItemStack>, heat: Int, goals: Map<Item, Int>, nearby: Set<Item>,
        active: Map<Item, Item>, capacity: Int,
    ): Map<Item, Step> = buildMap {
        val claimed = active.values.toMutableSet()
        for ((goal, count) in goals) {
            if (size >= capacity) break
            if (goal in active || inventory.sumOf { if (it.item === goal) it.count else 0 } >= count) continue
            val step = plan(goal, inventory, heat, goals, nearby) ?: continue
            if (claimed.add(step.item)) put(goal, step)
        }
    }

    /** 每个目标只派出下一步。限制深度和搜索次数，避免锭、粒、块等可逆配方循环。 */
    fun plan(goal: Item, inventory: List<ItemStack>, heat: Int, reserve: Map<Item, Int>, nearby: Set<Item>): Step? {
        val available = available(inventory, reserve)
        val path = mutableSetOf<Item>()
        var budget = 48
        fun find(item: Item): Step? {
            if (item in path) return null
            if (item in nearby) return Step(item)
            if (path.size >= 4 || budget <= 0) return null
            val options = byOutput[item] ?: return null
            val branches = mutableListOf<List<List<Item>>>()
            for (formula in options) {
                if (budget-- <= 0) break
                val match = formula.match(inventory, heat, available)
                if (match.missing.isEmpty()) return Step(item, formula)
                branches.add(match.missing.distinct())
            }
            path.add(item)
            try {
                // 例如缺铁矿时，不为铁锭配方反复开采煤。每一种缺料都须有获取途径。
                for (branch in branches.sortedBy { missing -> missing.count { group -> group.none { it in nearby } } }) {
                    var next: Step? = null
                    var possible = true
                    for (choices in branch) {
                        val step = choices.firstOrNull { it in nearby && it !in path }?.let { Step(it) }
                            ?: choices.firstNotNullOfOrNull { find(it) }
                        if (step == null) {
                            possible = false
                            break
                        }
                        if (next == null) next = step
                    }
                    if (possible) return next
                }
                return null
            } finally {
                path.remove(item)
            }
        }
        return find(goal)
    }

    companion object {
        private fun available(inventory: List<ItemStack>, reserve: Map<Item, Int>): IntArray {
            val keep = reserve.toMutableMap()
            return IntArray(inventory.size) { i ->
                val stack = inventory[i]
                if (stack.isEmpty || !stack.componentsPatch.isEmpty || stack.isDamageableItem) return@IntArray 0
                val need = keep[stack.item] ?: return@IntArray stack.count
                val reserved = minOf(need, stack.count)
                keep[stack.item] = need - reserved
                stack.count - reserved
            }
        }

        private val FUELS get() = listOf(Items.COAL, Items.CHARCOAL)
        private const val COAL_TICKS = 1600

        private fun insert(stacks: MutableList<ItemStack>, stack: ItemStack): Boolean {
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
