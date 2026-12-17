package com.randomperks.game

import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack

object RemoteTransferDelivery {
    const val DROP_TAG = "randomperks_remote_transfer"

    /** 原版 Inventory.add 在创造模式会清空余量。仅扣除实际放入的数量，返回是否放入了物品。 */
    fun insert(inventory: Inventory, stack: ItemStack): Boolean {
        val before = stack.count
        while (!stack.isEmpty) {
            // 副手只能补入同类物品。新的一叠只能放进主背包（含快捷栏）。
            val merge = inventory.getSlotWithRemainingSpace(stack)
            val slot = if (merge >= 0) merge else inventory.freeSlot
            if (slot < 0) break

            val existing = inventory.getItem(slot)
            val room = inventory.getMaxStackSize(stack) - existing.count
            if (room <= 0) break
            if (existing.isEmpty) {
                inventory.setItem(slot, stack.split(room))
            } else {
                val moved = minOf(room, stack.count)
                existing.grow(moved)
                stack.shrink(moved)
            }
            inventory.getItem(slot).popTime = Inventory.POP_TIME_DURATION
        }
        return stack.count < before
    }
}
