package com.randomperks.game.cursor

import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.tags.ItemTags
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks

/** 空闲时只补常用材料。同类资源合计，木板按四块折合一根原木。 */
internal object CursorReserves {
    private enum class Kind(val limit: Int) { WOOD(16), FUEL(8), IRON(6), FOOD(20) }

    private fun kind(item: Item) = when (item) {
        Items.BREAD, Items.APPLE, Items.CARROT, Items.BAKED_POTATO, Items.COOKED_BEEF,
        Items.COOKED_CHICKEN, Items.COOKED_PORKCHOP, Items.COOKED_MUTTON, Items.COOKED_RABBIT,
        Items.COOKED_COD, Items.COOKED_SALMON, Items.MELON_SLICE, Items.SWEET_BERRIES -> Kind.FOOD
        Items.COAL, Items.CHARCOAL -> Kind.FUEL
        Items.RAW_IRON, Items.IRON_INGOT -> Kind.IRON
        else -> if (BuiltInRegistries.ITEM.wrapAsHolder(item).`is`(ItemTags.LOGS)) Kind.WOOD else null
    }

    private fun short(inventory: List<ItemStack>, resource: Kind): Boolean {
        if (inventory.count { it.isEmpty } <= 4) return false
        val stock = inventory.sumOf { stack ->
            when {
                stack.isEmpty -> 0
                resource == Kind.FOOD && kind(stack.item) == Kind.FOOD ->
                    (stack.get(DataComponents.FOOD)?.nutrition() ?: 0) * stack.count
                resource == Kind.WOOD && stack.`is`(ItemTags.PLANKS) -> stack.count
                kind(stack.item) != resource -> 0
                resource == Kind.WOOD -> stack.count * 4
                else -> stack.count
            }
        }
        return stock < resource.limit
    }

    fun needed(inventory: List<ItemStack>, item: Item) = kind(item)?.let { short(inventory, it) } == true

    /** 不合成、不消耗材料、不狩猎。每种最多一只，最多两只；棋盘任务可随时接手。 */
    fun plan(inventory: List<ItemStack>, active: List<Work>, capacity: Int, sources: Collection<Supply>,
             allowed: (Supply) -> Boolean): List<Work> {
        val limit = minOf(capacity, 2 - active.count { it.spare }, inventory.count { it.isEmpty } - 4)
        if (limit <= 0) return emptyList()
        val blocked = active.mapNotNullTo(hashSetOf()) { it.supply?.key }
        val busy = active.mapNotNullTo(hashSetOf()) { kind(it.item) }
        val missing = Kind.entries.filter { it !in busy && short(inventory, it) }
        if (missing.isEmpty()) return emptyList()
        val candidates = sources.filter { it.key !in blocked && it.spend.isEmpty() && kind(it.item) in missing }
            .sortedWith(compareByDescending<Supply> { it.pickup }.thenBy { it.cost })
        return buildList {
            for (source in candidates) {
                val resource = kind(source.item) ?: continue
                if (resource in busy || source.key in blocked || !allowed(source)) continue
                add(Work(source.item, source.item, supply = source, spare = true))
                blocked.add(source.key)
                busy.add(resource)
                if (size == limit) break
            }
        }
    }

    /** 只在附近捡现成材料、采煤铁矿或带自然树叶的原木，避免把建筑当储备。 */
    fun safe(player: ServerPlayer, target: Target): Boolean {
        if (target.location(player).distanceToSqr(player.position()) > 16 * 16) return false
        if (target.task == CursorTask.PICKUP) {
            val drop = target.entity as? ItemEntity ?: return false
            return drop.item.componentsPatch.isEmpty
        }
        val site = target.site ?: return false
        // 口粮只捡地上的成品，不为补给收割农田或狩猎。
        if (site.use != CursorSurvey.Use.MINE) return false
        return when (site.state.block) {
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE, Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE -> true
            else -> site.state.`is`(BlockTags.LOGS) && CursorTrees.natural(player.level(), site.pos, site.state)
        }
    }
}
