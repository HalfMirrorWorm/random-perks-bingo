package com.randomperks.client.render

import com.randomperks.client.render.NavigatorPath.Step
import com.randomperks.game.ClientPerkFlags
import com.randomperks.perk.content.SeekerPerks
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import kotlin.math.floor

/** 沿可站立、留有头部空间的格子广搜。按步数找最近出口，不把隔墙的亮点当作出口。 */
object SurfaceRoute {
    private class Search(val world: ClientLevel, val start: Step) {
        val queue = ArrayDeque<Step>().apply { add(start) }
        val previous = hashMapOf<Step, Step?>(start to null)
        val floors = mutableMapOf<Long, Double>()
        fun expand(): List<Step>? {
            repeat(320) {
                if (queue.isEmpty() || previous.size >= 12000) return emptyList()
                val p = queue.removeFirst()
                val feet = floor(p.y + 0.125).toInt()
                if (world.canSeeSky(BlockPos(p.x, feet + 1, p.z))) {
                    return generateSequence(p) { previous[it] }.toList().asReversed()
                }
                for (dir in Direction.Plane.HORIZONTAL) {
                    val x = p.x + dir.stepX
                    val z = p.z + dir.stepZ
                    if ((x - start.x) * (x - start.x) + (z - start.z) * (z - start.z) > 96 * 96) continue
                    val h = floors.getOrPut(BlockPos.asLong(x, feet, z)) {
                        NavigatorRenderer.findFloor(world, x, z, feet) ?: Double.NaN
                    }
                    if (!h.isFinite() || h - p.y !in -2.0..1.125) continue
                    if (h > p.y + 0.6 && !world.getBlockState(BlockPos(p.x, feet + 2, p.z)).isAir) continue
                    val next = Step(x, h, z)
                    if (next in previous) continue
                    previous[next] = p
                    queue.add(next)
                }
            }
            return null
        }
    }

    private var search: Search? = null
    private var previousLevel: ClientLevel? = null
    private var retry = 0
    var path = emptyList<Step>()
        private set

    fun clear() {
        search = null
        previousLevel = null
        lastFailure = null
        retry = 0
        path = emptyList()
    }

    private var lastFailure: BlockPos? = null

    fun tick(client: Minecraft) {
        val level = client.level
        val player = client.player
        if (level == null || player == null || player.isSpectator || !ClientPerkFlags.has(SeekerPerks.SurfaceRoute.id) ||
            ClientPerkFlags.has(SeekerPerks.Navigator.id) && com.randomperks.game.Exploration.usingAtlas(player) ||
            !level.dimensionType().hasSkyLight() || level.dimensionType().hasCeiling() ||
            level.canSeeSky(player.blockPosition().above())) {
            clear()
            return
        }
        if (previousLevel !== level) clear()
        previousLevel = level
        val pos = player.blockPosition()
        val current = search
        if (current != null && BlockPos(current.start.x, floor(current.start.y).toInt(), current.start.z).distSqr(pos) > 144) {
            clear()
            return
        }
        if (search == null) {
            if (retry-- > 0) return
            val height = NavigatorRenderer.findFloor(level, pos.x, pos.z, pos.y) ?: return
            search = Search(level, Step(pos.x, height, pos.z))
        }
        val result = search?.expand() ?: return
        search = null
        path = result
        retry = if (path.isEmpty()) 60 else 12
        if (path.isNotEmpty()) lastFailure = null
        else if (lastFailure?.let { it.distSqr(pos) < 64.0 } != true) {
            lastFailure = pos
            player.sendOverlayMessage(Component.translatable("random-perks-bingo.field.no_exit"))
        }
    }
}
