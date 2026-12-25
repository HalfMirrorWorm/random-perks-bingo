package com.randomperks.game

import com.randomperks.mixin.LivingEntityJumpVelocityInvoker
import com.randomperks.state.PerkStateManager
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.phys.Vec3
import com.randomperks.recap.RecapService

/**
 * 需要客户端按键配合的主动能力 (通过自定义 C2S 包触发)。
 */
object PerkAbilityService {

    private const val DOUBLE_JUMP_PERK_ID = "swift_double_jump"

    /** "每段离地只允许一次"标记 (落地/重生时复位) */
    private const val DOUBLE_JUMP_USED_KEY = "double_jump_used"

    internal fun doubleJumpBlocked(player: ServerPlayer, state: com.randomperks.state.PlayerPerkState): String? = when {
        player.onGround() -> "air"
        state.memory[DOUBLE_JUMP_USED_KEY] == "1" -> "land"
        player.isInWater || player.isFallFlying || player.vehicle != null -> "inactive"
        else -> null
    }

    /**
     * 处理客户端发来的二段跳请求。
     * 服务端验证: 持有词条 / 在空中 / 未滑翔 / 未骑乘 / 本段离地未用过。
     */
    fun handleDoubleJump(player: ServerPlayer) {
        if (!PerkControls.allowed(player)) return
        if (player.onGround()) {
            clearDoubleJumpUsed(player)
            return
        }
        val state = PerkStateManager.get(player.uuid) ?: return
        if (!state.hasPerk(DOUBLE_JUMP_PERK_ID) || doubleJumpBlocked(player, state) != null) return

        state.memory[DOUBLE_JUMP_USED_KEY] = "1"
        RecapService.recordTrigger(player, DOUBLE_JUMP_PERK_ID)

        // 真正的"再跳一次": 把垂直速度**置为**一次与自身跳跃能力相同的冲量 (置位而非叠加) ——
        // 任何时机按下都得到一致的标准跳跃高度 (与当前下落速度无关), 水平速度保持不变;
        // 冲量随跳跃提升等加成自动变化 (读取的是玩家真实的 getJumpVelocity(), 而不是固定数值)
        val impulse = (player as LivingEntityJumpVelocityInvoker).invokeGetJumpVelocity()
        val velocity = player.deltaMovement
        player.deltaMovement = Vec3(velocity.x, impulse.toDouble(), velocity.z)
        player.syncVelocity = true

        // 反馈 = 脚下"炸开一小股气流"的观感:
        // 音效 = 风弹爆发 (1.21 的 entity.wind_charge.wind_burst), 比烟花音更轻更贴"空中助推";
        // 粒子 = 脚下 cloud burst (服务端生成 → 附近玩家都能看到)
        player.level().playSound(
            null,
            player.x, player.y, player.z,
            SoundEvents.WIND_CHARGE_BURST.value(),
            SoundSource.PLAYERS,
            0.7f,
            1.3f,
        )
        player.level().sendParticles(
            ParticleTypes.CLOUD,
            player.x, player.y + 0.05, player.z,
            10, 0.25, 0.05, 0.25, 0.01,
        )
    }

    /** 复位"每段离地一次"标记 (落地由 PlayerLandingMixin 调用; 重生由词条 onRespawn 调用) */
    fun clearDoubleJumpUsed(player: ServerPlayer) {
        PerkStateManager.get(player.uuid)?.memory?.remove(DOUBLE_JUMP_USED_KEY)
    }

    /**
     * 处理客户端的冲刺请求。
     * 服务端验证: 持有词条 / 在空中 / 未骑乘 / 冷却已结束 (与描述一致, 没有额外限制)。
     */
    fun handleDash(player: ServerPlayer) {
        if (!PerkSession.isEnabled() || !PerkTargets.isActive(player)) return
        val state = PerkStateManager.get(player.uuid) ?: return
        if (!state.hasPerk(DashRules.PERK_ID)) return

        val now = player.level().getServer().tickCount.toLong()
        val readyAt = state.cooldowns[DashRules.PERK_ID] ?: 0L
        val velocity = if (PerkControls.allowed(player)) DashRules.velocityIfReady(player, now, readyAt) else null
        if (velocity == null) {
            // 预测可能和服务器落地、骑乘或冷却状态错开，回传真实剩余时间。
            player.connection.send(DashRules.cooldownPacket(now, readyAt))
            return
        }
        state.cooldowns[DashRules.PERK_ID] = now + DashRules.COOLDOWN_TICKS
        RecapService.recordTrigger(player, DashRules.PERK_ID)
        player.deltaMovement = velocity
        player.syncVelocity = true

        player.level().playSound(
            null, player.x, player.y, player.z,
            SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.8f, 1.4f,
        )
        player.level().sendParticles(
            ParticleTypes.CLOUD,
            player.x, player.y + 0.4, player.z,
            8, 0.25, 0.15, 0.25, 0.02,
        )
    }
}
