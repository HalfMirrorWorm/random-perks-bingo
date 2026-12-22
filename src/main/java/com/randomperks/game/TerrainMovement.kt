package com.randomperks.game

import com.randomperks.perk.content.SwiftPerks
import com.randomperks.state.PerkStateManager
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3

object TerrainMovement {
    private fun owns(player: Player, id: String) = if (player.level().isClientSide)
        player.isLocalPlayer && ClientPerkFlags.has(id)
    else PerkStateManager.get(player.uuid)?.hasPerk(id) == true

    private fun eligible(player: Player) = player.isAlive && !player.isSpectator && !player.isPassenger &&
        !player.abilities.flying && !player.isFallFlying && !player.isSwimming && !player.isSleeping &&
        !player.isAutoSpinAttack && !player.isVisuallyCrawling

    internal fun height(original: Float, sprinting: Boolean) = if (sprinting) maxOf(2f, original) else original

    @JvmStatic
    fun vault(player: Player, vanilla: Float): Float {
        if (!player.isSprinting || !owns(player, SwiftPerks.Vault.id) || !eligible(player)) return vanilla
        return height(vanilla, !player.isShiftKeyDown)
    }

    /** 交给原版梯子逻辑处理上升、碰撞和摔落距离。只探测面前的实心碰撞面。 */
    @JvmStatic
    fun climb(player: Player, jumping: Boolean): Boolean {
        val pressed = if (player is ServerPlayer) player.lastClientInput.jump() else jumping
        if (!pressed || !owns(player, SwiftPerks.Climbing.id) || !eligible(player) || player.isShiftKeyDown) return false
        val forward = Vec3.directionFromRotation(0f, player.yRot).scale(0.16)
        val probe = player.boundingBox.deflate(0.04, 0.12, 0.04).move(forward)
        return player.level().getBlockCollisions(player, probe).any()
    }
}
