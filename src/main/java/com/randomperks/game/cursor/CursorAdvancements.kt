package com.randomperks.game.cursor

import net.minecraft.advancements.Advancement
import net.minecraft.advancements.predicates.ItemPredicate
import net.minecraft.advancements.triggers.FilledBucketTrigger
import net.minecraft.advancements.triggers.InventoryChangeTrigger
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack

/** 读取实际进度条件。组之间为“全部”，同组内为“任一”。不按图标猜物品，也不授予进度。 */
internal object CursorAdvancements {
    fun targets(advancement: Advancement): List<Set<Item>> {
        val result = mutableListOf<Set<Item>>()
        for (row in advancement.requirements().requirements()) {
            val alternatives = linkedSetOf<Item>()
            for (name in row) {
                val predicates = when (val trigger = advancement.criteria()[name]?.triggerInstance()) {
                    is InventoryChangeTrigger.TriggerInstance -> {
                        if (trigger.player().isPresent || trigger.slots() != InventoryChangeTrigger.TriggerInstance.Slots.ANY)
                            return emptyList()
                        trigger.items()
                    }
                    is FilledBucketTrigger.TriggerInstance -> {
                        if (trigger.player().isPresent) return emptyList()
                        listOf(trigger.item().orElse(null) ?: return emptyList())
                    }
                    else -> return emptyList()
                }
                if (predicates.isEmpty() || row.size > 1 && predicates.size > 1) return emptyList()
                for (predicate in predicates) {
                    val items = matching(predicate)
                    if (items.isEmpty()) return emptyList()
                    if (predicates.size > 1) result.add(items) else alternatives.addAll(items)
                }
            }
            if (alternatives.isNotEmpty()) result.add(alternatives)
        }
        return result
    }

    private fun matching(predicate: ItemPredicate): Set<Item> {
        if (!predicate.components().isEmpty) return emptySet()
        val items = predicate.items().orElse(null) ?: return emptySet()
        return items.map { it.value() }.filterTo(linkedSetOf()) { predicate.test(ItemStack(it)) }
    }
}
