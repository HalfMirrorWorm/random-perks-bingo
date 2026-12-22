package com.randomperks.game.cursor

import com.randomperks.game.EquivalentTools
import com.randomperks.game.PerkBoostQuery
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import kotlin.math.ceil

/** 每 tick 最多读一个已加载的非空区段；每种资源只缓存少量位置，不持有区块引用。 */
internal class CursorSurvey {
    private var origin = BlockPos.ZERO
    private var sections = emptyList<BlockPos>().iterator()
    private val found = mutableMapOf<Item, MutableList<BlockPos>>()
    private val predicted = mutableMapOf<BlockState, Item?>()

    fun scan(player: ServerPlayer) {
        val level = player.level()
        if (!sections.hasNext() || player.blockPosition().distSqr(origin) > 144.0) {
            origin = player.blockPosition()
            found.clear()
            sections = buildList {
                for (x in (origin.x - RANGE shr 4)..(origin.x + RANGE shr 4))
                    for (z in (origin.z - RANGE shr 4)..(origin.z + RANGE shr 4))
                        for (y in (origin.y - RANGE shr 4)..(origin.y + RANGE shr 4)) {
                            val base = BlockPos(x shl 4, y shl 4, z shl 4)
                            if (level.isInsideBuildHeight(base)) add(base)
                        }
            }.sortedBy { it.offset(8, 8, 8).distSqr(origin) }.iterator()
        }
        repeat(5) {
            if (!sections.hasNext()) return
            val base = sections.next()
            val chunk = level.chunkSource.getChunkNow(base.x shr 4, base.z shr 4) ?: return@repeat
            val section = chunk.getSection(level.getSectionIndex(base.y))
            if (section.hasOnlyAir()) return@repeat
            for (y in 0..15) for (z in 0..15) for (x in 0..15) {
                val state = section.getBlockState(x, y, z)
                if (state.isAir) continue
                val item = predicted.getOrElseCached(state) ?: continue
                val sites = found.getOrPut(item) { mutableListOf() }
                val distance = player.distanceToSqr(base.x + x + 0.5, base.y + y + 0.5, base.z + z + 0.5)
                if (distance > RANGE_SQR || sites.size == 8 && distance >= sites.last().distToCenterSqr(player.position())) continue
                val pos = base.offset(x, y, z)
                sites.add(pos)
                sites.sortBy { it.distToCenterSqr(player.position()) }
                if (sites.size > 8) sites.removeAt(8)
            }
            return
        }
    }

    private fun MutableMap<BlockState, Item?>.getOrElseCached(state: BlockState): Item? {
        if (containsKey(state)) return get(state)
        val item = resource(state)
        put(state, item)
        return item
    }

    data class Site(val pos: BlockPos, val state: BlockState, val tool: Item, val ticks: Int)

    fun candidates(player: ServerPlayer, ignored: Set<BlockPos>): Map<Item, Site> = buildMap {
        if (!player.mayBuild()) return@buildMap
        val equivalent = EquivalentTools.enabled(player)
        for ((item, positions) in found) {
            for (pos in positions) {
                if (pos in ignored || !accessible(player, pos)) continue
                val state = player.level().getBlockState(pos)
                if (resource(state) !== item) continue
                val tool = tool(player.inventory.nonEquipmentItems, state, item, equivalent) ?: break
                val hardness = state.getDestroySpeed(player.level(), pos)
                if (hardness < 0) continue
                val ticks = ceil(30.0 * hardness / EquivalentTools.speed(tool, state, equivalent).coerceAtLeast(0.1f)).toInt()
                put(item, Site(pos, state, tool.item, ticks.coerceAtLeast(4)))
                break
            }
        }
    }

