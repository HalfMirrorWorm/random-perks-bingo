package com.randomperks.game

import com.randomperks.game.cursor.CursorSurvey
import com.randomperks.perk.content.DelverPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.crafting.RecipeType
import net.minecraft.world.item.crafting.SingleRecipeInput
import net.minecraft.world.item.enchantment.EnchantmentHelper
import net.minecraft.world.item.enchantment.Enchantments

object MiningProducts {
    internal fun silk(stack: ItemStack) = stack.enchantments.keySet().any { it.`is`(Enchantments.SILK_TOUCH) }

    /** 只改战利品与经验判定用的副本，原物品的时运、耐久和其他组件不变。 */
    internal fun fineTouch(player: ServerPlayer, held: ItemStack) =
        player.isShiftKeyDown && CursorSurvey.breakingFor !== player && !held.isEmpty && held.has(DataComponents.TOOL) &&
            PerkStateManager.get(player.uuid)?.hasPerk(DelverPerks.FineTouch.id) == true

    @JvmStatic
    fun tool(player: ServerPlayer, held: ItemStack): ItemStack {
        if (!fineTouch(player, held) || silk(held)) return held
        return precise(player, held)
    }

    internal fun precise(player: ServerPlayer, held: ItemStack): ItemStack {
        val enchant = player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH)
        return preciseCopy(held, enchant)
    }

    internal fun preciseCopy(held: ItemStack, enchant: net.minecraft.core.Holder<net.minecraft.world.item.enchantment.Enchantment>) =
        held.copy().also { copy ->
            EnchantmentHelper.updateEnchantments(copy) {
                it.removeIf { key -> key.`is`(Enchantments.FORTUNE) }
                it.set(enchant, 1)
            }
        }

    internal fun raw(item: net.minecraft.world.item.Item) = item === net.minecraft.world.item.Items.RAW_IRON ||
        item === net.minecraft.world.item.Items.RAW_GOLD || item === net.minecraft.world.item.Items.RAW_COPPER

    internal fun product(level: net.minecraft.server.level.ServerLevel, item: net.minecraft.world.item.Item): net.minecraft.world.item.Item? {
        if (!raw(item)) return null
        val input = SingleRecipeInput(ItemStack(item))
        return level.getServer().recipeManager.getRecipeFor(RecipeType.SMELTING, input, level)
            .orElse(null)?.value()?.assemble(input)?.item
    }

    internal fun batches(count: Int, result: ItemStack): List<ItemStack> {
        if (result.isEmpty || count <= 0) return emptyList()
        val total = count * result.count
        return (0 until total step result.maxStackSize).map { result.copyWithCount(minOf(result.maxStackSize, total - it)) }
    }

    /** 从实际掉落物出发，保留时运数量。只处理无额外数据的材料，不熔掉装备和容器内容。 */
    @JvmStatic
    fun smelt(player: ServerPlayer, held: ItemStack, drops: List<ItemStack>): List<ItemStack> {
        if (drops.isEmpty() || player.isCreative || (if (CursorSurvey.breakingFor === player) !CursorSurvey.smelting else player.isShiftKeyDown) || silk(held) ||
            PerkStateManager.get(player.uuid)?.hasPerk(DelverPerks.AutoSmelt.id) != true) return drops
        val level = player.level()
        var changed = false
        val result = drops.flatMap { drop ->
            if (!raw(drop.item) || drop.isEmpty || drop.isDamageableItem || !drop.componentsPatch.isEmpty) return@flatMap listOf(drop)
            val input = SingleRecipeInput(drop.copyWithCount(1))
            val recipe = level.getServer().recipeManager.getRecipeFor(RecipeType.SMELTING, input, level)
                .orElse(null)?.value() ?: return@flatMap listOf(drop)
            val output = recipe.assemble(input)
            if (output.isEmpty || !output.item.isEnabled(level.enabledFeatures())) return@flatMap listOf(drop)
            changed = true
            batches(drop.count, output)
        }
        if (changed) RecapService.recordTrigger(player, DelverPerks.AutoSmelt.id)
        return result
    }
}
