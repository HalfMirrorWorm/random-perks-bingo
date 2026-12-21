package com.randomperks.game

import com.randomperks.network.CrawlStateS2C
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player

/** 只改变原版期望姿势，保留原版碰撞检测和实体姿势同步。 */
object CrawlService {
    const val PERK_ID = "swift_crawl"

    fun compatible(player: Player): Boolean =
        player.isAlive && !player.isSpectator && !player.abilities.flying && !player.isPassenger &&
            !player.isSleeping && !player.isFallFlying && !player.isAutoSpinAttack &&
            !player.isInWater && !player.isInLava

    fun canStart(player: ServerPlayer) =
        player.onGround() && compatible(player) && !SoulOutService.isSoul(player)

    fun register() {
        ServerTickEvents.END_SERVER_TICK.register { server ->
            for (player in server.playerList.players) {
                val state = PerkStateManager.get(player.uuid) ?: continue
                if (state.crawling && (!compatible(player) || !state.hasPerk(PERK_ID) || SoulOutService.isSoul(player))) {
                    stop(player, state)
                }
            }
        }
    }

    fun toggle(player: ServerPlayer) {
        val state = PerkStateManager.get(player.uuid) ?: return
        if (!PerkSession.isEnabled() || !state.hasPerk(PERK_ID)) return
        if (!ServerPlayNetworking.canSend(player, CrawlStateS2C.ID)) return
        if (state.crawling) {
            stop(player, state)
        } else if (canStart(player)) {
            state.crawling = true
            ServerPlayNetworking.send(player, CrawlStateS2C(true))
            RecapService.recordTrigger(player, PERK_ID)
        }
    }

    fun stop(player: ServerPlayer, state: PlayerPerkState) {
        if (!state.crawling) return
        state.crawling = false
        if (ServerPlayNetworking.canSend(player, CrawlStateS2C.ID)) {
            ServerPlayNetworking.send(player, CrawlStateS2C(false))
        }
    }

    @JvmStatic
    fun wantsCrawl(player: Player): Boolean {
        val active = if (player.level().isClientSide) ClientPerkFlags.crawlingPlayer == player.uuid
            else PerkStateManager.get(player.uuid)?.crawling == true
        return active && compatible(player)
    }

    @JvmStatic
    fun overrideable(pose: Pose) = pose == Pose.STANDING || pose == Pose.CROUCHING
}
