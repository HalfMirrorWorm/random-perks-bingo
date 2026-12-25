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

/** 补给按背包缺口分配。同类资源合计，木板按四块折合一根原木。 */
internal object CursorReserves {
    private enum class Kind(val limit: Int) { WOOD(16), FUEL(8), IRON(6), FOOD(20), COPPER(8), GOLD(4), REDSTONE(8), DIAMOND(3) }

    private fun kind(item: Item) = when (item) {
        Items.BREAD, Items.APPLE, Items.CARROT, Items.BAKED_POTATO, Items.COOKED_BEEF,
        Items.COOKED_CHICKEN, Items.COOKED_PORKCHOP, Items.COOKED_MUTTON, Items.COOKED_RABBIT,
        Items.COOKED_COD, Items.COOKED_SALMON, Items.MELON_SLICE, Items.SWEET_BERRIES -> Kind.FOOD
        Items.RAW_COPPER, Items.COPPER_INGOT -> Kind.COPPER
        Items.RAW_GOLD, Items.GOLD_INGOT -> Kind.GOLD
        Items.REDSTONE -> Kind.REDSTONE
        Items.DIAMOND -> Kind.DIAMOND
        Items.COAL, Items.CHARCOAL -> Kind.FUEL
        Items.RAW_IRON, Items.IRON_INGOT -> Kind.IRON
        else -> if (BuiltInRegistries.ITEM.wrapAsHolder(item).`is`(ItemTags.LOGS)) Kind.WOOD else null
    }

    private fun units(item: Item) = when (kind(item)) {
        Kind.WOOD -> 4
        Kind.FOOD -> item.components().get(DataComponents.FOOD)?.nutrition() ?: 0
        else -> 1
    }

    private fun expected(resource: Kind, source: Supply): Int {
        // 估计多掉落矿石的产量，派工和下一轮统计在途数量使用同一口径。
        val amount = if (source.pickup) source.quantity else when (resource) {
            Kind.COPPER -> 3
            Kind.REDSTONE -> 4
            else -> 1
        }
        return amount * units(source.item)
    }

    private fun deficit(inventory: List<ItemStack>, resource: Kind): Int {
        var need = resource.limit
        for (stack in inventory) {
            if (stack.isEmpty) continue
            if (kind(stack.item) == resource) need -= units(stack.item) * stack.count
            else if (resource == Kind.WOOD && stack.`is`(ItemTags.PLANKS)) need -= stack.count
            if (need <= 0) break
        }
        return need
    }

    fun needed(inventory: List<ItemStack>, item: Item) =
        inventory.count { it.isEmpty } > 4 && kind(item)?.let { deficit(inventory, it) > 0 } == true

    /** 先覆盖不同资源，再按缺口并行补同种资源。已在途的整堆物品也占用配额。 */
    fun plan(inventory: List<ItemStack>, active: List<Work>, capacity: Int, sources: Collection<Supply>,
             allowed: (Supply) -> Boolean): List<Work> {
        val limit = minOf(capacity, inventory.count { it.isEmpty } - 4 - active.count { it.spare })
        if (limit <= 0) return emptyList()
        val blocked = active.mapNotNullTo(hashSetOf()) { it.supply?.key }
        val deficit = Kind.entries.associateWith { deficit(inventory, it) }.toMutableMap()
        if (deficit.values.none { it > 0 }) return emptyList()
        val busy = mutableSetOf<Kind>()
        for (job in active) {
            val resource = kind(job.item) ?: continue
            busy.add(resource)
            // 棋盘任务可能还需继续加工该资源，交给它独占本轮同类来源。
            deficit[resource] = if (job.spare && job.supply != null)
                deficit.getValue(resource) - expected(resource, job.supply) else 0
        }
        val candidates = sources.filter {
            it.key !in blocked && it.spend.isEmpty() && (deficit[kind(it.item)] ?: 0) > 0
        }.sortedWith(compareByDescending<Supply> { it.pickup }.thenBy { it.cost })
        return buildList {
            for (first in listOf(true, false)) for (source in candidates) {
                val resource = kind(source.item) ?: continue
                if (source.key in blocked || first && resource in busy || deficit.getValue(resource) <= 0) continue
                if (!allowed(source)) continue
                add(Work(source.item, source.item, supply = source, spare = true))
                blocked.add(source.key)
                busy.add(resource)
                deficit[resource] = deficit.getValue(resource) - expected(resource, source)
                if (size == limit) return@buildList
            }
        }
    }

    /** 只在附近捡现成材料、采常用矿石或带自然树叶的原木，避免把建筑当储备。 */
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
            Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE, Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE, Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE, Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE -> true
            else -> site.state.`is`(BlockTags.LOGS) && CursorTrees.natural(player.level(), site.pos, site.state)
        }
    }
}
