package com.randomperks.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.randomperks.game.PortalFace
import com.randomperks.game.PortalService
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 在实际命中面上绘制有深度测试的椭圆门，外圈光弧随时间转动。 */
object PortalRenderer {
    private var faces = emptyList<PortalFace>()
    private var ghost: Pair<PortalFace, Boolean>? = null

    private fun aim(client: net.minecraft.client.Minecraft): Pair<PortalFace, Boolean>? {
        val p = client.player ?: return null
        if (!com.randomperks.client.FieldInput.gunHeld() || p.isShiftKeyDown) return null
        val hit = p.pick(64.0, 1f, false) as? net.minecraft.world.phys.BlockHitResult ?: return null
        if (hit.type != net.minecraft.world.phys.HitResult.Type.BLOCK) return null
        val up = if (hit.direction.axis == net.minecraft.core.Direction.Axis.Y) p.direction else net.minecraft.core.Direction.UP
        val first = PortalFace(hit.blockPos, hit.direction, up, false)
        for (face in listOf(first, first.copy(base = hit.blockPos.relative(up.opposite)))) {
            if (PortalService.usable(p.level(), face) && faces.none { it.overlaps(face) }) return face to true
        }
        return first to false
    }

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            faces = client.player?.let(PortalService::view).orEmpty()
            ghost = aim(client)
        }
        LevelRenderEvents.COLLECT_SUBMITS.register { context ->
            val visible = faces
            val preview = ghost
            if (visible.isEmpty() && preview == null) return@register
            val camera = context.levelState().cameraRenderState.pos
            val phase = (System.nanoTime() % 3_000_000_000L) / 3_000_000_000.0 * PI * 2
            context.submitNodeCollector().submitCustomGeometry(PoseStack(), RenderTypes.debugQuads()) { _, v ->
                if (preview != null) draw(v, preview.first, camera, phase, preview.second)
                for (gate in visible) if (gate.distance(camera) > 0) draw(v, gate, camera, phase)
            }
        }
    }

    private fun draw(v: VertexConsumer, gate: PortalFace, camera: Vec3, phase: Double, preview: Boolean? = null) {
        val center = gate.center.subtract(camera)
        val tint = if (gate.orange) 0xFF791A else 0x1289FF
        val glow = if (gate.orange) 0xFFE79C else 0xA4FCFF
        val core = if (gate.orange) 0x421529 else 0x101439
        fun vertex(angle: Double, radius: Double, depth: Double, color: Int, alpha: Int) {
            val point = center.add(gate.out.scale(depth)).add(gate.across.scale(cos(angle) * radius * 0.49))
                .add(gate.vertical.scale(sin(angle) * radius * 0.98))
            v.addVertex(point.x.toFloat(), point.y.toFloat(), point.z.toFloat()).setColor((alpha shl 24) or color)
        }
        for (i in 0 until 48) {
            val a = i * PI / 24
            val b = (i + 1) * PI / 24
            val intensity = (0.5 + 0.5 * sin(3 * a - 2 * phase))
            fun band(r1: Double, r2: Double, depth: Double, c1: Int, c2: Int, alpha: Int) {
                vertex(a, r1, depth, c1, alpha); vertex(a, r2, depth, c2, alpha)
                vertex(b, r2, depth, c2, alpha); vertex(b, r1, depth, c1, alpha)
            }
            if (preview != null) {
                if (preview || i % 3 != 0) {
                    val color = if (preview) 0x79FFE1 else 0xFF675B
                    band(0.93, 1.0, 0.035, color, color, 205)
                }
                continue
            }
            band(0.0, 0.78, 0.012, 0x08091A, core, 248)
            band(0.78, 0.94, 0.014, core, tint, 248)
            band(0.94, 1.0, 0.016, glow, tint, 255)
            band(1.0, 1.12, 0.018, tint, tint, (35 + 65 * intensity).toInt())
            val wave = 0.63 + 0.09 * sin(2 * a + phase)
            band(wave, wave + 0.03, 0.022, glow, tint, (135 * intensity).toInt())
        }
    }
}
