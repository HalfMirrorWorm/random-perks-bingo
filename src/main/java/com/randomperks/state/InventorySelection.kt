package com.randomperks.state

import net.minecraft.world.item.ItemStack
import java.util.UUID

/** 面板绑定目标与物品快照，只校验玩家选中的格子，不阻止其他格正常变化。 */
internal class InventorySelection(
    val perk: String,
    val target: UUID,
    val items: List<ItemStack>,
    val token: UUID = UUID.randomUUID(),
) {
    fun matches(slots: List<Int>, required: Int, current: (Int) -> ItemStack): Boolean =
        required > 0 && slots.size == required && slots.distinct().size == required &&
            slots.all { it in items.indices && !items[it].isEmpty && ItemStack.matches(items[it], current(it)) }
}

internal fun PlayerPerkState.takeSelection(perk: String, token: UUID): InventorySelection? {
    val open = selection ?: return null
    if (open.perk != perk || open.token != token) return null
    selection = null
    return open
}
