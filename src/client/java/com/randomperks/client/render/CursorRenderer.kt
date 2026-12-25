package com.randomperks.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import com.randomperks.game.cursor.CursorFlight
import com.randomperks.game.cursor.CursorTask
import com.randomperks.game.cursor.CursorPatrol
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
import com.randomperks.client.render.CursorVisuals.Panel
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 世界空间里的指针，不改变 HUD、准星或准星命中的对象。 */
object CursorRenderer {
    private class Model(val state: ItemStackRenderState, val pose: PoseStack)
    private class Dot(val pose: PoseStack, val opacity: Float)
    private class Pointer(
        val pose: PoseStack, val index: Int, val alpha: Int, val trail: List<Dot>,
        val models: List<Model>, val light: Int, val panel: Panel, val progress: Float, val mining: Boolean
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
                for (model in p.models)
                    model.state.submit(model.pose, collector, p.light, OverlayTexture.NO_OVERLAY, 0)
            }
        }
    }

    private fun extract(context: LevelExtractionContext) {
        val level = context.level()
        val client = Minecraft.getInstance()
        val camera = context.levelState().cameraRenderState
        if (client.gui.hud.isHidden || camera.isPanoramicMode || camera.isFirstPerson && client.player?.isScoping == true) {
            context.levelState().setData(visible, emptyList())
            return
        }
        val partial = camera.cameraEntityPartialTicks
        val time = level.gameTime.toDouble() + partial
        val fx = abs(camera.projectionMatrix.m00().toDouble()).coerceAtLeast(0.001)
        val fy = abs(camera.projectionMatrix.m11().toDouble()).coerceAtLeast(0.001)
        val pointers = mutableListOf<Pointer>()
        fun local(x: Double, y: Double, z: Double): Vec3 {
            val v = camera.orientation.transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
            return Vec3(v.x.toDouble(), v.y.toDouble(), v.z.toDouble())
        }
        fun view(position: Vec3): Vector3f {
            val v = position.subtract(camera.pos)
            return camera.orientation.transformInverse(Vector3f(v.x.toFloat(), v.y.toFloat(), v.z.toFloat()))
        }
        fun visibility(v: Vector3f) = CursorVisuals.visibility(v.x.toDouble(), v.y.toDouble(), -v.z.toDouble(),
            fx, fy, camera.isFirstPerson)
        for (owner in level.players()) {
            val flights = CursorService.view(owner) ?: continue
            if (!owner.isAlive || owner.isSpectator || owner.isInvisible) continue
            val center = owner.getPosition(partial)
            val own = client.player === owner
            val first = own && camera.isFirstPerson && client.cameraEntity === owner
            val light = LightCoordsUtil.getLightCoords(level, owner.blockPosition())
            for ((i, flight) in flights.withIndex()) {
                val angle = i * 2 * PI / CursorFlight.COUNT + time * 0.025
                val side = CursorVisuals.side(i)
                val panel = CursorVisuals.panel(flight, own)
                val making = flight?.task == CursorTask.MAKE || flight?.task == CursorTask.SMELT ||
                    flight?.task == CursorTask.RECYCLE
                val fighting = flight?.task == CursorTask.FIGHT || flight?.task == CursorTask.HUNT
                val carrying = flight?.returning == true && flight.icon > 0
                val docked = first && (making || carrying)
                val home = if (docked) {
                    // 由投影反算视野两侧的停靠点，疾跑和修改视场角不会把配方挤出屏幕。
                    val d = CursorVisuals.DOCK_DEPTH
                    val y = CursorVisuals.row(i) + 0.009 * sin(time * 0.11 + i)
                    camera.pos.add(local(-side * CursorVisuals.DOCK_X * d / fx, y * d / fy, -d))
                } else center.add(cos(angle) * 1.5, owner.bbHeight * 0.75 + i * 0.19, sin(angle) * 1.5)
                val target = flight?.entity?.takeIf { it != 0 }?.let { level.getEntity(it) }
                // 同时攻击同一目标时按槽位从不同方向出击，避免武器叠在一起。
                val attackOffset = if (target != null && fighting) {
                    val a = 2 * PI * i / CursorFlight.COUNT + 0.24 * sin(time * 0.12)
                    local(cos(a) * (target.bbWidth * 0.5 + 0.45), sin(a) * 0.55, 0.24)
                } else Vec3.ZERO
                val to = when {
                    flight == null || target === owner -> home
                    target != null && fighting -> target.getPosition(partial).add(attackOffset)
                        .add(0.0, target.bbHeight * 0.64, 0.0)
                    target != null -> target.getPosition(partial).add(0.0, target.bbHeight + 0.22, 0.0)
                    making -> home
                    else -> flight.destination.add(0.0, 0.58, 0.0)
                }
                fun point(t: Double): Vec3 {
                    val patrol = center.add(CursorPatrol.offset(i, t))
                    if (flight == null) return patrol
                    val u = ((t - flight.start) / flight.travel).coerceIn(0.0, 1.0)
                    val f = when {
                        carrying -> 1 - (u * 1.6).coerceAtMost(1.0)
                        flight.returning -> 1 - u
                        else -> u
                    }
                    val strike = if (!flight.returning && fighting && u >= 1) {
                        val action = ((t - flight.start - flight.travel) / flight.duration.coerceAtLeast(1)).coerceIn(0.0, 1.0)
                        sin(PI * action * action) * 0.81
                    } else 0.0
                    val origin = if (carrying) home.lerp(patrol, CursorVisuals.ease((u - 0.68) / 0.32)) else patrol
                    val arc = if (making) 0.0 else sin(PI * f)
                    return origin.lerp(to, CursorVisuals.ease(f)).subtract(attackOffset.scale(strike))
                        .add(arc * cos(angle), arc * 1.05, arc * sin(angle))
                }

                val at = point(time)
                val v = view(at)
                val alpha = visibility(v)
                if (alpha <= 0.01 || at.distanceToSqr(camera.pos) > 64.0 * 64.0) continue
                val arrived = flight != null && time >= flight.start + flight.travel
                val display = if (arrived) panel else Panel.NONE
                val mining = own && arrived && !flight.returning && flight.duration >= 12 &&
                    (flight.task == CursorTask.MINE || flight.task == CursorTask.GATHER)
                val progress = if ((display != Panel.NONE || mining) && flight != null)
                    ((time - flight.start - flight.travel) / maxOf(1, flight.duration)).coerceIn(0.0, 1.0).toFloat() else 0f
                val depth = -v.z.toDouble()
                val height = CursorVisuals.height(depth, own, flight == null, docked)
                val unit = 2.0 * height / (fy * CursorVisuals.HEIGHT)
                fun poseAt(position: Vec3, z: Double = depth) = PoseStack().apply {
                    translate(position.subtract(camera.pos))
                    rotate(camera.orientation)
                    val scale = (z * unit).toFloat()
                    scale(scale, scale, scale)
                }
                val pose = poseAt(at)
                if (display == Panel.NONE) pose.rotateDegrees(Axis.ZP, (sin(time * 0.08 + i) * 4).toFloat())
                val moving = flight == null || time - flight.start in 0.0..flight.travel.toDouble()
                val trail = if (moving && own && !making) buildList {
                    for (k in 1..4) {
                        val t = time - k * 0.36
                        if (flight != null && t < flight.start) break
                        val prev = point(t)
                        val pv = view(prev)
                        val fade = visibility(pv)
                        if (fade <= 0.01 || prev.distanceToSqr(at) > 12.0) break
                        add(Dot(poseAt(prev, -pv.z.toDouble()), fade.toFloat()))
                    }
                } else emptyList()
                val models = mutableListOf<Model>()
                fun model(id: Int, x: Float, y: Float, size: Float, tilt: Float = 0f) {
                    if (id <= 0 || size < 0.3f || alpha <= 0.10) return
                    val state = ItemStackRenderState()
                    client.itemModelResolver.updateForLiving(state, ItemStack(Item.byId(id)), ItemDisplayContext.NONE, owner)
                    val lift = size * 0.55
                    val ratio = CursorVisuals.depthRatio(unit, lift)
                    val transform = poseAt(at).apply {
                        translate(CursorVisuals.align(x.toDouble(), v.x / depth, lift, ratio),
                            CursorVisuals.align(y.toDouble(), v.y / depth, lift, ratio), lift)
                        if (tilt != 0f) rotateDegrees(Axis.ZP, tilt)
                        val s = (size * alpha * ratio).toFloat()
                        scale(s, s, s)
                    }
                    models.add(Model(state, transform))
                }
                if (flight != null && display != Panel.NONE) {
                    val grid = display == Panel.RECIPE
                    val inputs = if (flight.grid.isEmpty()) listOf(flight.icon) else flight.grid
                    for ((slot, id) in inputs.withIndex()) {
                        if (id <= 0) continue
                        val enter = CursorVisuals.ease(progress * 6.0 - slot * 0.13).toFloat()
                        val x = if (grid) 20f + (slot % 3 - 1) * 7f * side else 16f
                        val y = if (grid) (1 - slot / 3) * 7f else 0f
                        model(id, side * x, y, (if (grid) 6f else 10f) * enter)
                    }
                    model(flight.product, side * (if (grid) 46f else 38f), 0f, 12f)
                } else if (flight != null && own && (!making || carrying)) {
                    val tilt = when {
                        carrying -> 0f
                        fighting -> (sin(time * 0.72) * 58).toFloat()
                        else -> (sin(time * 0.60) * 24).toFloat()
                    }
                    val icon = if (mining && flight.icon == 0) flight.product else flight.icon
                    model(icon, side * 13f, -2f, if (carrying) 13f else 10f, if (flight.icon == 0) 0f else tilt)
                }
                pointers.add(Pointer(pose, i, (255 * alpha * if (own) 1.0 else 0.79).toInt(), trail,
                    models, if (docked) LightCoordsUtil.FULL_BRIGHT else light, display, progress, mining))
            }
        }
        context.levelState().setData(visible, pointers)
    }

    private fun draw(buffer: VertexConsumer, p: Pointer) {
        val color = CursorVisuals.colors[p.index]
        for ((i, dot) in p.trail.withIndex()) {
            val r = (4 - i) * 0.47f
            val argb = (((130 - i * 27) * dot.opacity).toInt() shl 24) or color
            fun vertex(x: Float, y: Float) { buffer.addVertex(dot.pose.last(), x, y, 0f).setColor(argb) }
            vertex(-r, 0f); vertex(0f, -r); vertex(r, 0f); vertex(0f, r)
        }
        if (p.panel != Panel.NONE) drawPanel(buffer, p.pose, p.index, p.panel, p.progress, p.alpha)
        if (p.mining) {
            fun bar(left: Float, right: Float, z: Float, rgb: Int) {
                fun v(x: Float, y: Float) {
                    buffer.addVertex(p.pose.last(), x, y, z).setColor((p.alpha shl 24) or rgb)
                }
                v(left, -14f); v(right, -14f); v(right, -12f); v(left, -12f)
            }
            bar(-8f, 8f, -0.04f, 0x111827)
            if (p.progress > 0f) bar(-8f, -8f + 16 * p.progress, 0f, color)
        }
        CursorSprite.draw(buffer, p.pose, p.index, p.alpha)
    }

    private fun drawPanel(buffer: VertexConsumer, pose: PoseStack, index: Int, panel: Panel, progress: Float, alpha: Int) {
        val side = CursorVisuals.side(index)
        val grid = panel == Panel.RECIPE
        val accent = if (panel == Panel.FURNACE) 0xFFAB48 else CursorVisuals.colors[index]
        val out = if (grid) 46f else 38f
        val half = if (grid) 12f else 8f
        fun rect(l: Float, b: Float, r: Float, t: Float, z: Float, rgb: Int) {
            val argb = (alpha shl 24) or rgb
            fun v(x: Float, y: Float) { buffer.addVertex(pose.last(), x, y, z * 0.06f).setColor(argb) }
            val left = if (side > 0) l else -r
            val right = if (side > 0) r else -l
            v(left, b); v(right, b); v(right, t); v(left, t)
        }
        rect(8f, -half - 4, out + 9, half, -1f, 0x111827)
        if (grid) {
            for (i in 0..8) {
                val x = 20f + (i % 3 - 1) * 7
                val y = (1 - i / 3) * 7f
                rect(x - 3.2f, y - 3.2f, x + 3.2f, y + 3.2f, -0.4f, 0x344357)
            }
        } else rect(9f, -6f, 23f, 6f, -0.4f, 0x344357)
        rect(out - 7, -7f, out + 7, 7f, -0.4f, 0x344357)
        val mid = out - 10.5f
        for (j in -2..2) {
            val x = mid - abs(j)
            rect(x, j - 0.5f, x + 1.7f, j + 0.5f, 0f, accent)
        }
        rect(9f, -half - 2, out + 7, -half, -0.4f, 0x344357)
        if (progress > 0) rect(9f, -half - 2, 9f + (out - 2) * progress, -half, 0f, accent)
    }
}
