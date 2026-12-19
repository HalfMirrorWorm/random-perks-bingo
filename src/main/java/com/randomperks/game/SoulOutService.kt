package com.randomperks.game

import com.randomperks.network.PerkNetworking
import com.randomperks.perk.PerkContext
import com.randomperks.server.ServerHolder
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundSource
import net.minecraft.sounds.SoundEvents
import net.minecraft.network.chat.Component

/**
 * "灵魂出窍" (金 · 深掘 · 贮藏) 的服务端逻辑。
 *
 * 参考 FreeCam / 灵魂出窍类 mod 的形态: **身体留在原地**, 灵魂 (视角) 飞出去。
 * - 服务端只记录开始/结束时间; 玩家的实体始终留在原地, 因此身体仍然会被攻击、
 *   会正常受重力影响 (悬空时激活要自己承担摔落风险);
 * - 客户端在灵魂状态下接管相机: 可以自由飞行、穿过方块 (纯客户端, 服务端不需要
 *   移动校验), 同时冻结身体的移动/攻击/使用物品输入;
 * - 每次持续 30 秒, 可使用 3 次; 到时服务端发 SoulOutS2C(false), 客户端相机自动回到身体。
 */
object SoulOutService {

    const val PERK_ID = "delver_soul_out"

    /** 每次灵魂出窍持续时间: 30 秒 */
    private const val DURATION_TICKS = 30 * 20

    internal const val KEY_END = "soul_out_end"

    /** 在 V 界面点击词条时触发 */
    fun activate(ctx: PerkContext) {
        val player = ctx.player
        val state = ctx.state

        val perk = state.ownedPerks.firstOrNull { it.id == PERK_ID } ?: return
        if (state.usesRemaining(perk) <= 0) return
        if (isActive(player)) return

        val server = player.level().getServer()
        val now = server.tickCount.toLong()

        state.memory[KEY_END] = (now + DURATION_TICKS).toString()
        state.consumeUse(perk)
        PerkNetworking.sendSoulOut(player, true)

        player.level().playSound(
            null, player.x, player.y, player.z,
            SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 0.9f, 0.8f,
        )
        (player.level() as? ServerLevel)?.sendParticles(
            ParticleTypes.SOUL,
            player.x, player.y + 0.9, player.z,
            24, 0.35, 0.6, 0.35, 0.02,
        )
        player.sendSystemMessage(Component.translatable("random-perks-bingo.message.soul_out_start"), false)

        // 只刷新词条联动；不要在灵魂开始时下发 PerkListS2C —— 客户端会把它当成
        // "打开 V 界面"，刚关掉的列表会被重新打开，灵魂相机也会因为界面打开而停止移动。
        PerkGrantService.notifyPerkListChanged(player)
    }

    /** 每秒驱动一次: 时间到了就结束 (客户端相机随之归位), 否则在快捷栏上方显示剩余秒数 */
    fun tick(ctx: PerkContext) {
        val end = ctx.state.memory[KEY_END]?.toLongOrNull() ?: return
        val now = ctx.player.level().getServer().tickCount.toLong()
        if (now >= end) {
            end(ctx.player, ctx.state)
            return
        }

        // 剩余秒数向上取整 (剩余 59.2 秒显示 60)
        val seconds = (((end - now) + 19) / 20).toInt()
        ctx.player.sendSystemMessage(
            Component.translatable("random-perks-bingo.message.soul_out_remaining", seconds),
            true,
        )
    }

    /** 玩家断线重连: 补回灵魂状态; 如果离线期间已经到期, 直接结束 */
    fun syncOnJoin(player: ServerPlayer) {
        val state = PerkStateManager.get(player.uuid) ?: return
        if (!state.memory.containsKey(KEY_END)) return

        if (isActive(player)) {
            PerkNetworking.sendSoulOut(player, true)
        } else {
            end(player, state)
        }
    }

    /** 对局重置 / 关闭时调用: 结束所有还在进行中的灵魂出窍 (必须在清空 memory 之前调用) */
    fun clear() {
        val server = ServerHolder.server ?: return
        for (player in server.playerList.players) {
            val state = PerkStateManager.get(player.uuid) ?: continue
            if (state.memory.containsKey(KEY_END)) {
                end(player, state)
            }
        }
    }

    /** 该玩家此刻是否处于灵魂状态 */
    fun isSoul(player: ServerPlayer): Boolean = isActive(player)

    private fun isActive(player: ServerPlayer): Boolean {
        val state = PerkStateManager.get(player.uuid) ?: return false
        val end = state.memory[KEY_END]?.toLongOrNull() ?: return false
        val now = player.level().getServer().tickCount.toLong()
        return now < end
    }

    fun end(player: ServerPlayer, state: PlayerPerkState) {
        if (state.memory.remove(KEY_END) == null) return

        PerkNetworking.sendSoulOut(player, false)

        player.level().playSound(
            null, player.x, player.y, player.z,
            SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 0.7f, 1.25f,
        )
        (player.level() as? ServerLevel)?.sendParticles(
            ParticleTypes.SOUL,
            player.x, player.y + 0.9, player.z,
            16, 0.3, 0.5, 0.3, 0.02,
        )
        player.sendSystemMessage(Component.translatable("random-perks-bingo.message.soul_out_end"), false)
    }
}
