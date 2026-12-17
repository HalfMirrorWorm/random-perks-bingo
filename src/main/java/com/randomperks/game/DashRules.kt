package com.randomperks.game

import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3

/** 客户端预测与服务端结算共用。滑翔中也可冲刺，同一次腾空只受冷却限制。 */
object DashRules {
    const val PERK_ID = "swift_dash"
    const val COOLDOWN_TICKS = 3 * 20L
    private const val SPEED = 0.9

    fun velocityIfReady(player: Player, now: Long, readyAt: Long): Vec3? =
        velocityIfReady(player.lookAngle, player.onGround(), player.getVehicle() != null, now, readyAt)

    internal fun velocityIfReady(look: Vec3, onGround: Boolean, riding: Boolean, now: Long, readyAt: Long): Vec3? {
        if (onGround || riding || now < readyAt) return null
        return look.scale(SPEED)
    }
}
