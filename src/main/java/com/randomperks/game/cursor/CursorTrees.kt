package com.randomperks.game.cursor

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties

/** 只沿同种竖直树干向上检查树冠。避免把梁柱、去皮木材或玩家摆放的树叶当作树。 */
internal object CursorTrees {
    fun natural(level: ServerLevel, pos: BlockPos, state: BlockState): Boolean {
        if (!state.hasProperty(BlockStateProperties.AXIS) ||
            state.getValue(BlockStateProperties.AXIS) != Direction.Axis.Y) return false
        val name = BuiltInRegistries.BLOCK.getKey(state.block).path
        if (name.startsWith("stripped_") || !(name.endsWith("_log") || name.endsWith("_stem"))) return false
        var top = pos
        for (i in 1..32) {
            val above = top.above()
            if (!level.isInsideBuildHeight(above) || level.getBlockState(above) !== state) break
            top = above
        }
        val fungus = when (state.block) {
            Blocks.CRIMSON_STEM -> Blocks.NETHER_WART_BLOCK
            Blocks.WARPED_STEM -> Blocks.WARPED_WART_BLOCK
            else -> null
        }
        // 只看紧邻树干的树冠，不跨空隙认领附近另一棵树。
        return Direction.values().any { direction ->
            if (direction == Direction.DOWN) return@any false
            val check = top.relative(direction)
            if (!level.hasChunk(check.x shr 4, check.z shr 4)) return@any false
            val crown = level.getBlockState(check)
            if (fungus != null) crown.block === fungus
            else crown.`is`(BlockTags.LEAVES) && crown.hasProperty(BlockStateProperties.PERSISTENT) &&
                !crown.getValue(BlockStateProperties.PERSISTENT)
        }
    }
}
