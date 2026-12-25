package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.network.NavigationS2C
import com.randomperks.perk.content.SeekerPerks
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.status.ChunkStatus
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 由近及远检查真实结构起点。玩家之间共享区块结果，不持有区块或实体引用。 */
object NavigatorService {
    internal const val RANGE = 1024
    private const val RESCAN = 8
    private const val CACHE_LIMIT = 4096
    private val routes = linkedMapOf<UUID, Route>()
    private val cache = mutableMapOf<ServerLevel, LinkedHashMap<ChunkPos, List<Target>>>()
    private var turn = 0

    internal data class Target(val id: Identifier, val pos: BlockPos) {
        fun name(): Component {
            val path = id.path
            val group = listOf("village", "abandoned_camp", "ruined_portal", "mineshaft", "shipwreck", "ocean_ruin")
                .firstOrNull { path.startsWith(it + "_") } ?: path
            return if (id.namespace == "minecraft")
                Component.translatableWithFallback("random-perks-bingo.structure.$group", path.replace('_', ' '))
            else Component.translatableWithFallback("structure.${id.namespace}.$path", id.toString())
        }
    }

    internal class Search(val origin: BlockPos, private val accept: (Target) -> Boolean = { true }) {
        private val center = ChunkPos.containing(origin)
        private var index = 0
        var best: Target? = null
            private set
        private var limit = RANGE.toDouble()

        fun consider(targets: List<Target>) {
            for (candidate in targets) {
                if (!accept(candidate)) continue
                val distance = sqrt(candidate.pos.distSqr(origin))
                if (distance > limit || (distance == limit && best != null)) continue
                best = candidate
                limit = distance
            }
        }

        fun next(): ChunkPos? {
            // 留出首个结构部件相对起始区块的偏移量，避免在区块边缘过早停下。
            while (index < offsets.size) {
                val (dx, dz) = offsets[index++]
                if ((dx * dx + dz * dz) * 256.0 > (limit + 48) * (limit + 48)) return null
                return ChunkPos(center.x() + dx, center.z() + dz)
            }
            return null
        }
    }

    private val offsets by lazy {
        val radius = RANGE / 16 + 3
        buildList {
            for (x in -radius..radius) for (z in -radius..radius) {
                if (x * x + z * z <= radius * radius) add(x to z)
            }
        }.sortedBy { (x, z) -> x * x + z * z }
    }

    internal class Route(val level: ServerLevel, origin: BlockPos, val group: String? = null,
                         accept: (Target) -> Boolean = { true }) {
        private val visited = mutableMapOf<BlockPos, Long>()
        fun arrive(pos: BlockPos) {
            visited.entries.removeIf { it.value <= level.gameTime }
            visited[pos] = level.gameTime + 1200L
        }
        private val acceptNew: (Target) -> Boolean = { candidate ->
            (visited[candidate.pos] ?: 0L) <= level.gameTime && accept(candidate)
        }
        fun rescan(here: BlockPos) {
            search = Search(here, acceptNew)
            finished = false
            retryAt = 0
        }
        var search = Search(origin, acceptNew)
        val placements by lazy {
            val generator = level.chunkSource.generatorState
            if (group == null) generator.possibleStructureSets().map { it.value().placement() }
            else level.registryAccess().lookupOrThrow(Registries.STRUCTURE).let { registry ->
                registry.registryKeySet().filter { Exploration.group(it.identifier()) == group }
                    .flatMap { generator.getPlacementsForStructure(registry.getOrThrow(it)) }.distinct()
            }
        }
        var finished = false
        var target: Target? = null
        var waiting: CompletableFuture<ChunkAccess?>? = null
        var retryAt = 0
    }

    fun register() {
        ServerPlayerEvents.AFTER_RESPAWN.register { _, player, _ -> routes.remove(player.uuid) }
        ServerPlayerEvents.LEAVE.register { routes.remove(it.uuid) }
        ServerLifecycleEvents.SERVER_STOPPED.register { clear() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            val now = server.tickCount
            if (now % 10 == 0) {
                for (player in server.playerList.players) {
                    if (!enabled(player)) {
                        if (routes.remove(player.uuid) != null) send(player, null)
                        continue
                    }
                    if (Exploration.usingAtlas(player)) continue
                    val route = routes[player.uuid]
                    val here = player.blockPosition()
                    val reached = route?.target?.pos
                    if (route == null || route.level !== player.level() ||
                        route.search.origin.distSqr(here) > 128.0 * 128) {
                        routes[player.uuid] = Route(player.level(), here)
                        send(player, null)
                    } else if (reached != null && reached.distSqr(here) <= 12.0 * 12) {
                        route.arrive(reached)
                        route.target = null
                        route.rescan(here)
                        send(player, null)
                    } else if (route.finished && (if (route.retryAt > 0) now >= route.retryAt
                        else route.search.origin.distSqr(here) >= RESCAN * RESCAN)) {
                        route.rescan(here)
                    }
                }
            }
            if (routes.isEmpty()) return@register
            // 每刻最多推进一个搜索，避免多人同时取得词条时集中加载。
            val active = routes.entries.filter { !it.value.finished && it.value.waiting?.isDone != false }
            if (active.isEmpty()) return@register
            val (uuid, route) = active[Math.floorMod(turn++, active.size)]
            val player = server.playerList.getPlayer(uuid) ?: return@register
            if (player.level() !== route.level || !enabled(player)) return@register
            try {
                advance(route)
                val best = route.search.best
                // 重定位期间保留原路线，避免尚未扫描到旧目标时错误跳向更远的结构。
                if ((route.finished || (route.target == null && best != null)) && best != route.target) {
                    send(player, best)
                    route.target = best
                }
            } catch (e: Exception) {
                RandomPerksMod.logger.warn("[RandomPerks] structure lookup failed", e)
                route.waiting = null
                route.finished = true
                route.retryAt = now + 200
            }
        }
    }

