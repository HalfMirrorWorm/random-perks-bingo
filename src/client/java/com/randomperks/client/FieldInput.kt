package com.randomperks.client

import com.mojang.blaze3d.vertex.PoseStack
import com.randomperks.game.ClientPerkFlags
import com.randomperks.game.PerkControls
import com.randomperks.game.PortalService
import com.randomperks.network.PortalShot
import com.randomperks.game.LineBuilding
import com.randomperks.game.Exploration
import com.randomperks.network.AtlasScroll
import com.randomperks.game.MagnetService
import com.randomperks.network.BuildLine
import com.randomperks.network.MagnetAction
import com.randomperks.perk.content.ArtisanPerks
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.client.renderer.rendertype.RenderTypes
import kotlin.math.abs

object FieldInput {
    private data class Drag(val hit: BlockHitResult, val start: BlockPos, val item: Item, val eye: Vec3, val slot: Int)
    private var drag: Drag? = null
    private var preview = emptyList<BlockPos>()
    private var grabbing = false
    private var thrown = false
    private var hint = false
    private var fired = false

    fun clear() {
        grabbing = false
        thrown = false
        hint = false
        fired = false
        drag = null
        preview = emptyList()
    }

    internal fun lineCount() = if (drag != null) preview.size else null
    private var carried = emptyList<BlockPos>()
    private var blocked = false

    private fun carryPreview(mc: Minecraft): List<BlockPos> {
        val p = mc.player ?: return emptyList()
        if (!p.isShiftKeyDown || mc.gui.screen() != null || !PerkControls.allowed(p) ||
            !ClientPerkFlags.has("artisan_carry")) return emptyList()
        val held = com.randomperks.game.CarryService.view(p)
        if (held == 0) return emptyList()
        val hit = mc.hitResult as? BlockHitResult ?: return emptyList()
        if (hit.type != HitResult.Type.BLOCK) return emptyList()
        val at = hit.blockPos.relative(hit.direction)
        val level = p.level()
        fun open(pos: BlockPos) = level.isInsideBuildHeight(pos) && level.worldBorder.isWithinBounds(pos) &&
            level.getBlockState(pos).isAir && !p.boundingBox.intersects(AABB(pos))
        blocked = !open(at)
        if (held > 0) blocked = blocked || !level.getBlockState(at.below()).isFaceSturdy(level, at.below(), Direction.UP)
        if (held != -2 && held != -4) return listOf(at)
        val side = p.direction.opposite.clockWise
        val second = at.relative(side).takeIf(::open) ?: at.relative(side.opposite)
        blocked = blocked || !open(second)
        return listOf(at, second)
    }

    private fun send(action: Int) {
        if (ClientPlayNetworking.canSend(MagnetAction.ID)) ClientPlayNetworking.send(MagnetAction(action))
    }

    private fun canGrab(client: Minecraft): Boolean {
        val player = client.player ?: return false
        return client.gui.screen() == null && PerkControls.allowed(player) &&
            ClientPerkFlags.has(ArtisanPerks.Magnet.id) && MagnetService.marked(player.mainHandItem) &&
            ClientPlayNetworking.canSend(MagnetAction.ID)
    }

    /** 原版已消费选取键的按下事件。只在此次按下时开始抓取，切换到磁力棒不会误触。 */
    @JvmStatic fun pick(client: Minecraft): Boolean {
        if (!canGrab(client)) return false
        if (!grabbing && client.options.keyPickItem.isDown) {
            send(MagnetAction.GRAB)
            grabbing = true
            thrown = false
        }
        return true
    }

    @JvmStatic fun capturing(): Boolean {
        if (!grabbing) return false
        val client = Minecraft.getInstance()
        return client.options.keyPickItem.isDown && canGrab(client)
    }

    @JvmStatic fun gunHeld(): Boolean {
        val mc = Minecraft.getInstance()
        val p = mc.player ?: return false
        return mc.gui.screen() == null && PerkControls.allowed(p) &&
            PortalService.marked(p.mainHandItem)
    }

    private fun shoot(action: Int) {
        if (ClientPerkFlags.has(ArtisanPerks.PortalGun.id) && ClientPlayNetworking.canSend(PortalShot.ID))
            ClientPlayNetworking.send(PortalShot(action))
    }

    @JvmStatic fun attack(): Boolean {
        if (gunHeld()) {
            shoot(PortalShot.BLUE)
            return true
        }
        if (!capturing()) return false
        if (!thrown) send(MagnetAction.THROW)
        thrown = true
        return true
    }
    @JvmStatic fun scroll(amount: Double): Boolean {
        if (amount == 0.0) return false
        val client = Minecraft.getInstance()
        val p = client.player ?: return false
        if (!grabbing && client.gui.screen() == null && p.isShiftKeyDown && Exploration.usingAtlas(p) && PerkControls.allowed(p) &&
            ClientPlayNetworking.canSend(AtlasScroll.ID)) {
            ClientPlayNetworking.send(AtlasScroll(amount > 0))
            return true
        }
        if (!capturing() || thrown) return false
        send(if (amount > 0) MagnetAction.FARTHER else MagnetAction.CLOSER)
        return true
    }

