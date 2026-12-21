package com.randomperks.game

import com.randomperks.state.PerkStateManager
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Source 风格的水平移动。速度以格/tick 计算，不在玩家状态中另存动量。 */
object BhopRules {
    const val PERK_ID = "swift_bhop"
    private const val DT = 1.0 / 20
    private const val GROUND_ACCEL = 10.0
    private const val AIR_ACCEL = 10.0
    private const val FRICTION = 4.0
    // 按 250 单位/秒对应 5 格/秒换算。空中限制的是沿输入方向的速度分量。
    private const val STOP_SPEED = 100.0 / 50 * DT
    private const val AIR_CAP = 30.0 / 50 * DT
    // 将 MC 移速属性换算为普通方块上原版的稳态步速，保留疾跑和属性加成。
    private const val SPEED_SCALE = 1.0 / (1.0 - 0.6 * 0.91)

    @JvmStatic
    fun active(entity: LivingEntity): Boolean {
        if (entity !is Player) return false
        val owned = if (entity.level().isClientSide) {
            entity.isLocalPlayer && ClientPerkFlags.has(PERK_ID)
        } else {
            PerkStateManager.get(entity.uuid)?.hasPerk(PERK_ID) == true
        }
        return owned && entity.isAlive && !entity.isSpectator && !entity.abilities.flying &&
            !entity.isPassenger && !entity.isSleeping && !entity.isFallFlying && !entity.isAutoSpinAttack &&
            !entity.isInWater && !entity.isInLava && !entity.isInPowderSnow && !entity.onClimbable() &&
            !entity.isVisuallyCrawling && !CrawlService.wantsCrawl(entity)
    }

    @JvmStatic
    fun move(velocity: Vec3, input: Vec3, yaw: Float, speed: Float, onGround: Boolean, slipperiness: Float): Vec3 {
        var x = velocity.x
        var z = velocity.z
        // 原版跳跃冲量在 travel 前写入，此时 onGround 还未随碰撞更新。
        val grounded = onGround && velocity.y <= 0.0
        val grip = if (grounded) ((1.0 - slipperiness) / 0.4).coerceIn(0.0, 1.0) else 1.0
        if (grounded) {
            val horizontal = sqrt(x * x + z * z)
            if (horizontal > 0.0) {
                val loss = max(STOP_SPEED, horizontal) * FRICTION * grip * DT
                val fraction = (1.0 - loss / horizontal).coerceAtLeast(0.0)
                x *= fraction
                z *= fraction
            }
        }

        val magnitude = sqrt(input.x * input.x + input.z * input.z)
        if (magnitude > 1e-6 && speed > 0f) {
            val angle = Math.toRadians(yaw.toDouble())
            val c = cos(angle)
            val s = sin(angle)
            val dirX = (input.x * c - input.z * s) / magnitude
            val dirZ = (input.x * s + input.z * c) / magnitude
            val wish = min(1.0, magnitude) * speed * SPEED_SCALE
            val projection = x * dirX + z * dirZ
            val room = (if (grounded) wish else min(wish, AIR_CAP)) - projection
            if (room > 0.0) {
                // 经典空中加速按未截断的意向速度计算，再受方向上的剩余空间限制。
                val accel = if (grounded) GROUND_ACCEL else AIR_ACCEL
                val gain = min(room, accel * wish * DT * grip)
                x += dirX * gain
                z += dirZ * gain
            }
        }
        return Vec3(x, velocity.y, z)
    }
}
