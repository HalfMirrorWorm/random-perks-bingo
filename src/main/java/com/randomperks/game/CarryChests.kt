package com.randomperks.game

import com.randomperks.RandomPerksMod
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.phys.shapes.CollisionContext

/** 箱内数据仅存在服务端。沿用原版容器组件，双箱始终按 LEFT、RIGHT 保存。 */
internal object CarryChests {
    private lateinit var storage: AttachmentType<List<ItemStack>>

    fun register() {
        storage = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "carried_chests")
        ) { it.persistent(ItemStack.CODEC.listOf()).copyOnDeath() }
    }

    fun held(player: ServerPlayer): List<ItemStack> = player.getAttached(storage).orEmpty()
    fun isChest(state: BlockState) = state.`is`(Blocks.CHEST) || state.`is`(Blocks.TRAPPED_CHEST)

    internal fun pack(chest: ChestBlockEntity): ItemStack {
        val item = if (chest.blockState.`is`(Blocks.TRAPPED_CHEST)) Items.TRAPPED_CHEST else Items.CHEST
        return ItemStack(item).also { it.applyComponents(chest.collectComponents()) }
    }

    internal fun unpack(chest: ChestBlockEntity, stack: ItemStack) {
        chest.applyComponentsFromItemStack(stack)
        chest.setChanged()
    }

    internal fun halves(pos: BlockPos, state: BlockState): List<BlockPos> {
        val type = state.getValue(ChestBlock.TYPE)
        if (type == ChestType.SINGLE) return listOf(pos)
        val other = pos.relative(ChestBlock.getConnectedDirection(state))
        return if (type == ChestType.LEFT) listOf(pos, other) else listOf(other, pos)
    }

    private data class Cell(val pos: BlockPos, val state: BlockState, val contents: ItemStack? = null)

    // 不触发容器拆除撒物品，也不让邻居在双箱两次写入之间把它拆成单箱。
    private val flags = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE or
        Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS or Block.UPDATE_SUPPRESS_DROPS

    private fun write(level: ServerLevel, cell: Cell): Boolean {
        if (!level.setBlock(cell.pos, cell.state, flags, 0)) return false
        if (cell.contents != null) {
            val placed = level.getBlockEntity(cell.pos) as? ChestBlockEntity ?: return false
            unpack(placed, cell.contents)
        }
        return true
    }

    /** 出错时方块可能已写入但容器尚未恢复，因此失败的那一格也要还原。 */
    internal fun moveParts(count: Int, apply: (Int) -> Boolean, rollback: (Int) -> Unit, commit: () -> Unit): Boolean {
        require(count in 1..2)
        var last = -1
        var committed = false
        try {
            for (i in 0 until count) {
                last = i
                if (!apply(i)) return false
            }
            commit()
            committed = true
            return true
        } finally {
            if (!committed) for (i in last downTo 0) rollback(i)
        }
    }

    private fun replace(level: ServerLevel, before: List<Cell>, after: List<Cell>, commit: () -> Unit): Boolean {
        val moved = try {
            moveParts(after.size, { write(level, after[it]) }, { index ->
                val cell = before[index]
                if (level.getBlockState(cell.pos) != cell.state && !write(level, cell)) {
                    RandomPerksMod.logger.error("[RandomPerks] failed to restore chest at {}", cell.pos)
                }
            }, commit)
        } catch (error: Exception) {
            RandomPerksMod.logger.warn("[RandomPerks] cancelled chest transfer", error)
            return false
        }
        if (!moved) return false
        for ((i, cell) in after.withIndex()) {
            level.updateNeighborsAt(cell.pos, before[i].state.block)
            cell.state.updateNeighbourShapes(level, cell.pos, Block.UPDATE_ALL)
            level.updateNeighbourForOutputSignal(cell.pos, cell.state.block)
        }
        return true
    }

    fun lift(player: ServerPlayer, pos: BlockPos): Boolean {
        val level = player.level()
        val state = level.getBlockState(pos)
        if (!isChest(state) || held(player).isNotEmpty()) return false
        val positions = halves(pos, state)
        val before = positions.map { at ->
            if (!CarryService.mayChange(player, at)) return false
            val part = level.getBlockState(at)
            if (part.block !== state.block || part.getValue(ChestBlock.FACING) != state.getValue(ChestBlock.FACING) ||
                halves(at, part) != positions) return false
            val chest = level.getBlockEntity(at) as? ChestBlockEntity ?: return false
            if (chest.isRemoved || chest.isLocked || !chest.canOpen(player) || ChestBlockEntity.getOpenCount(level, at) > 0)
                return false
            Cell(at, part, pack(chest))
        }
        val stacks = before.map { checkNotNull(it.contents) }
        val cleared = before.map { Cell(it.pos, it.state.fluidState.createLegacyBlock()) }
        return replace(level, before, cleared) { player.setAttached(storage, stacks) }
    }

    internal fun placement(facing: Direction, count: Int, trapped: Boolean): List<BlockState> {
        require(count in 1..2)
        val base = (if (trapped) Blocks.TRAPPED_CHEST else Blocks.CHEST).defaultBlockState()
            .setValue(ChestBlock.FACING, facing)
        if (count == 1) return listOf(base)
        return listOf(base.setValue(ChestBlock.TYPE, ChestType.LEFT), base.setValue(ChestBlock.TYPE, ChestType.RIGHT))
    }

    fun place(player: ServerPlayer, pos: BlockPos): Boolean {
        val stacks = held(player)
        if (stacks.size !in 1..2) return false
        val level = player.level()
        val facing = player.direction.opposite
        val states = placement(facing, stacks.size, stacks.first().`is`(Items.TRAPPED_CHEST))
        // 点击双箱的任意一端都能放下，优先把准星处当作左半。
        val origins = if (stacks.size == 1) listOf(pos) else listOf(pos, pos.relative(facing.counterClockWise))
        for (origin in origins) {
            val after = states.mapIndexed { i, state -> Cell(origin.relative(facing.clockWise, i), state, stacks[i]) }
            if (!after.all { cell ->
                CarryService.mayChange(player, cell.pos) && level.getBlockState(cell.pos).isAir &&
                    level.isUnobstructed(cell.state, cell.pos, CollisionContext.empty())
            }) continue
            val before = after.map { Cell(it.pos, level.getBlockState(it.pos)) }
            return replace(level, before, after) { player.removeAttached(storage) }
        }
        return false
    }

    /** 失去词条时，按箱子逐个交还。只有掉落实体成功加入世界后才移除该份数据。 */
    fun release(player: ServerPlayer) {
        val level = player.level()
        var remaining = held(player)
        while (remaining.isNotEmpty()) {
            val drop = ItemEntity(level, player.x, player.y, player.z, remaining.first().copy())
            drop.setDefaultPickUpDelay()
            if (!level.addFreshEntity(drop)) return
            remaining = remaining.drop(1)
            if (remaining.isEmpty()) player.removeAttached(storage) else player.setAttached(storage, remaining)
        }
    }
}
