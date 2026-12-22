package com.randomperks.game

import com.randomperks.state.PerkStateManager
import net.minecraft.core.component.DataComponents
import net.minecraft.tags.BlockTags
import net.minecraft.tags.ItemTags
import net.minecraft.tags.TagKey
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.Tool
import net.minecraft.world.level.block.state.BlockState

/** 只扩展挖掘时的适用方块，不修改物品、附魔或全局标签。 */
object EquivalentTools {
    const val ID = "delver_equivalent_tools"

    @JvmStatic
    fun enabled(player: Player): Boolean = if (player.level().isClientSide) {
        player.isLocalPlayer && ClientPerkFlags.has(ID)
    } else {
        PerkSession.isEnabled() && PerkStateManager.get(player.uuid)?.hasPerk(ID) == true
    }

    private fun supported(stack: ItemStack) = stack.`is`(ItemTags.PICKAXES) ||
        stack.`is`(ItemTags.AXES) || stack.`is`(ItemTags.SHOVELS)

    /** 仅用于挖掘联动。去皮、铲路、战斗和右键词条仍检查真正的手持物。 */
    @JvmStatic
    fun countsAs(player: Player, stack: ItemStack, tag: TagKey<Item>) =
        stack.`is`(tag) || (tag == ItemTags.PICKAXES || tag == ItemTags.AXES || tag == ItemTags.SHOVELS) &&
            supported(stack) && enabled(player)

    private fun applicable(stack: ItemStack, state: BlockState): Tool? {
        if (!supported(stack) || !(state.`is`(BlockTags.MINEABLE_WITH_PICKAXE) ||
                state.`is`(BlockTags.MINEABLE_WITH_AXE) || state.`is`(BlockTags.MINEABLE_WITH_SHOVEL))) return null
        return stack.get(DataComponents.TOOL)
    }

    private fun shared(rule: Tool.Rule): Boolean = when (rule.blocks().unwrapKey().orElse(null)) {
        BlockTags.MINEABLE_WITH_PICKAXE, BlockTags.MINEABLE_WITH_AXE, BlockTags.MINEABLE_WITH_SHOVEL -> true
        else -> false
    }

    /** 只替换基础速度，原版随后照常计算效率、急迫、水下和悬空修正。 */
    @JvmStatic
    fun speed(stack: ItemStack, state: BlockState, active: Boolean, base: Float = stack.getDestroySpeed(state)): Float {
        if (!active) return base
        val tool = applicable(stack, state) ?: return base
        for (rule in tool.rules()) {
            if (rule.speed().isEmpty) continue
            if (state.`is`(rule.blocks())) return base
            if (shared(rule)) return maxOf(base, rule.speed().get())
        }
        return base
    }

    /** 原版先检查材质不能采集的方块，再匹配工具种类。保留这一顺序，金工具快但等级仍低。 */
    @JvmStatic
    fun correct(stack: ItemStack, state: BlockState, active: Boolean, base: Boolean = stack.isCorrectToolForDrops(state)): Boolean {
        if (base || !active) return base
        val tool = applicable(stack, state) ?: return false
        for (rule in tool.rules()) {
            if (rule.correctForDrops().isEmpty) continue
            if (state.`is`(rule.blocks())) return false
            if (shared(rule) && rule.correctForDrops().get()) return true
        }
        return false
    }

    @JvmStatic
    fun canHarvest(player: Player, stack: ItemStack, state: BlockState) = correct(stack, state, enabled(player))
}