    private fun enabled(player: ServerPlayer) = !player.isSpectator &&
        PerkStateManager.get(player.uuid)?.hasPerk(SeekerPerks.Navigator.id) == true &&
        ServerPlayNetworking.canSend(player, NavigationS2C.ID)

    fun clear() {
        routes.clear()
        cache.clear()
        turn = 0
    }

    fun forget(id: UUID) { routes.remove(id) }

    private fun send(player: ServerPlayer, target: Target?) {
        if (ServerPlayNetworking.canSend(player, NavigationS2C.ID))
            ServerPlayNetworking.send(player, NavigationS2C(player.level().dimension().identifier(), target?.pos))
    }

    internal fun focus(player: ServerPlayer, target: Target?) {
        routes.remove(player.uuid)
        if (enabled(player)) send(player, target)
    }

    internal fun advance(route: Route) {
        val level = route.level
        if (!level.structureManager().shouldGenerateStructures() || level.chunkSource.generatorState.possibleStructureSets().isEmpty()) {
            route.finished = true
            return
        }
        val known = cache.getOrPut(level) { LinkedHashMap(CACHE_LIMIT, 0.75f, true) }
        fun inspect(chunk: ChunkAccess) {
            val structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
            val found = chunk.allStarts.values.mapNotNull { start ->
                if (!start.isValid) return@mapNotNull null
                val pos = start.pieces.firstOrNull()?.boundingBox?.center ?: return@mapNotNull null
                val id = structures.getKey(start.structure) ?: return@mapNotNull null
                if (level.worldBorder.isWithinBounds(pos)) Target(id, pos) else null
            }
            known[chunk.pos] = found
            if (known.size > CACHE_LIMIT) known.remove(known.keys.first())
            route.search.consider(found)
        }
        route.waiting?.let {
            route.waiting = null
            it.getNow(null)?.let(::inspect)
        }
        val source = level.chunkSource
        val generator = source.generatorState
        repeat(96) {
            val pos = route.search.next()
            if (pos == null) {
                route.finished = true
                return
            }
            if (!level.worldBorder.isWithinBounds(pos)) return@repeat
            val saved = known[pos]
            if (saved != null) {
                route.search.consider(saved)
                return@repeat
            }
            val x = pos.x()
            val z = pos.z()
            val loaded = source.getChunkNow(x, z)
            if (loaded != null) {
                inspect(loaded)
                return@repeat
            }
            if (route.placements.none { it.isStructureChunk(generator, x, z) })
                return@repeat
            // 26.3 的 getChunkFuture 在主线程调用会等待。异步入口由原版转发到区块执行器，
            // 只请求 STRUCTURE_STARTS，结果在以后一次服务端 tick 读取。
            route.waiting = CompletableFuture.supplyAsync {
                source.getChunkFuture(x, z, ChunkStatus.STRUCTURE_STARTS, true)
            }.thenCompose { it }.thenApply { it.orElse(null) }
            return
        }
    }

    fun status(player: ServerPlayer): Component {
        if (!ServerPlayNetworking.canSend(player, NavigationS2C.ID))
            return Component.translatable("random-perks-bingo.navigation.update")
        val route = routes[player.uuid]?.takeIf { it.level === player.level() }
        val target = Exploration.focus(player) ?: route?.target ?: return Component.translatable(
            if (route?.finished == true) "random-perks-bingo.navigation.none" else "random-perks-bingo.navigation.search"
        )
        val distance = sqrt(target.pos.distSqr(player.blockPosition())).roundToInt()
        val dy = target.pos.y - player.blockY
        val vertical = if (abs(dy) <= 3) "" else if (dy > 0) " ↑$dy" else " ↓${abs(dy)}"
        return Component.translatable("random-perks-bingo.navigation.target", target.name(), distance, vertical)
    }
}