    @JvmStatic fun begin(client: Minecraft): Boolean {
        if (gunHeld()) {
            if (!fired) shoot(if (client.options.keyShift.isDown) PortalShot.CLEAR else PortalShot.ORANGE)
            fired = true
            return true
        }
        if (drag != null || capturing()) return true
        val p = client.player ?: return false
        val level = client.level ?: return false
        if (!ClientPerkFlags.has(ArtisanPerks.LineBuilder.id) || !PerkControls.allowed(p) || !p.mayBuild() ||
            p.isShiftKeyDown || p.isUsingItem ||
            !ClientPlayNetworking.canSend(BuildLine.ID)) return false
        val block = LineBuilding.block(p.mainHandItem) ?: return false
        if (block === Blocks.CRAFTING_TABLE && ClientPerkFlags.has(ArtisanPerks.PortableCrafting.id)) return false
        val hit = client.hitResult as? BlockHitResult ?: return false
        if (hit.type != HitResult.Type.BLOCK) return false
        val base = level.getBlockState(hit.blockPos)
        if (base.hasBlockEntity() || !base.isSolidRender || base.getMenuProvider(level, hit.blockPos) != null) return false
        val pos = hit.blockPos.relative(hit.direction)
        if (!level.getBlockState(pos).isAir) return false
        drag = Drag(hit, pos, p.mainHandItem.item, p.lookAngle, p.inventory.selectedSlot)
        preview = listOf(pos)
        return true
    }

    private fun tick(client: Minecraft) {
        val p = client.player
        val level = client.level
        if (p == null || level == null || client.gui.screen() != null || !PerkControls.allowed(p)) {
            if (grabbing && p != null) send(MagnetAction.DROP)
            clear()
            return
        }
        if (!client.options.keyUse.isDown) fired = false
        val rod = canGrab(client)
        val pickKey = client.options.keyPickItem
        if (rod && !hint) p.sendOverlayMessage(Component.translatable("random-perks-bingo.field.hint",
            pickKey.translatedKeyMessage))
        hint = rod
        if (grabbing && (!rod || !pickKey.isDown)) {
            if (!thrown) send(MagnetAction.DROP)
            grabbing = false
            thrown = false
        }
        val d = drag ?: return
        if (p.mainHandItem.item !== d.item || p.inventory.selectedSlot != d.slot ||
            !p.isWithinBlockInteractionRange(d.start, 1.0) || !ClientPerkFlags.has(ArtisanPerks.LineBuilder.id)) {
            drag = null
            preview = emptyList()
            return
        }
        val direction = p.lookAngle
        val hit = p.pick(LineBuilding.MAX.toDouble(), 1f, false) as BlockHitResult
        val end = when {
            d.eye.dot(direction) > 0.999 -> d.start
            hit.type == HitResult.Type.BLOCK -> hit.blockPos.relative(hit.direction)
            else -> {
                // 准星离开墙面后仍可向空中延伸。先投影到起点所在平面，平行时沿视线延伸。
                val plane = (d.start.y + 0.5 - p.eyeY) / direction.y
                val span = if (abs(direction.y) < 0.01 || plane !in 1.0..32.0) 32.0 else plane
                BlockPos.containing(p.eyePosition.add(direction.scale(span)))
            }
        }
        val line = LineBuilding.line(d.start, end, if (p.isCreative) LineBuilding.MAX else p.mainHandItem.count)
        val axis = Direction.entries[line.axis]
        preview = buildList {
            for (i in 0 until line.count) {
                val pos = d.start.relative(axis, i)
                if (!level.isInsideBuildHeight(pos) || !level.hasChunk(pos.x shr 4, pos.z shr 4) ||
                    !level.worldBorder.isWithinBounds(pos) || !level.getBlockState(pos).isAir ||
                    p.boundingBox.intersects(AABB(pos))) break
                add(pos)
            }
        }
        if (!client.options.keyUse.isDown) {
            val count = preview.size
            drag = null
            preview = emptyList()
            val mode = client.gameMode ?: return
            if (count == 0) return
            val result = mode.useItemOn(p, InteractionHand.MAIN_HAND, d.hit)
            if (!result.consumesAction()) return
            p.swing(InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, true)
            if (count > 1 && ClientPlayNetworking.canSend(BuildLine.ID)) ClientPlayNetworking.send(line.copy(count = count))
        }
    }

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register {
            tick(it)
            carried = if (drag == null) carryPreview(it) else emptyList()
        }
        LevelRenderEvents.COLLECT_SUBMITS.register { context ->
            val cells = preview.ifEmpty { carried }
            val invalid = carried.isNotEmpty() && blocked
            if (cells.isEmpty()) return@register
            val camera = context.levelState().cameraRenderState.pos
            context.submitNodeCollector().submitCustomGeometry(PoseStack(), RenderTypes.debugQuads()) { _, v ->
                for (cell in cells) {
                    val base = Vec3.atCenterOf(cell).subtract(camera)
                    val half = 0.475
                    fun corner(mask: Int) {
                        fun d(bit: Int) = if (mask and bit == 0) -half else half
                        v.addVertex((base.x + d(1)).toFloat(), (base.y + d(2)).toFloat(), (base.z + d(4)).toFloat())
                            .setColor(if (invalid) 0x58FF675B else 0x465AF0CD)
                    }
                    for (mask in faces) corner(mask)
                }
            }
        }
    }
    private val faces = intArrayOf(0,2,3,1, 4,5,7,6, 0,1,5,4, 2,6,7,3, 0,4,6,2, 1,3,7,5)
}
