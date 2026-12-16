package com.randomperks.game

import com.randomperks.network.PerkNetworking
import com.randomperks.network.PlayerTargetEntry
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import java.util.UUID

/** 选人和结算共用同一套规则。普通点名词条允许跨维度、选自己或队友。 */
internal object PerkTargets {
    fun openPicker(player: ServerPlayer, purpose: String, noTargetKey: String) {
        val targets = candidates(player)
        if (targets.isEmpty()) {
            player.sendSystemMessage(Component.translatable(noTargetKey), true)
            return
        }
        PerkNetworking.sendActionTargets(player, purpose, targets)
    }

    fun candidates(player: ServerPlayer, enemiesOnly: Boolean = false): List<PlayerTargetEntry> =
        player.level().getServer().playerList.players
            .filter { eligible(player, it, enemiesOnly) }
            .map { PlayerTargetEntry(it.uuid, it.name.string) }

    /** 面板打开后可能死亡、离线或换队，使用当下的玩家状态复核。 */
    fun resolve(player: ServerPlayer, uuid: UUID?, enemiesOnly: Boolean = false): ServerPlayer? {
        val target = uuid?.let { player.level().getServer().playerList.getPlayer(it) }
        if (target != null && eligible(player, target, enemiesOnly)) return target
        player.sendSystemMessage(
            Component.translatableWithFallback(
                "random-perks-bingo.message.target_unavailable",
                "目标已失效，请重新选择。",
            ),
            true,
        )
        return null
    }

    private fun eligible(player: ServerPlayer, target: ServerPlayer, enemiesOnly: Boolean): Boolean {
        if (!isActive(target)) return false
        return !enemiesOnly || isEnemy(player.uuid, player.team?.name, target.uuid, target.team?.name)
    }

    fun isActive(target: ServerPlayer): Boolean =
        isActive(target.isAlive, target.isRemoved, target.isSpectator, target.hasDisconnected())

    internal fun isActive(alive: Boolean, removed: Boolean, spectator: Boolean, disconnected: Boolean): Boolean =
        alive && !removed && !spectator && !disconnected

    /** 未分队时，除自己外的玩家均可作为顺手牵羊的目标。 */
    internal fun isEnemy(sourceId: UUID, sourceTeam: String?, targetId: UUID, targetTeam: String?): Boolean =
        sourceId != targetId && (sourceTeam == null || sourceTeam != targetTeam)
}
