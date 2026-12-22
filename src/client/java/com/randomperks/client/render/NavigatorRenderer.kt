package com.randomperks.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.randomperks.client.net.ClientPerkNetworking
import com.randomperks.client.render.NavigatorPath.Step
import com.randomperks.network.NavigationS2C
import com.randomperks.perk.content.SeekerPerks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.FluidTags
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import kotlin.math.*

/** 地面引导带。逻辑刻只读客户端已加载地形，渲染时只消费不可变路径。 */
object NavigatorRenderer {
    private var destination: NavigationS2C? = null
    private var path = emptyList<Step>()
    private var previous: BlockPos? = null
    private var age = 0

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register { tick(it); SurfaceRoute.tick(it) }
        LevelRenderEvents.COLLECT_SUBMITS.register { render(it) }
    }

    fun clear() {
        destination = null
        path = emptyList()
        previous = null
        age = 0
    }

    fun update(packet: NavigationS2C) {
        clear()
        if (packet.target != null) destination = packet
    }

    private fun tick(client: Minecraft) {
        val packet = destination ?: return
        val player = client.player
        val level = client.level
        if (level == null || player == null || player.isSpectator ||
            !ClientPerkNetworking.hasPerk(SeekerPerks.Navigator.id) ||
            packet.dimension != level.dimension().identifier()) {
            clear()
            return
        }
        val target = packet.target ?: return
        val pos = player.blockPosition()
        if (previous != null && ++age < (if (previous == pos) 16 else 3)) return
        age = 0
        previous = pos

        val samples = mutableMapOf<Long, Double>()
        fun surface(x: Int, z: Int, y: Double): Double? {
            val layer = floor(y + 0.125).toInt()
            val key = BlockPos.asLong(x, layer, z)
            val top = samples.getOrPut(key) { findFloor(level, x, z, layer) ?: Double.NaN }
            return top.takeIf { it.isFinite() }
        }
        val base = surface(pos.x, pos.z, player.y)?.takeIf { it <= player.y + 1.125 }
        path = if (base == null) emptyList() else
            NavigatorPath.plan(Step(pos.x, base, pos.z), target.x, target.z, ::surface)
    }

    private fun dangerous(state: BlockState) = state.fluidState.`is`(FluidTags.LAVA) || when (state.block) {
        Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.CACTUS, Blocks.MAGMA_BLOCK, Blocks.POWDER_SNOW,
        Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE, Blocks.SWEET_BERRY_BUSH -> true
        else -> false
    }

    internal fun findFloor(level: ClientLevel, x: Int, z: Int, feet: Int): Double? {
        if (!level.hasChunk(x shr 4, z shr 4)) return null
        val pos = BlockPos.MutableBlockPos()
        for (y in feet + 1 downTo feet - 3) {
            pos.set(x, y, z)
            val state = level.getBlockState(pos)
            if (state.isAir) continue
            if (dangerous(state)) return null
            val shape = state.getCollisionShape(level, pos)
            val top = when {
                !shape.isEmpty -> shape.max(Direction.Axis.Y, 0.5, 0.5)
                state.fluidState.`is`(FluidTags.WATER) -> state.fluidState.getHeight(level, pos).toDouble()
                else -> continue
            }
            // 同层不同高度的台阶共用采样，具体高度差由路径规划器检查。
            if (top <= 0.0 || top > 1.0) return null
            for (head in y + 1..y + 2) {
                pos.set(x, head, z)
                val above = level.getBlockState(pos)
                if (!above.isAir && (dangerous(above) || !above.getCollisionShape(level, pos).isEmpty)) return null
            }
            return y + top
        }
        return null
    }

    private fun render(context: LevelRenderContext) {
        val route = SurfaceRoute.path
        val surface = route.isNotEmpty()
        val points = if (surface) route else path
        val target = if (surface) route.last().let { BlockPos(it.x, floor(it.y).toInt(), it.z) }
            else destination?.target ?: return
        if (points.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val phase = (System.nanoTime() % 2_000_000_000L) / 2_000_000_000.0
        // 原版半透明、双面、深度测试的 POSITION_COLOR 四边形，墙体可以正常遮挡。
        context.submitNodeCollector().submitCustomGeometry(PoseStack(), RenderTypes.debugQuads()) { _, buffer ->
            for ((i, p) in points.withIndex()) {
                val x = (p.x + 0.5 - camera.x).toFloat()
                val y = (p.y + 0.035 - camera.y).toFloat()
                val z = (p.z + 0.5 - camera.z).toFloat()
                if (p.x == target.x && p.z == target.z) {
                    ring(buffer, x, y, z, phase)
                    continue
                }
                val next = points.getOrNull(i + 1) ?: continue
                val before = points.getOrNull(i - 1) ?: p
                val dx = next.x - before.x
                val dz = next.z - before.z
                val length = hypot(dx.toDouble(), dz.toDouble())
                if (length == 0.0) continue
                val distance = hypot((p.x - target.x).toDouble(), (p.z - target.z).toDouble())
                val pulse = ((1 + cos((distance / 10 + phase) * 2 * PI)) * 0.5).pow(3).toFloat()
                val fade = ((NavigatorPath.LOOK_AHEAD - hypot(x, z)) / 5f).coerceIn(0f, 1f)
                val warm = distance < 5
                val fx = (dx / length).toFloat()
                val fz = (dz / length).toFloat()
                // 暗色外沿在雪地上保持对比，内侧亮带沿行进方向依次点亮。
                fun chevron(span: Float, width: Float, lift: Float, r: Int, g: Int, b: Int, opacity: Int) {
                    fun vertex(side: Float, forward: Float) {
                        buffer.addVertex(x + fx * forward - fz * side, y + lift, z + fz * forward + fx * side)
                            .setColor(r, g, b, (opacity * fade).toInt())
                    }
                    for (wing in 0..1) {
                        val edge = if (wing == 0) -span else span
                        vertex(0f, 0.31f + width)
                        vertex(edge, -0.12f + width)
                        vertex(edge, -0.12f - width)
                        vertex(0f, 0.31f - width)
                    }
                }
                chevron(0.43f, 0.125f, 0f, 6, 38, 48, 170)
                chevron(0.39f, 0.09f, 0.004f, if (warm) 255 else 12, if (warm) 190 else 225,
                    if (warm) 40 else if (surface) 100 else 245, 215)
                chevron(0.35f, 0.05f, 0.008f, 235, 255, 255, (45 + 205 * pulse).toInt())
            }
        }
    }

    private fun ring(buffer: VertexConsumer, x: Float, y: Float, z: Float, phase: Double) {
        val radius = 0.4 + 0.045 * sin(phase * 4 * PI)
        fun point(i: Int, r: Double) {
            val angle = PI * i / 16
            buffer.addVertex(x + (cos(angle) * r).toFloat(), y, z + (sin(angle) * r).toFloat())
                .setColor(255, 207, 61, 235)
        }
        repeat(32) {
            point(it, radius)
            point(it + 1, radius)
            point(it + 1, radius - 0.085)
            point(it, radius - 0.085)
        }
    }
}
