package com.randomperks.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import com.randomperks.game.cursor.CursorFlight
import com.randomperks.game.cursor.CursorTask
import com.randomperks.game.cursor.CursorPatrol
import net.minecraft.world.entity.player.Player
import java.util.WeakHashMap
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
    private class Frame(
        val index: Int, val at: Vec3, val view: Vector3f, val bounds: CursorVisuals.Bounds,
        val display: Panel, val elapsed: Double, val detail: Float, val height: Double,
        val mining: Boolean, val docked: Boolean, val delivery: Float
    )
    private class Pointer(
        val pose: PoseStack, val index: Int, val alpha: Int, val trail: List<Dot>,
        val models: List<Model>, val light: Int, val panel: Panel, val progress: Float,
        val detail: Float, val mining: Boolean, val delivery: Float
    )
    private val tracks = WeakHashMap<Player, Array<CursorMotion>>()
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
            tracks.clear()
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
        val forward = local(0.0, 0.0, -1.0)
        val returnArc = local(0.0, 0.21 / fy, 0.0)
        for (owner in level.players()) {
            val flights = CursorService.view(owner)
            if (flights == null || !owner.isAlive || owner.isSpectator || owner.isInvisible) {
                tracks.remove(owner)
                continue
            }
            val motion = tracks.getOrPut(owner) { Array(CursorFlight.COUNT) { CursorMotion() } }
            val center = owner.getPosition(partial)
            val own = client.player === owner
            val first = own && camera.isFirstPerson && client.cameraEntity === owner
            val light = LightCoordsUtil.getLightCoords(level, owner.blockPosition())
            // 只对本人正在处理的方块做屏幕间距修正，保留实际目标的深度和遮挡。
            val jobs = if (own) flights.map { job ->
                if (job == null || job.returning || (job.task != CursorTask.MINE && job.task != CursorTask.GATHER)) null
                else view(job.destination.add(0.0, 0.58, 0.0)).takeIf { it.z < -0.12f }
            } else emptyList()
            fun separate(i: Int, pos: Vec3): Vec3 {
                val here = jobs.getOrNull(i) ?: return pos
                var shift = 0.0
                for (j in jobs.indices) {
                    if (j == i) continue
                    val other = jobs[j] ?: continue
                    val x = here.x / here.z - other.x / other.z
                    val y = here.y / here.z - other.y / other.z
                    shift = maxOf(shift, CursorVisuals.separation(kotlin.math.hypot(x.toDouble(), y.toDouble()) * fy))
                }
                if (shift == 0.0) return pos
                val sector = 2 * PI * i / CursorFlight.COUNT
                val radius = shift * -here.z / fy
                return pos.add(local(cos(sector) * radius, sin(sector) * radius, 0.0))
            }
            val frames = ArrayList<Frame>(flights.size)
            for ((i, flight) in flights.withIndex()) {
                val angle = i * 2 * PI / CursorFlight.COUNT + time * 0.025
                val side = CursorVisuals.side(i)
                val panel = CursorVisuals.panel(flight, own)
                val making = CursorVisuals.making(flight)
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
                    val reach = maxOf(0.55, -view(target.getPosition(partial)).z * 0.06 / fy)
                    local(cos(a) * maxOf(target.bbWidth * 0.5 + 0.45, reach), sin(a) * reach, 0.24)
                } else Vec3.ZERO
                val to = when {
                    flight == null || target === owner -> home
                    target != null && fighting -> target.getPosition(partial).add(attackOffset)
                        .add(0.0, target.bbHeight * 0.64, 0.0)
                    target != null -> target.getPosition(partial).add(0.0, target.bbHeight + 0.22, 0.0)
                    making -> home
                    else -> separate(i, flight.destination.add(0.0, 0.58, 0.0))
                }
                val path = motion[i]
                val at = path.step(time, flight, center, center.add(CursorPatrol.offset(i, time)), home, to,
                    attackOffset, angle, first, camera.pos, forward,
                    if (i < 2) returnArc else returnArc.reverse())
                val v = view(at)
                val alpha = visibility(v)
                if (alpha <= 0.01 || at.distanceToSqr(camera.pos) > 64.0 * 64.0) continue
                val arrived = flight != null && time >= flight.start + flight.travel
                val display = if (arrived && at.distanceToSqr(home) < 0.01) panel else Panel.NONE
                val u = path.travelProgress
                val delivered = if (own && carrying) CursorVisuals.delivery(u) else 0f
                val mining = own && arrived && !flight.returning && flight.duration >= 12 &&
                    (flight.task == CursorTask.MINE || flight.task == CursorTask.GATHER)
                val elapsed = if (flight == null) 0.0 else time - flight.start - flight.travel
                val detail = if (display != Panel.NONE && flight != null) CursorVisuals.detail(elapsed, flight.duration) else 1f
                val depth = -v.z.toDouble()
                val baseHeight = CursorVisuals.height(depth, own, flight == null, false)
                val dock = when {
                    !docked -> 0.0
                    flight?.returning == true -> (if (making) 1.0 else CursorVisuals.ease(u / 0.6)) *
                        (1.0 - CursorVisuals.ease((u - 0.72) / 0.28))
                    else -> CursorVisuals.ease(u)
                }
                val height = if (dock == 0.0) baseHeight else
                    baseHeight + (CursorVisuals.height(depth, own, false, true) - baseHeight) * dock
                val bounds = CursorVisuals.bounds(i, v.x * fy / depth, v.y * fy / depth, height, alpha, display,
                    detail, flight, arrived, carrying && u in 0.52..0.76)
                frames.add(Frame(i, at, v, bounds, display, elapsed, detail, height, mining, docked, delivered))
            }
            // 先算齐同组指针的投影，再决定交叉时的层次，避免让绘制顺序决定谁遮住谁。
            val boxes = frames.map { it.bounds }
            for (frame in frames) {
                val task = flights[frame.index]
                val emphasis = when {
                    task == null -> 0.58
                    task.task == CursorTask.GATHER && !task.returning -> 0.82
                    else -> 1.0
                }
                val alpha = frame.bounds.opacity * frame.bounds.cover(boxes) * emphasis
                if (alpha <= 0.01) continue
                val i = frame.index
                val at = frame.at
                val v = frame.view
                val side = CursorVisuals.side(i)
                val flight = flights[i]
                val path = motion[i]
                val display = frame.display
                val mining = frame.mining
                val delivered = frame.delivery
                val carrying = flight?.returning == true && flight.icon > 0
                val making = CursorVisuals.making(flight)
                val fighting = flight?.task == CursorTask.FIGHT || flight?.task == CursorTask.HUNT
                val progress = if ((display != Panel.NONE || mining) && flight != null)
                    (frame.elapsed / maxOf(1, flight.duration)).coerceIn(0.0, 1.0).toFloat() else 0f
                val depth = -v.z.toDouble()
                val height = frame.height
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
                        val prev = path.past(k * 0.36) ?: break
                        val pv = view(prev)
                        val fade = visibility(pv)
                        if (fade <= 0.01) break
                        val dx = pv.x / pv.z - v.x / v.z
                        val dy = pv.y / pv.z - v.y / v.z
                        val length = kotlin.math.hypot(dx.toDouble(), dy.toDouble()) * fy
                        if (length > 0.30) break
                        val strength = CursorVisuals.ease(length / 0.028) * (1 - CursorVisuals.ease((length - 0.17) / 0.13))
                        if (strength > 0.01) add(Dot(poseAt(prev, -pv.z.toDouble()), (fade * strength * alpha).toFloat()))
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
                    val inputScale = CursorVisuals.inputScale(frame.detail)
                    val inputs = when {
                        inputScale <= 0f -> emptyList()
                        flight.grid.isEmpty() -> listOf(flight.icon)
                        else -> flight.grid
                    }
                    for ((slot, id) in inputs.withIndex()) {
                        if (id <= 0) continue
                        val enter = CursorVisuals.ingredientEntry(frame.elapsed, slot) * inputScale
                        val x = if (grid) 20f + (slot % 3 - 1) * 7f * side else 16f
                        val y = if (grid) (1 - slot / 3) * 7f else 0f
                        model(id, side * x, y, (if (grid) 6f else 10f) * enter)
                    }
                    model(flight.product, side * CursorVisuals.outputX(display, frame.detail), 0f, 12f)
                } else if (flight != null && own && (!making || carrying)) {
                    val tilt = when {
                        carrying -> 0f
                        fighting -> (sin(time * 0.72) * 58).toFloat()
                        else -> (sin(time * 0.60) * 24).toFloat()
                    }
                    val icon = if (mining && flight.icon == 0) flight.product else flight.icon
                    val x = if (carrying) CursorVisuals.CARGO_X else CursorVisuals.TOOL_X
                    model(icon, side * x, -2f, if (carrying) 13f + delivered * 2f else 10f, if (flight.icon == 0) 0f else tilt)
                }
                pointers.add(Pointer(pose, i, (255 * alpha * if (own) 1.0 else 0.79).toInt(), trail,
                    models, if (frame.docked) LightCoordsUtil.FULL_BRIGHT else light, display, progress,
                    frame.detail, mining, delivered))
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
        if (p.panel != Panel.NONE) drawPanel(buffer, p.pose, p.index, p.panel, p.progress, p.alpha, p.detail)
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
        if (p.delivery > 0f) drawDelivery(buffer, p.pose, p.index, p.delivery, p.alpha)
        CursorSprite.draw(buffer, p.pose, p.index, p.alpha)
    }

    private fun drawDelivery(buffer: VertexConsumer, pose: PoseStack, index: Int, pulse: Float, alpha: Int) {
        val side = CursorVisuals.side(index)
        fun glint(x: Float, y: Float, rgb: Int, r: Float) {
            fun v(dx: Float, dy: Float) {
                buffer.addVertex(pose.last(), side * (x + dx * r * pulse), y + dy * r * pulse, 0f)
                    .setColor(((alpha * pulse).toInt() shl 24) or rgb)
            }
            v(-1f, -0.22f); v(1f, -0.22f); v(1f, 0.22f); v(-1f, 0.22f)
            v(-0.22f, -1f); v(0.22f, -1f); v(0.22f, 1f); v(-0.22f, 1f)
        }
        val x = CursorVisuals.CARGO_X
        glint(x + 8f, 6f, 0xFFFFFF, 2.4f)
        glint(x - 8f, 7f, CursorVisuals.colors[index], 1.7f)
        glint(x + 7f, -11f, CursorVisuals.colors[index], 1.5f)
    }

    private fun drawPanel(buffer: VertexConsumer, pose: PoseStack, index: Int, panel: Panel, progress: Float, alpha: Int, detail: Float) {
        val side = CursorVisuals.side(index)
        val grid = panel == Panel.RECIPE
        val accent = if (panel == Panel.FURNACE) 0xFFAB48 else CursorVisuals.colors[index]
        val out = CursorVisuals.outputX(panel, detail)
        val half = if (grid) 8f + 4f * detail else 8f
        val inputScale = CursorVisuals.inputScale(detail)
        fun rect(l: Float, b: Float, r: Float, t: Float, z: Float, rgb: Int) {
            val argb = (alpha shl 24) or rgb
            fun v(x: Float, y: Float) { buffer.addVertex(pose.last(), x, y, z * 0.06f).setColor(argb) }
            val left = if (side > 0) l else -r
            val right = if (side > 0) r else -l
            v(left, b); v(right, b); v(right, t); v(left, t)
        }
        rect(8f, -half - 4, out + 9, half, -1f, 0x111827)
        if (grid && inputScale > 0) {
            for (i in 0..8) {
                val x = 20f + (i % 3 - 1) * 7
                val y = (1 - i / 3) * 7f
                val r = 3.2f * inputScale
                rect(x - r, y - r, x + r, y + r, -0.4f, 0x344357)
            }
        } else if (inputScale > 0f) {
            val r = inputScale * 6f
            rect(16f - r, -r, 16f + r, r, -0.4f, 0x344357)
        }
        rect(out - 7, -7f, out + 7, 7f, -0.4f, 0x344357)
        val mid = out - 10.5f
        val arrow = CursorVisuals.ease((detail - 0.88) / 0.12).toFloat()
        if (arrow > 0f) for (j in -2..2) {
            val x = mid - abs(j) * arrow
            rect(x, (j - 0.5f) * arrow, x + 1.7f * arrow, (j + 0.5f) * arrow, 0f, accent)
        }
        rect(9f, -half - 2, out + 7, -half, -0.4f, 0x344357)
        if (progress > 0) rect(9f, -half - 2, 9f + (out - 2) * progress, -half, 0f, accent)
    }
}
