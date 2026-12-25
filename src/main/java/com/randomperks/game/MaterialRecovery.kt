package com.randomperks.game

import com.randomperks.effect.PerkEffects
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.perk.content.DelverPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.EnchantmentTags
import net.minecraft.world.inventory.GrindstoneMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.EnchantmentHelper
import net.minecraft.world.item.enchantment.ItemEnchantments

object MaterialRecovery {
    /** 优先找配方里的修理材料。弓、钓竿等没有对应修理材料时取主要非柄部原料。 */
    internal fun primary(stack: ItemStack, grid: List<ItemStack>): ItemStack? {
        val materials = grid.filterNot { it.isEmpty }.groupBy { it.item }
        // 两种钓竿耗尽时原版已经还回鱼竿。锤与刷子的配方中，修理材料或首格并非主材。
        val preferred = when (stack.item) {
            Items.CARROT_ON_A_STICK -> Items.CARROT
            Items.WARPED_FUNGUS_ON_A_STICK -> Items.WARPED_FUNGUS
            Items.MACE -> Items.HEAVY_CORE
            Items.BRUSH -> Items.COPPER_INGOT
            else -> null
        }
        if (preferred != null) return materials[preferred]?.let { it.first().copyWithCount(it.size) }
        val repair = materials.values.filter { stack.isValidRepairItem(it.first()) }
        val groups = repair.ifEmpty { materials.values.filterNot { it.first().`is`(Items.STICK) } }
        val main = groups.maxByOrNull { it.size } ?: return null
        return main.first().copyWithCount(main.size)
    }

    internal fun refund(player: ServerPlayer, stack: ItemStack): ItemStack? {
        if (!stack.isDamageableItem || player.isCreative) return null
        val ingot = ItemStack(Items.NETHERITE_INGOT)
        if (stack.isValidRepairItem(ingot)) return ingot
        val plan = DismantlingTableService.find(player, ItemStack(stack.item)) ?: return null
        if (plan.result.count != 1) return null
        return primary(stack, plan.grid)
    }

    @JvmStatic
    fun broken(player: ServerPlayer, stack: ItemStack) {
        if (PerkStateManager.get(player.uuid)?.hasPerk(DelverPerks.Salvage.id) != true) return
        val refund = refund(player, stack) ?: return
        PerkEffects.giveStack(player, refund)
        RecapService.recordTrigger(player, DelverPerks.Salvage.id)
    }

    internal fun extract(inputs: List<ItemStack>, curse: (Holder<Enchantment>) -> Boolean): ItemStack? {
        val saved = ItemEnchantments.Mutable(ItemEnchantments.EMPTY)
        for (stack in inputs) {
            val enchantments = EnchantmentHelper.getEnchantmentsForCrafting(stack)
            for (key in enchantments.keySet()) if (!curse(key)) saved.upgrade(key, enchantments.getLevel(key))
        }
        if (saved.keySet().isEmpty()) return null
        return ItemStack(Items.ENCHANTED_BOOK).apply { set(DataComponents.STORED_ENCHANTMENTS, saved.toImmutable()) }
    }

    /** 砂轮结果真正取出时结算，两格输入合并为一本，同名附魔保留较高等级。 */
    @JvmStatic
    fun grind(player: ServerPlayer) {
        val menu = player.containerMenu as? GrindstoneMenu ?: return
        if (PerkStateManager.get(player.uuid)?.hasPerk(ArtisanPerks.Extraction.id) != true) return
        val book = player.inventory.nonEquipmentItems.firstOrNull {
            it.`is`(Items.BOOK) && it.componentsPatch.isEmpty
        } ?: return
        val inputs = listOf(menu.getSlot(GrindstoneMenu.INPUT_SLOT).item, menu.getSlot(GrindstoneMenu.ADDITIONAL_SLOT).item)
        val result = extract(inputs) { it.`is`(EnchantmentTags.CURSE) } ?: return
        book.shrink(1)
        PerkEffects.giveStack(player, result)
        RecapService.recordTrigger(player, ArtisanPerks.Extraction.id)
    }
}
