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
        if (target == null) {
            signals.remove(player.uuid)
            player.sendSystemMessage(Component.translatable("random-perks-bingo.extra.none"), true)
        } else {
            val signal = Signal(player.level(), target, scan.block, player.level().gameTime + 200)
            signals[player.uuid] = signal
            point(player, signal)
        }
        RecapService.recordTrigger(player, DelverPerks.Prospector.id)
    }

    private data class Signal(val level: Level, val pos: BlockPos, val block: Block, val until: Long)
    private val signals = mutableMapOf<UUID, Signal>()
    private fun point(p: ServerPlayer, s: Signal) {
        val dir = heading(s.pos.x + 0.5 - p.x, s.pos.z + 0.5 - p.z)
        val dy = s.pos.y - p.blockY
        p.sendSystemMessage(Component.translatable("random-perks-bingo.extra.vein", s.block.name,
            Component.translatable("random-perks-bingo.extra.$dir"),
            sqrt(s.pos.distToCenterSqr(p.position())).roundToInt(), if (dy > 0) "+$dy" else dy.toString()), true)
    }

    fun register() {
        ServerLifecycleEvents.SERVER_STOPPED.register { clear() }
        ServerPlayerEvents.LEAVE.register { pending.remove(it.uuid); signals.remove(it.uuid) }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (server.tickCount % 20 == 0) signals.entries.removeIf { (id, s) ->
                val p = server.playerList.getPlayer(id)
                if (p == null || !PerkTargets.isActive(p) || p.level() !== s.level || s.level.gameTime >= s.until ||
                    !RiskPerks.has(p, DelverPerks.Prospector.id) || !s.level.hasChunk(s.pos.x shr 4, s.pos.z shr 4) ||
                    family(s.level.getBlockState(s.pos).block) != family(s.block)) true
                else { point(p, s); false }
            }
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
    fun clear() { pending.clear(); signals.clear() }
}
