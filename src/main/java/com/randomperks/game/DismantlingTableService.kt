package com.randomperks.game

import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.inventory.CraftingMenu
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.crafting.CraftingInput
import net.minecraft.world.item.crafting.CraftingRecipe
import net.minecraft.world.item.crafting.RecipeHolder
import net.minecraft.world.item.crafting.RecipeManager
import net.minecraft.world.item.crafting.ShapedRecipe

object DismantlingTableService {
    private var source: RecipeManager? = null
    private var index: Map<Item, List<Plan>> = emptyMap()

    fun clear() {
        source = null
        index = emptyMap()
    }

    internal class Plan(
        val holder: RecipeHolder<CraftingRecipe>,
        val result: ItemStack,
        val grid: List<ItemStack>,
    ) {
        val input: CraftingInput get() = CraftingInput.of(3, 3, grid.map { it.copy() })

        /** 在副本上扣除一批，禁止把受损、附魔或装有物品的成品洗成全新的材料。 */
        fun remaining(carried: ItemStack): ItemStack? {
            if (carried.count < result.count || !ItemStack.isSameItemSameComponents(carried, result)) return null
            return carried.copyWithCount(carried.count - result.count)
        }
    }

    @Suppress("DEPRECATION") // 枚举原料标签中的实际物品，使用前再测试配方。
    internal fun plan(holder: RecipeHolder<CraftingRecipe>): Plan? {
        // 互相改色的配方反复拆解会无成本产生染料。
        if (holder.id().identifier().path.startsWith("dye_")) return null
        val pattern = CraftingPattern.of(holder.value()) ?: return null
        val result = pattern.result
        if (result.isEmpty || !result.componentsPatch.isEmpty) return null
        val grid = MutableList(9) { ItemStack.EMPTY }
        for ((i, ingredient) in pattern.slots.withIndex()) {
            if (ingredient == null) continue
            val stack = ingredient.items().map { ItemStack(it) }.filter { ingredient.test(it) }
                .findFirst().orElse(null) ?: return null
            if (stack.isEmpty || stack.item === result.item) return null
            grid[i / pattern.width * 3 + i % pattern.width] = stack
        }
        val plan = Plan(holder, result, grid)
        val input = plan.input
        if (input.isEmpty || pattern.recipe.getRemainingItems(input).any { !it.isEmpty }) return null
        return plan
    }

    /** 多配方按同名、有序、配方 ID 的顺序固定选择，不能借堆叠数量切换配方。 */
    internal fun buildIndex(holders: Sequence<RecipeHolder<CraftingRecipe>>) =
        holders.mapNotNull(::plan).sortedWith(compareBy<Plan> {
            it.holder.id().identifier() != BuiltInRegistries.ITEM.getKey(it.result.item)
        }.thenBy { it.holder.value() !is ShapedRecipe }.thenBy { it.holder.id().identifier().toString() })
            .groupBy { it.result.item }

    internal fun find(player: ServerPlayer, carried: ItemStack): Plan? {
        val level = player.level()
        val manager = level.getServer().recipeManager
        if (source !== manager) {
            @Suppress("UNCHECKED_CAST")
            val holders = manager.recipes.asSequence().filter { it.value() is CraftingRecipe }
                .map { it as RecipeHolder<CraftingRecipe> }
            index = buildIndex(holders)
            source = manager
        }
        return index[carried.item]?.firstOrNull { plan ->
            val input = plan.input
            val recipe = plan.holder.value()
            ItemStack.isSameItemSameComponents(carried, plan.result) &&
                plan.grid.all { it.isEmpty || it.item.isEnabled(level.enabledFeatures()) } &&
                recipe.matches(input, level) && ItemStack.matches(recipe.assemble(input), plan.result)
        }
    }

    fun tryDismantle(player: ServerPlayer, menu: CraftingMenu): Boolean {
        if (player.containerMenu !== menu || menu.carried.isEmpty || menu.resultSlot.hasItem() ||
            !PerkSession.isEnabled() || !PerkTargets.isActive(player) ||
            PerkStateManager.get(player.uuid)?.hasPerk(ArtisanPerks.DismantlingTable.id) != true) return false
        val slots = menu.inputGridSlots
        if (slots.size != 9 || slots.any { it.hasItem() } || !menu.stillValid(player)) return false
        val plan = find(player, menu.carried)
        if (plan == null) {
            player.sendSystemMessage(Component.translatable("random-perks-bingo.dismantle.unsupported"), true)
            return true
        }
        val left = plan.remaining(menu.carried)
        if (left == null) {
            player.sendSystemMessage(Component.translatable("random-perks-bingo.dismantle.batch", plan.result.count), true)
            return true
        }
        // 扣除鼠标上的成品后整批填入九宫格，原版仅在最后刷新一次合成预览。
        // 预览仍是正常合成结果，取走它会照常消耗格内材料。
        menu.beginPlacingRecipe()
        try {
            menu.carried = left
            for ((i, stack) in plan.grid.withIndex()) {
                if (!stack.isEmpty) slots[i].set(stack.copy())
            }
        } finally {
            menu.finishPlacingRecipe(player.level(), plan.holder)
        }
        RecapService.recordTrigger(player, ArtisanPerks.DismantlingTable.id)
        return true
    }
}
