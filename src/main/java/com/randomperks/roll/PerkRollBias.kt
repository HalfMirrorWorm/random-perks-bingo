package com.randomperks.roll

import com.randomperks.game.PerkHighRarityOffer
import com.randomperks.game.PerkStreakBonus
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRegistry
import com.randomperks.state.OfferKind
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import com.randomperks.stats.PerkStatsService

/**
 * "专精"特质: 玩家选定一个词条流派后, 之后每次普通三选一都至少包含一个该流派的词条。
 *
 * <p>选择存在 [PlayerPerkState.memory], 随现有词条状态存档持久化,
 * 也会被"逆转时间"的快照一起回退。
 */
object PerkRollBias {

    const val KEY = "roll_bias_archetype"

    fun bias(state: PlayerPerkState): PerkArchetype? {
        val name = state.memory[KEY] ?: return null
        val archetype = runCatching { PerkArchetype.valueOf(name) }.getOrNull() ?: return null
        return archetype.takeIf { it != PerkArchetype.TRAIT }
    }

    fun set(state: PlayerPerkState, archetype: PerkArchetype) {
        state.memory[KEY] = archetype.name
        // 开局普通候选在选择特质前就已生成，积攒的普通机会也要补保底。
        var awaitingHighRoll = PerkHighRarityOffer.isNextPending(state)
        for (index in state.pendingOffers.indices) {
            if (awaitingHighRoll && state.pendingOfferKinds.getOrNull(index) != OfferKind.BLUE) {
                // 精选在打开时才生成。提前补位可能占用该流派最后一个金/红候选。
                awaitingHighRoll = false
                continue
            }
            ensureSpecialization(state, index)
        }
    }

    /** 只替换缺少专精流派的一格，保留其余候选的位置和队列顺序。 */
    internal fun ensureSpecialization(state: PlayerPerkState, index: Int) {
        val chosen = bias(state) ?: return
        if (chosen == PerkExclusion.archetype(state)) return
        if (state.pendingOfferKinds.getOrNull(index) == OfferKind.BLUE) return
        val offer = state.pendingOffers.getOrNull(index) ?: return
        val options = offer.map { PerkRegistry.byId(it) ?: return }
        if (options.isEmpty() || options.any { it.archetype == chosen }) return

        val head = index == 0 && state.currentOffer() != null
        val highOnly = head && PerkHighRarityOffer.isCurrentHigh(state)
        val protectedSlot = if (head) PerkStreakBonus.protectedSlot(state, options) else null
        val slot = options.indices.filter { it != protectedSlot }.randomOrNull() ?: return

        val mythics = PerkStateManager.globallyOwnedMythicIds()
        val replacement = if (highOnly) {
            PerkHighRarityOffer.candidates(state, mythics).filter { it.archetype == chosen }.randomOrNull()
        } else {
            val excluded = PerkRollService.excludedIds(state, mythics)
            PerkRollService.rollSingleOfArchetype(excluded, chosen)
        } ?: return

        state.pendingOffers[index] = offer.toMutableList().also { it[slot] = replacement.id }
        PerkStatsService.recordOffered(listOf(replacement.id))
    }

    fun clear(state: PlayerPerkState) {
        state.memory.remove(KEY)
    }
}
