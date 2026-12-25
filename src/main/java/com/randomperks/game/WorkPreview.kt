package com.randomperks.game

import com.randomperks.network.WorkPreviewS2C
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.EnchantmentTags
import net.minecraft.world.inventory.CraftingMenu
import net.minecraft.world.inventory.GrindstoneMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantment
import java.util.WeakHashMap

object WorkPreview {
    private data class Last(val menuId: Int, val inputs: List<ItemStack>, val book: Boolean)
    private val previous = WeakHashMap<ServerPlayer, Last>()

    private fun preview(p: ServerPlayer) {
        val menu = p.containerMenu
        val inputs = when {
            menu is CraftingMenu && RiskPerks.has(p, "artisan_dismantling_table") && !menu.carried.isEmpty &&
                menu.inputGridSlots.none { it.hasItem() } -> listOf(menu.carried)
            menu is GrindstoneMenu && RiskPerks.has(p, "artisan_extraction") &&
                menu.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem() -> listOf(menu.getSlot(GrindstoneMenu.INPUT_SLOT).item,
                    menu.getSlot(GrindstoneMenu.ADDITIONAL_SLOT).item)
            else -> emptyList()
        }
        val old = previous[p]
        if (inputs.isEmpty()) {
            if (old == null) return
            previous.remove(p)
            if (old.menuId == menu.containerId && ServerPlayNetworking.canSend(p, WorkPreviewS2C.ID))
                ServerPlayNetworking.send(p, WorkPreviewS2C(menu.containerId, null))
            return
        }
        if (!ServerPlayNetworking.canSend(p, WorkPreviewS2C.ID)) return
        val book = menu is GrindstoneMenu && p.inventory.nonEquipmentItems.any {
            it.`is`(Items.BOOK) && it.componentsPatch.isEmpty
        }
        if (old?.menuId == menu.containerId && old.book == book && old.inputs.size == inputs.size &&
            inputs.indices.all { ItemStack.matches(inputs[it], old.inputs[it]) }) return
        previous[p] = Last(menu.containerId, inputs.map { it.copy() }, book)
        val text = if (menu is CraftingMenu) {
            val plan = DismantlingTableService.find(p, inputs.first())
            if (plan == null) Component.translatable("random-perks-bingo.dismantle.unsupported")
            else if (plan.result.count > inputs.first().count)
                Component.translatable("random-perks-bingo.dismantle.batch", plan.result.count)
            else {
                val line = Component.translatable("random-perks-bingo.balance.disassemble", plan.result.count)
                for ((item, parts) in plan.grid.filterNot { it.isEmpty }.groupBy { it.item })
                    line.append("  ").append(ItemStack(item).hoverName).append(" ×" + parts.sumOf { it.count })
                line
            }
        } else {
            val saved = MaterialRecovery.extract(inputs) { it.`is`(EnchantmentTags.CURSE) }
                ?.get(DataComponents.STORED_ENCHANTMENTS)
            if (saved == null) null else {
                val line = Component.translatable(if (book) "random-perks-bingo.balance.extract" else "random-perks-bingo.balance.book")
                for (key in saved.keySet()) line.append("  ").append(Enchantment.getFullname(key, saved.getLevel(key)))
                line
            }
        }
        ServerPlayNetworking.send(p, WorkPreviewS2C(menu.containerId, text))
    }

    fun register() {
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (server.tickCount % 3 == 0) for (p in server.playerList.players)
                if (p.containerMenu !== p.inventoryMenu || p in previous) preview(p)
        }
    }
}
