package com.randomperks.game

import com.randomperks.roll.PerkRollService
import com.randomperks.state.ChoiceKind
import com.randomperks.state.OfferKind
import com.randomperks.state.PerkStateManager
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import com.randomperks.recap.RecapService

/**
 * "刷新"特质: 重新抽取当前普通三选一的候选。
 *
 * <p>只替换队首的普通机会, 不消耗选择机会; 已有/待选/全局唯一神话仍会被排除,
 * "专精"的流派保底也会正常参与。"蔚蓝"机会刷新后仍然是蓝色候选。
 */
object PerkRefreshService {

    const val PERK_ID = "trait_03"

    fun handle(player: ServerPlayer) {
        if (!PerkSession.isEnabled()) return
        val state = PerkStateManager.get(player.uuid) ?: return
        if (!state.hasPerk(PERK_ID)) return
        if (state.nextChoiceKind() != ChoiceKind.PERK) return
        if (state.currentOffer() == null) return
        if (PerkRefreshCharges.charges(state) <= 0) return

        if (!replaceHead(state)) {
            player.sendSystemMessage(Component.translatable("random-perks-bingo.message.refresh_empty"), true)
            return
        }
        if (PerkRefreshCharges.consume(state)) RecapService.recordTrigger(player, PERK_ID)
        PerkOfferService.handleRequest(player)
    }

    /** 先替换队首释放旧卡，再与首次打开共用同一套保底和下发逻辑。 */
    internal fun replaceHead(state: com.randomperks.state.PlayerPerkState): Boolean {
        val old = state.currentOffer() ?: return false
        var endHigh = false
        val options = when {
            // "蔚蓝"机会: 重抽时仍然只从蓝色词条里选
            state.currentOfferKind() == OfferKind.BLUE -> PerkRollService.rollBlueOptions(
                state,
                extraExcluded = PerkStateManager.globallyOwnedMythicIds(),
            )
            PerkHighRarityOffer.isCurrentHigh(state) -> {
                val high = PerkHighRarityOffer.roll(state, PerkStateManager.globallyOwnedMythicIds())
                if (high.isNotEmpty()) {
                    high
                } else {
                    // 金/红池也用完了: 这次刷新回退普通池, 并结束精选状态
                    endHigh = true
                    PerkRollService.rollOptions(
                        state,
                        extraExcluded = PerkStateManager.globallyOwnedMythicIds(),
                    )
                }
            }
            else -> PerkRollService.rollOptions(
                state,
                extraExcluded = PerkStateManager.globallyOwnedMythicIds(),
            )
        }

        if (options.isEmpty()) return false
        if (endHigh) PerkHighRarityOffer.clearCurrent(state)
        state.pendingOffers[0] = options.map { it.id }
        PerkOfferService.applyGuarantees(state)
        if (state.currentOffer()?.toSet() == old.toSet()) {
            state.pendingOffers[0] = old
            if (endHigh) PerkHighRarityOffer.markCurrent(state)
            return false
        }
        state.closeMenu()
        return true
    }
}
