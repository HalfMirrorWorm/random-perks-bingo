package com.randomperks.game.cursor

import com.randomperks.game.EquivalentTools
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

/** 在水源处模拟一块粉末的固化和采收。沿用原版放置、采集资格和掉落判断，不覆盖水源。 */
internal object CursorConcrete {
    val colors by lazy {
        DyeColor.entries.associate { color ->
            Blocks.CONCRETE.pick(color).asItem() to Blocks.CONCRETE_POWDER.pick(color).asItem()
        }
    }

    fun harden(p: ServerPlayer, site: CursorSurvey.Site, product: Item, pick: ItemStack): Boolean {
        val pos = site.pos
        val state = site.state
        if (state.block !== Blocks.WATER || !state.fluidState.isSource) return false
        val ingredient = colors[product] ?: return false
        val inventory = p.inventory.nonEquipmentItems
        val powder = inventory.firstOrNull { it.item === ingredient && it.componentsPatch.isEmpty && it !== p.useItem }
            ?: return false
        val hit = BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false)
        val place = BlockPlaceContext(p.level(), p, InteractionHand.MAIN_HAND, powder, hit)
        if (place.clickedPos != pos || !place.canPlace()) return false
        val concrete = Block.byItem(ingredient).getStateForPlacement(place) ?: return false
        if (concrete.block.asItem() !== product || !EquivalentTools.canHarvest(p, pick, concrete)) return false
        val result = Block.getDrops(concrete, p.level(), pos, null, p, pick).singleOrNull() ?: return false
        if (result.item !== product || result.count != 1) return false
        if (powder.count > 1 && inventory.none { it.isEmpty } && p.inventory.getSlotWithRemainingSpace(result) < 0)
            return false
        powder.shrink(1)
        pick.mineBlock(p.level(), concrete, pos, p)
        com.randomperks.effect.PerkEffects.giveStack(p, result)
        return true
    }
}
