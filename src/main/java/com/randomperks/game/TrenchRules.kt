package com.randomperks.game

import com.randomperks.perk.content.DelverPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.tags.ItemTags
import net.minecraft.world.level.block.state.BlockState

object TrenchRules {
    internal fun diggable(state: BlockState) = !state.hasBlockEntity() && state.`is`(BlockTags.MINEABLE_WITH_SHOVEL)

    @JvmStatic
    fun canStart(player: ServerPlayer, pos: BlockPos) = !player.isCreative && player.mayBuild() &&
        PerkStateManager.get(player.uuid)?.hasPerk(DelverPerks.Trench.id) == true &&
        EquivalentTools.countsAs(player, player.mainHandItem, ItemTags.SHOVELS) &&
        diggable(player.level().getBlockState(pos))

    @JvmStatic
    fun extend(player: ServerPlayer, pos: BlockPos, direction: Direction) {
        val level = player.level()
        for (i in 1..2) {
            val next = pos.relative(direction, i)
            if (!level.isInsideBuildHeight(next) || !level.hasChunk(next.x shr 4, next.z shr 4) ||
                !level.worldBorder.isWithinBounds(next) || !player.mayInteract(level, next) || !canStart(player, next)) break
            val state = level.getBlockState(next)
            if (state.getDestroySpeed(level, next) < 0 || !player.hasCorrectToolForDrops(state) ||
                !player.gameMode.destroyBlock(next)) break
            if (i == 1) RecapService.recordTrigger(player, DelverPerks.Trench.id)
        }
    }
}
