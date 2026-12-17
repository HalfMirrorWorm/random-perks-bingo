package com.randomperks.game

import com.randomperks.RandomPerksMod
import net.minecraft.network.protocol.game.ClientboundCooldownPacket
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3

/** 客户端预测与服务端结算共用。滑翔中也可冲刺，同一次腾空只受冷却限制。 */
object DashRules {
    const val PERK_ID = "swift_dash"
    const val COOLDOWN_TICKS = 3 * 20L
    private const val SPEED = 0.9

    /** 用独立的原版冷却组同步冲刺，不影响风弹等物品的使用。 */
    @JvmField
    val COOLDOWN_GROUP = Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, PERK_ID)

    internal fun cooldownPacket(now: Long, readyAt: Long): ClientboundCooldownPacket {
        val remaining = (readyAt - now).coerceIn(0L, COOLDOWN_TICKS)
        return ClientboundCooldownPacket(COOLDOWN_GROUP, remaining.toInt())
    }

    fun velocityIfReady(player: Player, now: Long, readyAt: Long): Vec3? =
        velocityIfReady(player.lookAngle, player.onGround(), player.getVehicle() != null, now, readyAt)

    internal fun velocityIfReady(look: Vec3, onGround: Boolean, riding: Boolean, now: Long, readyAt: Long): Vec3? {
        if (onGround || riding || now < readyAt) return null
        return look.scale(SPEED)
    }
}
