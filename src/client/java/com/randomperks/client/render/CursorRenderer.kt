package com.randomperks.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import com.randomperks.game.cursor.CursorFlight
import com.randomperks.game.cursor.CursorService
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 世界空间里的指针，不改变 HUD、准星或准星命中的对象。 */
object CursorRenderer {
    private val colors = intArrayOf(0x74EAFF, 0xFF94BB, 0xFFE175, 0x84F2B4, 0xC2ABFF)
    private class Pointer(
        val pose: PoseStack, val color: Int, val trail: List<PoseStack>,
        val model: ItemStackRenderState?, val toolPose: PoseStack?, val light: Int,
    )
    private val visible = RenderStateDataKey.create<List<Pointer>>()

    fun register() {
        LevelExtractionEvents.END_EXTRACTION.register { extract(it) }
        LevelRenderEvents.COLLECT_SUBMITS.register { context ->
            val pointers = context.levelState().getData(visible).orEmpty()
            if (pointers.isEmpty()) return@register
            val collector = context.submitNodeCollector()
            collector.submitCustomGeometry(PoseStack(), RenderTypes.debugQuads()) { _, buffer ->
                for (pointer in pointers) draw(buffer, pointer)
            }
            for (p in pointers) {
                p.model?.submit(checkNotNull(p.toolPose), collector, p.light, OverlayTexture.NO_OVERLAY, 0)
            }
        }
    }

    private fun extract(context: LevelExtractionContext) {
        val level = context.level()
        val client = Minecraft.getInstance()
        val camera = context.levelState().cameraRenderState
        val partial = camera.cameraEntityPartialTicks
        val time = level.gameTime.toDouble() + partial
        val pointers = mutableListOf<Pointer>()
        for (owner in level.players()) {
            val flights = CursorService.view(owner) ?: continue
            if (!owner.isAlive || owner.isSpectator || owner.isInvisible) continue
            val center = owner.getPosition(partial)
            for ((i, flight) in flights.withIndex()) {
                val angle = i * 2 * PI / CursorFlight.COUNT + time * 0.025
                val home = center.add(cos(angle) * 1.35, owner.bbHeight + 0.68 + sin(time * 0.11 + i) * 0.13, sin(angle) * 1.35)
                val target = flight?.entity?.takeIf { it != 0 }?.let { level.getEntity(it) }
                val to = when {
                    flight == null || target === owner -> home
                    target != null -> target.getPosition(partial).add(0.0, target.bbHeight + 0.22, 0.0)
                    else -> flight.destination.add(0.0, 0.68, 0.0)
                }
                fun point(t: Double): Vec3 {
                    if (flight == null) return home
                    val u = ((t - flight.start) / flight.travel).coerceIn(0.0, 1.0)
                    val f = if (flight.returning) 1 - u else u
                    val arc = sin(PI * f)
                    return home.lerp(to, f * f * (3 - 2 * f))
                        .add(arc * cos(angle), arc * 1.25 + f * sin(t * 0.65) * 0.08, arc * sin(angle))
                }
                val at = point(time)
                val distance = at.distanceTo(camera.pos)
                if (distance !in 0.8..64.0) continue
                val scale = (0.023 + distance * 0.0009).toFloat()
                fun poseAt(position: Vec3) = PoseStack().apply {
                    translate(position.subtract(camera.pos))
                    rotate(camera.orientation)
                    scale(scale, scale, scale)
                }
                val pose = poseAt(at)
                val moving = flight != null && time - flight.start in 0.0..flight.travel.toDouble()
                val trail = if (moving) List(5) { poseAt(point(time - (it + 1) * 0.45)) } else emptyList()
                val icon = flight?.icon ?: 0
                val model = if (icon > 0) ItemStackRenderState().also {
                    client.itemModelResolver.updateForLiving(it, ItemStack(Item.byId(icon)), ItemDisplayContext.NONE, owner)
                } else null
                val toolPose = if (model == null) null else poseAt(at).apply {
                    translate(10f, -6f, 0.6f)
                    rotateDegrees(Axis.ZP, (sin(time * 0.65) * 16).toFloat())
                    scale(10f, 10f, 10f)
                }
                pointers.add(Pointer(pose, colors[i], trail, model, toolPose,
                    LightCoordsUtil.getLightCoords(level, owner.blockPosition())))
            }
        }
        context.levelState().setData(visible, pointers)
    }

    private fun draw(buffer: VertexConsumer, p: Pointer) {
        for ((i, at) in p.trail.withIndex()) {
            val r = (5 - i) * 0.36f
            val color = ((165 - i * 30) shl 24) or p.color
            fun dot(x: Float, y: Float) { buffer.addVertex(at.last(), x, y, 0f).setColor(color) }
            dot(-r, 0f); dot(0f, -r); dot(r, 0f); dot(0f, r)
        }
        // 两个四边形构成箭头和尾柄，深色外沿、白芯和各自的识别色。
        fun arrow(size: Float, z: Float, color: Int) {
            fun v(x: Float, y: Float) {
                buffer.addVertex(p.pose.last(), x * size, y * size, z).setColor(color)
            }
            v(-5f, 8f); v(-5f, -6f); v(0f, -2f); v(6f, -2f)
            v(-2.8f, -1f); v(0.7f, -8f); v(4.1f, -6.3f); v(0.6f, 0.7f)
        }
        arrow(1.12f, 0f, 0xFF142031.toInt())
        arrow(0.89f, 0.08f, -1)
        arrow(0.64f, 0.16f, 0xFF000000.toInt() or p.color)
    }
}
