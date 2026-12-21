package com.randomperks.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import com.randomperks.game.CarryService
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.Mob
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

/** 在玩家身前绘制箱子，只使用外观标记，客户端不接收箱内物品。 */
object CarryRenderer {
    private data class Box(val model: ItemStackRenderState, val poses: PoseStack, val light: Int)
    private val boxes = RenderStateDataKey.create<List<Box>>()

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            if (!client.options.keyUse.isDown || client.gui.screen() != null || client.player == null)
                CarryService.clientPressed = false
            val level = client.level ?: return@register
            for (player in level.players()) {
                val id = CarryService.view(player)
                if (id <= 0) continue
                val mob = level.getEntity(id) as? Mob ?: continue
                if (mob.isAlive && mob.distanceToSqr(player) < 64.0) CarryService.follow(player, mob)
            }
        }
        LevelExtractionEvents.END_EXTRACTION.register { extract(it) }
        LevelRenderEvents.COLLECT_SUBMITS.register { context ->
            for (box in context.levelState().getData(boxes).orEmpty()) {
                box.model.submit(box.poses, context.submitNodeCollector(), box.light, OverlayTexture.NO_OVERLAY, 0)
            }
        }
    }

    private fun extract(context: LevelExtractionContext) {
        val client = Minecraft.getInstance()
        val level = context.level()
        val visible = mutableListOf<Box>()
        val camera = context.levelState().cameraRenderState
        val tick = camera.cameraEntityPartialTicks
        for (player in level.players()) {
            val kind = CarryService.view(player)
            if (kind !in -4..-1 || player.isSpectator || player.isInvisible) continue
            val double = kind == -2 || kind == -4
            val stack = ItemStack(if (kind <= -3) Items.TRAPPED_CHEST else Items.CHEST)
            val model = ItemStackRenderState()
            client.itemModelResolver.updateForLiving(model, stack, ItemDisplayContext.NONE, player)
            val firstPerson = client.cameraEntity === player && camera.isFirstPerson
            val yaw = if (firstPerson) camera.yRot else player.getYRot(tick)
            val light = LightCoordsUtil.getLightCoords(level, player.blockPosition())
            repeat(if (double) 2 else 1) { side ->
                val pose = PoseStack()
                if (firstPerson) {
                    pose.rotateDegrees(Axis.YP, -yaw)
                    pose.rotateDegrees(Axis.XP, camera.xRot)
                    pose.translate(0.0, -0.53, 0.67)
                    pose.rotateDegrees(Axis.XP, -12f)
                } else {
                    val at = player.getPosition(tick).subtract(camera.pos)
                        .add(Vec3.directionFromRotation(0f, yaw).scale(0.72))
                    pose.translate(at.x, at.y + player.eyeHeight * 0.55, at.z)
                    pose.rotateDegrees(Axis.YP, -yaw)
                }
                val scale = if (double) 0.58f else 0.77f
                pose.scale(scale, scale, scale)
                if (double) pose.translate(if (side == 0) -0.45 else 0.45, 0.0, 0.0)
                visible.add(Box(model, pose, light))
            }
        }
        context.levelState().setData(boxes, visible)
    }
}
