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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 世界空间里的指针，不改变 HUD、准星或准星命中的对象。 */
object CursorRenderer {
    private val colors = intArrayOf(0x74EAFF, 0xFF94BB, 0xFFE175, 0x84F2B4, 0xC2ABFF)
    private class Ingredient(val model: ItemStackRenderState, val pose: PoseStack)
    private class Pointer(
        val pose: PoseStack, val color: Int, val trail: List<PoseStack>,
        val model: ItemStackRenderState?, val toolPose: PoseStack?, val light: Int,
        val progress: Float, val ingredients: List<Ingredient>, val cooking: Boolean,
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
                for (ingredient in p.ingredients)
                    ingredient.model.submit(ingredient.pose, collector, p.light, OverlayTexture.NO_OVERLAY, 0)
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
                val bob = sin(time * 0.11 + i) * 0.10
                val first = camera.isFirstPerson && client.cameraEntity === owner
                val crafting = flight != null && !flight.returning && (flight.task == CursorTask.MAKE ||
                    flight.task == CursorTask.SMELT || flight.task == CursorTask.RECYCLE)
                val fighting = flight?.task == CursorTask.FIGHT || flight?.task == CursorTask.HUNT
                val side = if (i % 2 == 0) -1.0 else 1.0
                // 来料与成品从两侧交付。转头俯视时仍能看到结果，停工时不遮挡准星。
                val carrying = flight?.returning == true && flight.icon > 0
                val making = flight?.task == CursorTask.MAKE || flight?.task == CursorTask.SMELT ||
                    flight?.task == CursorTask.RECYCLE
                val home = if (first && (i < 2 || crafting || carrying)) {
                    val forward = Vec3.directionFromRotation(camera.xRot, camera.yRot)
                    val right = Vec3.directionFromRotation(0f, camera.yRot + 90f)
                    val up = Vec3.directionFromRotation(camera.xRot - 90f, camera.yRot)
                    val radius = (if (crafting || carrying) 1.18 else 1.40) + 0.06 * cos(angle)
                    camera.pos.add(forward.scale(1.74)).add(right.scale(-side * radius))
                        .add(up.scale(if (crafting || carrying) 0.53 - i * 0.29 + bob else -0.55 + bob))
                } else if (first) {
                    val forward = Vec3.directionFromRotation(0f, camera.yRot)
                    val offset = (i - 3) * 1.2
                    camera.pos.add(forward.scale(-1.1)).add(forward.z * offset, bob, -forward.x * offset)
                } else center.add(cos(angle) * 1.5, owner.bbHeight * 0.75 + i * 0.19 + bob, sin(angle) * 1.5)
                val target = flight?.entity?.takeIf { it != 0 }?.let { level.getEntity(it) }
                val to = when {
                    flight == null || target === owner -> home
                    target != null && fighting -> target.getPosition(partial).add(
                        cos(angle * 3) * 0.72, target.bbHeight * 0.65, sin(angle * 3) * 0.72)
                    target != null -> target.getPosition(partial).add(0.0, target.bbHeight + 0.22, 0.0)
                    crafting || making && carrying -> home
                    else -> flight.destination.add(0.0, 0.58, 0.0)
                }
                fun point(t: Double): Vec3 {
                    val patrol = center.add(CursorPatrol.offset(i, t))
                    if (flight == null) return patrol
                    val u = ((t - flight.start) / flight.travel).coerceIn(0.0, 1.0)
                    val f = if (carrying) 1 - (u * 1.6).coerceAtMost(1.0) else if (flight.returning) 1 - u else u
                    val arc = if (making) 0.0 else sin(PI * f)
                    val strike = if (!flight.returning && fighting && u >= 1) {
                        val action = ((t - flight.start - flight.travel) / flight.duration.coerceAtLeast(1)).coerceIn(0.0, 1.0)
                        sin(PI * action * action) * 0.64
                    } else 0.0
                    val origin = if (carrying) {
                        val exit = ((u - 0.68) / 0.32).coerceIn(0.0, 1.0)
                        home.lerp(patrol, exit * exit * (3 - 2 * exit))
                    } else patrol
                    return origin.lerp(to, f * f * (3 - 2 * f))
                        .add(-strike * cos(angle * 3), 0.0, -strike * sin(angle * 3))
                        .add(arc * cos(angle), arc * 1.25 + f * sin(t * 0.65) * 0.08, arc * sin(angle))
                }
                val at = point(time)
                val distance = at.distanceTo(camera.pos)
                if (distance !in 0.8..64.0) continue
                val scale = (if (first && distance < 2.8) 0.014 else 0.022 + distance * 0.0009).toFloat()
                fun poseAt(position: Vec3) = PoseStack().apply {
                    translate(position.subtract(camera.pos))
                    rotate(camera.orientation)
                    scale(scale, scale, scale)
                }
                val pose = poseAt(at)
                if (!crafting) pose.rotateDegrees(Axis.ZP, (sin(time * 0.08 + i) * 10).toFloat())
                val moving = flight == null || time - flight.start in 0.0..flight.travel.toDouble()
                val trail = if (moving) List(5) { poseAt(point(time - (it + 1) * 0.45)) } else emptyList()
                val icon = if (crafting && flight.product > 0) flight.product else flight?.icon ?: 0
                val model = if (icon > 0) ItemStackRenderState().also {
                    client.itemModelResolver.updateForLiving(it, ItemStack(Item.byId(icon)), ItemDisplayContext.NONE, owner)
                } else null
                val toolPose = if (model == null) null else poseAt(at).apply {
                    translate(10f, -6f, 0.6f)
                    val swing = when {
                        flight?.returning == true || crafting -> 6
                        fighting -> 68
                        else -> 46
                    }
                    rotateDegrees(Axis.ZP, (sin(time * 0.72) * swing).toFloat())
                    val size = if (carrying) 14f else 10f
                    scale(size, size, size)
                }
                val progress = if (crafting)
                    ((time - flight.start - flight.travel) / maxOf(1, flight.duration)).coerceIn(0.0, 1.0).toFloat() else -1f
                val ingredients = mutableListOf<Ingredient>()
                if (flight != null && progress >= 0) {
                    for ((slot, id) in flight.grid.withIndex()) {
                        if (id <= 0) continue
                        val enter = ((progress - slot * 0.045f) * 5f).coerceIn(0f, 1f)
                        if (enter <= 0) continue
                        val portion = ItemStackRenderState()
                        client.itemModelResolver.updateForLiving(portion, ItemStack(Item.byId(id)), ItemDisplayContext.NONE, owner)
                        val transform = poseAt(at).apply {
                            translate((slot % 3 - 1) * 6f + 12f * (1 - enter), 19f - slot / 3 * 6f + 9f * (1 - enter), 4f)
                            scale(5.5f * enter, 5.5f * enter, 5.5f * enter)
                        }
                        ingredients.add(Ingredient(portion, transform))
                    }
                }
                pointers.add(Pointer(pose, colors[i], trail, model, toolPose,
                    LightCoordsUtil.getLightCoords(level, owner.blockPosition()), progress, ingredients,
                    flight?.task == CursorTask.SMELT))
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
        if (p.progress >= 0f) {
            fun rect(l: Float, b: Float, r: Float, t: Float, z: Float, color: Int) {
                fun v(x: Float, y: Float) { buffer.addVertex(p.pose.last(), x, y, z).setColor(color) }
                v(l, b); v(r, b); v(r, t); v(l, t)
            }
            rect(-10f, 3f, 10f, 23f, -1f, 0xDC132033.toInt())
            for (i in 0..8) {
                val x = (i % 3 - 1) * 6f
                val y = 19f - i / 3 * 6f
                rect(x - 2.8f, y - 2.8f, x + 2.8f, y + 2.8f, -0.5f, 0xFF35445B.toInt())
            }
            rect(-10f, -11f, 10f, -9f, 0f, 0xFF142031.toInt())
            rect(-10f, -11f, -10f + 20f * p.progress, -9f, 0.12f,
                if (p.cooking) 0xFFFF9840.toInt() else p.color or 0xFF000000.toInt())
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
