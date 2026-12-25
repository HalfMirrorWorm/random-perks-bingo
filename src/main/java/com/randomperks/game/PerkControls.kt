package com.randomperks.game

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player

/** 仅用于玩家主动操控的动作。被动效果、倒计时和清理不受此判定影响。 */
object PerkControls {
    internal fun blocked(active: Boolean, sleeping: Boolean, stunned: Boolean, soul: Boolean): String? = when {
        !active || sleeping -> "inactive"
        stunned -> "stunned"
        soul -> "soul"
        else -> null
    }

    internal fun blocked(p: Player): String? {
        val active = if (p is ServerPlayer) PerkSession.isEnabled() && PerkTargets.isActive(p)
            else p.isAlive && !p.isRemoved && !p.isSpectator
        val soul = if (p is ServerPlayer) SoulOutService.isSoul(p)
            else p.isLocalPlayer && ClientPerkFlags.soulActive
        return blocked(active, p.isSleeping, CombatSkills.stunned(p), soul)
    }

    fun allowed(p: Player) = blocked(p) == null
}