    fun mine(player: ServerPlayer, site: Site, item: Item): Boolean {
        val level = player.level()
        val pos = site.pos
        if (!accessible(player, pos) || level.getBlockState(pos) !== site.state) return false
        val state = site.state
        val tool = tool(player.inventory.nonEquipmentItems, state, item, EquivalentTools.enabled(player)) ?: return false
        if (tool.item !== site.tool || !tool.canDestroyBlock(state, level, pos, player)) return false
        if (!PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, null)) {
            PlayerBlockBreakEvents.CANCELED.invoker().onBlockBreakCanceled(level, player, pos, state, null)
            return false
        }
        if (level.getBlockState(pos) !== state) return false
        val before = tool.copy()
        val removed = state.block.playerWillDestroy(level, pos, state, player)
        if (!level.removeBlock(pos, false)) return false
        state.block.destroy(level, pos, removed)
        tool.mineBlock(level, state, pos, player)
        // 用原版战利品表结算，鼠标再去拾取实际掉落物（包括时运等附魔效果）。
        state.block.playerDestroy(level, player, pos, state, null, before)
        // 保留其他模组的事件通知，避免玩家手持工具的连锁效果越过鼠标的单格任务。
        breakingFor = player
        try {
            PlayerBlockBreakEvents.AFTER.invoker().afterBlockBreak(level, player, pos, state, null)
        } finally {
            breakingFor = null
        }
        found[item]?.remove(pos)
        return true
    }

    companion object {
        var breakingFor: ServerPlayer? = null
            private set
        const val RANGE = 32
        const val RANGE_SQR = 1024.0

        private fun accessible(player: ServerPlayer, pos: BlockPos): Boolean {
            val level = player.level()
            return player.mayBuild() && pos.distToCenterSqr(player.position()) <= RANGE_SQR &&
                level.hasChunk(pos.x shr 4, pos.z shr 4) && level.worldBorder.isWithinBounds(pos) &&
                level.players().none { it.blockPosition().below() == pos } && player.mayInteract(level, pos)
        }

        internal fun tool(stacks: List<ItemStack>, state: BlockState, item: Item, equivalent: Boolean = false): ItemStack? {
            var best: ItemStack? = if (state.requiresCorrectToolForDrops()) null else ItemStack.EMPTY
            for (stack in stacks) {
                if (stack.isEmpty || !stack.isDamageableItem) continue
                if (state.requiresCorrectToolForDrops() && !EquivalentTools.correct(stack, state, equivalent)) continue
                if (state.block.asItem() !== item && stack.enchantments.keySet().any { it.`is`(Enchantments.SILK_TOUCH) }) continue
                if (best == null || EquivalentTools.speed(stack, state, equivalent) >
                    EquivalentTools.speed(best, state, equivalent)) best = stack
            }
            return best
        }

        /** 仅预测常见自然资源，绝不把箱子、机器等方块实体当作材料。 */
        internal fun resource(state: BlockState): Item? {
            if (state.hasBlockEntity()) return null
            return when (val block = state.block) {
                Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE -> Items.COAL
                Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE -> Items.RAW_IRON
                Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE -> Items.RAW_COPPER
                Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE -> Items.RAW_GOLD
                Blocks.NETHER_GOLD_ORE -> Items.GOLD_NUGGET
                Blocks.NETHER_QUARTZ_ORE -> Items.QUARTZ
                Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE -> Items.DIAMOND
                Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE -> Items.EMERALD
                Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE -> Items.REDSTONE
                Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE -> Items.LAPIS_LAZULI
                Blocks.STONE -> Items.COBBLESTONE
                Blocks.DEEPSLATE -> Items.COBBLED_DEEPSLATE
                Blocks.GRASS_BLOCK -> Items.DIRT
                Blocks.CLAY -> Items.CLAY_BALL
                Blocks.MELON -> Items.MELON_SLICE
                Blocks.WHEAT -> Items.WHEAT.takeIf { PerkBoostQuery.isMatureCrop(state) }
                Blocks.BEETROOTS -> Items.BEETROOT.takeIf { PerkBoostQuery.isMatureCrop(state) }
                Blocks.CARROTS, Blocks.POTATOES, Blocks.NETHER_WART ->
                    block.asItem().takeIf { PerkBoostQuery.isMatureCrop(state) }
                Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL, Blocks.DIRT, Blocks.PUMPKIN, Blocks.CACTUS,
                Blocks.BAMBOO, Blocks.SUGAR_CANE, Blocks.OBSIDIAN, Blocks.ANCIENT_DEBRIS, Blocks.NETHERRACK,
                Blocks.SOUL_SAND, Blocks.ANDESITE, Blocks.GRANITE, Blocks.DIORITE, Blocks.COBBLESTONE,
                Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM -> block.asItem()
                else -> if (state.`is`(BlockTags.LOGS) || state.`is`(BlockTags.SMALL_FLOWERS) ||
                    state.`is`(BlockTags.WOOL)) block.asItem() else null
            }
        }
    }
}
