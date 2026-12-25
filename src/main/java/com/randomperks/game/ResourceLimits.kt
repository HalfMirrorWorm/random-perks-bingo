package com.randomperks.game

import com.mojang.serialization.Codec
import com.randomperks.RandomPerksMod
import com.randomperks.hook.BingoCardAccess
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import java.util.WeakHashMap

/** 限额跟随傀儡持久化。瓜的放置来源跟随区块，不能换人、换工具或重登绕过。 */
object ResourceLimits {
    const val IRON = 8
    private lateinit var hits: AttachmentType<Map<String, Int>>
    private lateinit var planted: AttachmentType<List<Long>>
    private val removed = WeakHashMap<ServerLevel, MutableSet<Long>>()

    fun register() {
        hits = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "iron_hits")) {
            it.persistent(Codec.unboundedMap(Codec.STRING, Codec.INT))
        }
        planted = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "placed_fruit")) {
            it.persistent(Codec.LONG.listOf())
        }
        ServerTickEvents.END_SERVER_TICK.register { removed.clear() }
    }

    private fun round() = BingoCardAccess.current?.gameId?.toString() ?: "free"
    fun used(golem: IronGolem) = golem.getAttached(hits)?.get(round()) ?: 0
    fun record(golem: IronGolem, count: Int) = golem.setAttached(hits, mapOf(round() to count))

    @JvmStatic fun placed(level: ServerLevel, pos: BlockPos, block: Block) {
        if (!::planted.isInitialized || GardenService.fruit(block) == null || level.getBlockState(pos).block !== block) return
        val chunk = level.getChunkAt(pos)
        val cells = chunk.getAttached(planted).orEmpty()
        if (pos.asLong() !in cells) chunk.setAttached(planted, cells + pos.asLong())
    }

    // 方块变更先于 AFTER 回调。只保留一刻的移除记录，避免玩家或鼠标在结算时认错来源。
    @JvmStatic fun changed(level: Level, pos: BlockPos, old: Block, next: Block) {
        if (level !is ServerLevel || old === next || !::planted.isInitialized) return
        if (next === Blocks.PUMPKIN || next === Blocks.MELON) removed[level]?.remove(pos.asLong())
        if (old !== Blocks.PUMPKIN && old !== Blocks.MELON) return
        val chunk = level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) ?: return
        val cells = chunk.getAttached(planted) ?: return
        if (pos.asLong() !in cells) return
        if (cells.size == 1) chunk.removeAttached(planted) else chunk.setAttached(planted, cells - pos.asLong())
        removed.getOrPut(level) { mutableSetOf() }.add(pos.asLong())
    }

    fun placedFruit(level: ServerLevel, pos: BlockPos): Boolean {
        if (!::planted.isInitialized) return false
        if (removed[level]?.contains(pos.asLong()) == true) return true
        val chunk = level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) ?: return false
        return chunk.getAttached(planted)?.contains(pos.asLong()) == true
    }
}
