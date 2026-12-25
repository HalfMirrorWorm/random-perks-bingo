package com.randomperks.game.cursor

import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity
import net.minecraft.world.level.storage.loot.BuiltInLootTables
import net.minecraft.world.level.storage.loot.LootTable
import net.minecraft.world.phys.Vec3

/** 只读尚未展开的战利品表标识。不开箱、不查内容、不生成战利品。 */
internal class CursorLootGuide {
    data class Hint(val pos: BlockPos, val item: Item)
    private var last: Hint? = null
    private var nextCheck = 0L
    private var nextNotice = 0L

    fun tick(p: ServerPlayer, board: CursorBoard) {
        val level = p.level()
        val now = level.gameTime
        if (now < nextCheck) return
        nextCheck = now + 20
        val hint = nearest(p, board)
        if (hint == null) {
            last = null
            return
        }
        if (hint != last && now >= nextNotice) {
            val pos = hint.pos
            p.sendSystemMessage(Component.translatable("random-perks-bingo.cursor.map_hint",
                ItemStack(hint.item).hoverName, pos.x, pos.y, pos.z), true)
            nextNotice = now + 100
            last = hint
        }
        val start = p.eyePosition.add(0.0, -0.35, 0.0)
        val end = Vec3.atCenterOf(hint.pos).add(0.0, 0.56, 0.0)
        val distance = start.distanceTo(end)
        val count = kotlin.math.ceil(distance).toInt().coerceIn(1, 10)
        for (i in 1..count) {
            val dot = start.lerp(end, i.toDouble() / count)
            level.sendParticles(p, ParticleTypes.END_ROD, true, false, dot.x, dot.y, dot.z, 1, 0.0, 0.0, 0.0, 0.0)
        }
    }

    fun nearest(p: ServerPlayer, board: CursorBoard): Hint? {
        val wanted = mapGoals.filter { item ->
            item in board.goals && board.needed(item) { target ->
                p.inventory.nonEquipmentItems.sumOf { if (it.item === target) it.count else 0 }
            }
        }
        if (wanted.isEmpty()) return null
        val level = p.level()
        val origin = p.blockPosition()
        var best: Hint? = null
        var bestDist = CursorSurvey.RANGE_SQR
        for (x in (origin.x - CursorSurvey.RANGE shr 4)..(origin.x + CursorSurvey.RANGE shr 4)) {
            for (z in (origin.z - CursorSurvey.RANGE shr 4)..(origin.z + CursorSurvey.RANGE shr 4)) {
                val chunk = level.chunkSource.getChunkNow(x, z) ?: continue
                for (block in chunk.blockEntities.values) {
                    if (block !is RandomizableContainerBlockEntity || block.isRemoved) continue
                    val item = sources[block.lootTable] ?: continue
                    if (item !in wanted) continue
                    val pos = block.blockPos
                    val distance = pos.distToCenterSqr(p.position())
                    if (distance > bestDist || !level.worldBorder.isWithinBounds(pos) || !p.mayInteract(level, pos)) continue
                    bestDist = distance
                    best = Hint(pos, item)
                }
            }
        }
        return best
    }

    companion object {
        private val mapGoals by lazy { sources.values.toSet() }
        private val sources: Map<ResourceKey<LootTable>, Item> by lazy {
            mapOf(BuiltInLootTables.SHIPWRECK_MAP to Items.BURIED_TREASURE_MAP,
                BuiltInLootTables.UNDERWATER_RUIN_BIG to Items.BURIED_TREASURE_MAP,
                BuiltInLootTables.UNDERWATER_RUIN_SMALL to Items.BURIED_TREASURE_MAP,
                BuiltInLootTables.ABANDONED_CAMP_COMMON_CHEST to Items.ABANDONED_CAMP_MAP)
        }
    }
}
