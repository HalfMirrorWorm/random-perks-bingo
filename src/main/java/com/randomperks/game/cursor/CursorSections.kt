package com.randomperks.game.cursor

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection

/** 只缓存相对坐标和方块状态，不持有区块。每个维度最多保留 384 个区段，所有持有者共用。 */
object CursorSections {
    private data class Page(val expires: Long, val groups: Map<BlockState, IntArray>)
    private val pages = mutableMapOf<ServerLevel, LinkedHashMap<BlockPos, Page>>()
    private val relevant = mutableMapOf<BlockState, Boolean>()
    fun clear() { pages.clear(); relevant.clear() }

    @JvmStatic fun changed(level: Level, pos: BlockPos) {
        if (level !is ServerLevel || !level.getServer().isSameThread) return
        val cache = pages[level] ?: return
        cache.remove(BlockPos(pos.x and -16, pos.y and -16, pos.z and -16))
    }

    internal fun read(level: ServerLevel, base: BlockPos, section: LevelChunkSection): Map<BlockState, IntArray> {
        val cache = pages.getOrPut(level) { LinkedHashMap(384, 0.75f, true) }
        val old = cache[base]
        if (old != null && old.expires > level.gameTime) return old.groups
        val groups = mutableMapOf<BlockState, it.unimi.dsi.fastutil.ints.IntArrayList>()
        for (i in 0 until 4096) {
            val state = section.getBlockState(i and 15, i shr 8, i shr 4 and 15)
            if (state.isAir || !relevant.getOrPut(state) { CursorSurvey.relevant(state) }) continue
            groups.getOrPut(state) { it.unimi.dsi.fastutil.ints.IntArrayList() }.add(i)
        }
        val result = groups.mapValues { it.value.toIntArray() }
        if (cache.size >= 384) cache.remove(cache.keys.first())
        cache[base] = Page(level.gameTime + 160, result)
        return result
    }
}
