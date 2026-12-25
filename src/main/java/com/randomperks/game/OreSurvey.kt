package com.randomperks.game

import com.randomperks.perk.content.DelverPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

object OreSurvey {
    private val pending = mutableMapOf<UUID, Scan>()

    fun family(block: Block): String {
        val id = BuiltInRegistries.BLOCK.getKey(block)
        return id.namespace + ":" + id.path.removePrefix("deepslate_")
    }

    fun sample(stack: ItemStack): Block? {
        val block = (stack.item as? BlockItem)?.block ?: return null
        return block.takeIf { it.defaultBlockState().`is`(BlockTags.ORES) }
    }

    /** 只读取已加载区段。先用调色板排除没有目标的区段，再分帧扫描。 */
    class Scan(val level: Level, val origin: BlockPos, val block: Block, val radius: Int) {
        private val kind = family(block)
        private val cache = mutableMapOf<Block, Boolean>()
        private val sections = buildList {
            for (x in (origin.x - radius shr 4)..(origin.x + radius shr 4))
                for (z in (origin.z - radius shr 4)..(origin.z + radius shr 4))
                    for (y in (origin.y - radius shr 4)..(origin.y + radius shr 4)) {
                        val base = BlockPos(x shl 4, y shl 4, z shl 4)
                        if (level.isInsideBuildHeight(base) && base.offset(8, 8, 8).distSqr(origin) <=
                            (radius + 14.0) * (radius + 14.0)) add(base)
                    }
        }.iterator()
        val found = mutableSetOf<BlockPos>()

        fun matches(state: BlockState) = cache.getOrPut(state.block) { family(state.block) == kind }

        fun step(): Boolean {
            var budget = 10
            repeat(48) {
                if (!sections.hasNext()) return true
                val base = sections.next()
                val chunk = level.chunkSource.getChunkNow(base.x shr 4, base.z shr 4) ?: return@repeat
                val section = chunk.getSection(level.getSectionIndex(base.y))
                if (section.hasOnlyAir() || !section.maybeHas(::matches)) return@repeat
                for (y in 0..15) for (z in 0..15) for (x in 0..15) {
                    if (!matches(section.getBlockState(x, y, z))) continue
                    val pos = base.offset(x, y, z)
                    if (pos.distSqr(origin) <= radius * radius) found.add(pos)
                }
                if (--budget == 0) return !sections.hasNext()
            }
            return !sections.hasNext()
        }
    }

    /** 连角相接也视为同一条矿脉，起点已被玩家挖掉。 */
    internal fun otherVein(origin: BlockPos, ores: Set<BlockPos>): Set<BlockPos> {
        val rest = ores.toMutableSet()
        rest.remove(origin)
        val todo = ArrayDeque<BlockPos>()
        todo.add(origin)
        while (todo.isNotEmpty() && rest.isNotEmpty()) {
            val p = todo.removeFirst()
            for (x in -1..1) for (y in -1..1) for (z in -1..1) {
                val next = p.offset(x, y, z)
                if (rest.remove(next)) todo.add(next)
            }
        }
        return rest
    }

    fun locate(player: ServerPlayer, pos: BlockPos, state: BlockState) {
        if (!player.isCreative && PerkBoostQuery.isOreBlock(state) && player.hasCorrectToolForDrops(state)) {
            val old = pending[player.uuid]
            if (old != null && old.level === player.level() && old.matches(state) && old.origin.distSqr(pos) < 64) return
            pending[player.uuid] = Scan(player.level(), pos, state.block, 64)
        }
    }

    internal fun heading(dx: Double, dz: Double) = (atan2(dx, -dz) * 4 / Math.PI).roundToInt().mod(8)

    private fun finish(player: ServerPlayer, scan: Scan) {
        val target = otherVein(scan.origin, scan.found).asSequence().filter {
            scan.level.hasChunk(it.x shr 4, it.z shr 4) && scan.matches(scan.level.getBlockState(it))
        }.minByOrNull { it.distSqr(scan.origin) }
        val prefix = "random-perks-bingo.extra."
        val label = if (target == null) Component.translatable(prefix + "none") else {
            val dir = heading(target.x + 0.5 - player.x, target.z + 0.5 - player.z)
            val dy = target.y - player.blockY
            Component.translatable(prefix + "vein", scan.block.name, Component.translatable(prefix + dir),
                sqrt(target.distToCenterSqr(player.position())).roundToInt(), if (dy > 0) "+$dy" else dy.toString())
        }
        player.sendSystemMessage(label, true)
        RecapService.recordTrigger(player, DelverPerks.Prospector.id)
    }

    fun register() {
        ServerLifecycleEvents.SERVER_STOPPED.register { clear() }
        ServerPlayerEvents.LEAVE.register { pending.remove(it.uuid) }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            pending.entries.removeIf { (id, scan) ->
                val player = server.playerList.getPlayer(id)
                when {
                    player == null || !PerkTargets.isActive(player) || player.level() !== scan.level ||
                        PerkStateManager.get(id)?.hasPerk(DelverPerks.Prospector.id) != true -> true
                    !scan.step() -> false
                    else -> { finish(player, scan); true }
                }
            }
        }
    }

    internal fun scanning(p: ServerPlayer) = pending[p.uuid]?.level === p.level()
    fun clear() = pending.clear()
}
