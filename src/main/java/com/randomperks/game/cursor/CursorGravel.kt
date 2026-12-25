package com.randomperks.game.cursor

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks

/** 模拟空手重复放置并挖掘一份普通沙砾。失败时原物保留，不动周围地形。 */
internal object CursorGravel {
    const val INTERVAL = 12
    const val DURATION = 5 * INTERVAL

    fun sift(p: ServerPlayer, reserve: Map<Item, Int>): Item? {
        if (!p.mayBuild() || !p.mayInteract(p.level(), p.blockPosition())) return null
        val drop = Block.getDrops(Blocks.GRAVEL.defaultBlockState(), p.level(), p.blockPosition(),
            null, p, ItemStack.EMPTY).singleOrNull() ?: return null
        if (drop.count != 1 || !drop.componentsPatch.isEmpty) return null
        if (drop.item === Items.GRAVEL) return Items.GRAVEL
        if (drop.item !== Items.FLINT) return null
        val next = exchange(p.inventory.nonEquipmentItems, reserve) ?: return null
        CursorCrew.commit(p, next)
        return Items.FLINT
    }

    fun exchange(inventory: List<ItemStack>, reserve: Map<Item, Int>): List<ItemStack>? {
        val available = CursorRecipes.available(inventory, reserve)
        val index = inventory.indices.firstOrNull { available[it] > 0 && inventory[it].item === Items.GRAVEL }
            ?: return null
        val next = inventory.map { it.copy() }.toMutableList()
        next[index].shrink(1)
        return next.takeIf { CursorRecipes.insert(it, ItemStack(Items.FLINT)) }
    }
}
