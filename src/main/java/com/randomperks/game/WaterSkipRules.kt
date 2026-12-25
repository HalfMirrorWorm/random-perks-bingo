package com.randomperks.game

import com.randomperks.perk.content.SwiftPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/** 只改变向下接近水面的垂直速度。既不模拟落地，也不重置二段跳。 */
object WaterSkipRules {
    private const val BOUNCE = 0.32
    private const val MAX_GAP = 0.36

    internal fun eligible(player: Player) = player.isSprinting && !player.isShiftKeyDown && PerkControls.allowed(player) &&
        !player.isSpectator && !player.isPassenger && !player.abilities.flying && !player.isFallFlying &&
        !player.isSwimming && !player.isAutoSpinAttack && !player.isSleeping && !player.isVisuallyCrawling

    private fun surface(level: Level, feet: Vec3): Double? {
        val pos = BlockPos.containing(feet.x, feet.y - MAX_GAP, feet.z)
        if (!level.hasChunk(pos.x shr 4, pos.z shr 4)) return null
        val state = level.getBlockState(pos)
        if (!state.`is`(Blocks.WATER) || !level.getBlockState(pos.above()).isAir) return null
        val top = pos.y + state.fluidState.getHeight(level, pos).toDouble()
        return top.takeIf { feet.y - it in -0.2..MAX_GAP }
    }

    internal fun bounce(velocity: Vec3, gap: Double): Vec3? {
        if (velocity.y !in -0.65..<0.0 || velocity.horizontalDistanceSqr() < 0.01 ||
            gap !in -0.2..MAX_GAP || gap + velocity.y > 0.02) return null
        return Vec3(velocity.x, BOUNCE, velocity.z)
    }

    fun predict(player: Player) {
        if (!ClientPerkFlags.has(SwiftPerks.WaterSkip.id) || !eligible(player) || player.onGround()) return
        val top = surface(player.level(), player.position()) ?: return
        val next = bounce(player.deltaMovement, player.y - top) ?: return
        player.deltaMovement = next
        player.resetFallDistance()
    }

    /** 从原版已接受的位移复核起跳点，避免连续弹跳累计摔落距离，不再发第二次速度包。 */
    @JvmStatic
    fun onMovement(player: ServerPlayer, movement: Vec3) {
        if (abs(movement.y - BOUNCE) > 1e-5 || movement.horizontalDistanceSqr() < 0.0025 ||
            !PerkSession.isEnabled() || !eligible(player) ||
            PerkStateManager.get(player.uuid)?.hasPerk(SwiftPerks.WaterSkip.id) != true) return
        val origin = player.position().subtract(movement)
        val top = surface(player.level(), origin) ?: return
        player.resetFallDistance()
        player.level().playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.PLAYER_SPLASH,
            net.minecraft.sounds.SoundSource.PLAYERS, 0.18f, 1.4f)
        player.level().sendParticles(ParticleTypes.SPLASH, origin.x, top, origin.z, 9, 0.16, 0.03, 0.16, 0.06)
        RecapService.recordTrigger(player, SwiftPerks.WaterSkip.id)
    }
}
