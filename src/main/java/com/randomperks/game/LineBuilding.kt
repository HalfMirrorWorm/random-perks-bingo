package com.randomperks.game

import com.randomperks.network.BuildLine
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.util.WeakHashMap
import kotlin.math.abs

object LineBuilding {
    const val MAX = 32
    private data class Anchor(val pos: BlockPos, val block: Block, val tick: Int)
    private val anchors = WeakHashMap<ServerPlayer, Anchor>()
    private var extending = false

    fun block(stack: ItemStack): Block? {
        val item = stack.item as? BlockItem ?: return null
        val state = item.block.defaultBlockState()
        return item.block.takeIf { state.isSolidRender && !state.hasBlockEntity() && state.fluidState.isEmpty }
    }

    internal fun direction(axis: Int, count: Int): Direction? =
        Direction.entries.getOrNull(axis)?.takeIf { count in 2..MAX }

    fun line(start: BlockPos, end: BlockPos, available: Int): BuildLine {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dz = end.z - start.z
        val span = maxOf(abs(dx), abs(dy), abs(dz))
        val face = when (span) {
            abs(dy) -> if (dy > 0) Direction.UP else Direction.DOWN
            abs(dx) -> if (dx > 0) Direction.EAST else Direction.WEST
            else -> if (dz > 0) Direction.SOUTH else Direction.NORTH
        }
        return BuildLine(start, face.ordinal, minOf(span + 1, MAX, available.coerceAtLeast(0)))
    }

    private fun enabled(p: ServerPlayer) = PerkTargets.isActive(p) && p.mayBuild() &&
        !CombatSkills.stunned(p) && !SoulOutService.isSoul(p) &&
        PerkStateManager.get(p.uuid)?.hasPerk(ArtisanPerks.LineBuilder.id) == true

    @JvmStatic
    fun placed(p: ServerPlayer, pos: BlockPos, block: Block) {
        if (extending || !enabled(p) || !p.isWithinBlockInteractionRange(pos, 1.0)) return
        anchors[p] = Anchor(pos.immutable(), block, p.level().getServer().tickCount)
    }

    fun place(p: ServerPlayer, request: BuildLine) {
        val anchor = anchors.remove(p) ?: return
        val dir = direction(request.axis, request.count) ?: return
        val level = p.level()
        if (!enabled(p) || level.getServer().tickCount - anchor.tick !in 0..10 ||
            request.origin != anchor.pos || !p.isWithinBlockInteractionRange(anchor.pos, 1.0) ||
            level.getBlockState(anchor.pos).block !== anchor.block) return
        val hand = InteractionHand.MAIN_HAND
        extending = true
        try {
            for (i in 1 until request.count) {
                val stack = p.mainHandItem
                if (stack.isEmpty || block(stack) !== anchor.block) break
                val next = anchor.pos.relative(dir, i)
                val previous = next.relative(dir.opposite)
                if (!level.isInsideBuildHeight(next) || !level.hasChunk(next.x shr 4, next.z shr 4) ||
                    !level.worldBorder.isWithinBounds(next) || !p.mayInteract(level, next) ||
                    !p.mayUseItemAt(next, dir, stack) || !level.getBlockState(next).isAir ||
                    level.getBlockState(previous).block !== anchor.block || level.getBlockState(previous).canBeReplaced()) break
                val point = Vec3.atCenterOf(previous).add(Vec3(dir.stepX * 0.5, dir.stepY * 0.5, dir.stepZ * 0.5))
                val hit = BlockHitResult(point, dir, previous, false)
                // 逐格交给原版执行碰撞、物品消耗与放置事件，不直接写方块。
                if (!p.gameMode.useItemOn(p, level, stack, hand, hit).consumesAction() ||
                    level.getBlockState(next).block !== anchor.block) break
                if (i == 1) RecapService.recordTrigger(p, ArtisanPerks.LineBuilder.id)
            }
        } finally {
            extending = false
        }
    }
}
