package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.network.ListMode
import com.randomperks.network.PerkNetworking
import com.randomperks.network.PerkOptionData
import com.randomperks.network.PlayerPerkList
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkContext
import com.randomperks.perk.PerkDefinition
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.PerkRegistry
import com.randomperks.perk.content.MythicPerks
import com.randomperks.perk.content.TraitPerks
import com.randomperks.roll.PerkExclusion
import com.randomperks.roll.PerkRollBias
import com.randomperks.roll.PerkRollService
import com.randomperks.state.ChoiceKind
import com.randomperks.state.OfferKind
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import com.randomperks.stats.PerkStatsService
import net.minecraft.server.level.ServerPlayer
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.ChatFormatting

/**
 * 服务端: 三选一的展示与选择处理。
 *
 * 候选在发放机会时已生成并固定 (队列第一个), 重复打开界面不会重新随机。
 */
object PerkOfferService {

    /** 玩家请求打开选择界面 → 严格按获得的先后顺序处理队首 */
    fun handleRequest(player: ServerPlayer) {
        val state = PerkStateManager.getOrCreate(player.uuid)

        // 空组跳过后直接展示下一次机会，不递归调用或重排队列。
        while (true) when (state.nextChoiceKind()) {
            ChoiceKind.TRAIT -> {
                if (sendTraitOffer(player, state)) return
            }
            ChoiceKind.PERK -> {
                // "精选": 把队首普通机会换成 3 个金/红候选 (只兑换一次)。
                // "蔚蓝"机会是固定蓝色候选, 不消耗精选, 精选留给之后的下一次普通机会。
                if (state.currentOffer() != null && state.currentOfferKind() == OfferKind.NORMAL &&
                    PerkHighRarityOffer.isNextPending(state)) {
                    val high = PerkHighRarityOffer.roll(state, PerkStateManager.globallyOwnedMythicIds())
                    if (high.isNotEmpty()) {
                        state.pendingOffers[0] = high.map { it.id }
                        PerkHighRarityOffer.clearNext(state)
                        PerkHighRarityOffer.markCurrent(state)
                    } else {
                        PerkHighRarityOffer.clearNext(state)
                        player.sendSystemMessage(
                            Component.translatable("random-perks-bingo.message.high_offer_empty"),
                            true,
                        )
                    }
                }

                val repaired = repairHead(state)
                if (repaired != Repair.UNCHANGED) {
                    val key = when (repaired) {
                        Repair.REPLACED -> "offer_replaced"
                        Repair.REDUCED -> "offer_reduced"
                        else -> "offer_empty"
                    }
                    player.sendSystemMessage(Component.translatable("random-perks-bingo.message.$key"), false)
                }
                if (repaired == Repair.EMPTY) {
                    state.consumeOffer()
                    PerkHighRarityOffer.clearCurrent(state)
                    PerkStreakBonus.requeueCurrent(state)
                    PerkGrantService.notifyChoices(player)
                    continue
                }
                // 修复失效卡片后再应用专研，避免回放获得的同流派词条误占保底。
                if (state.currentOfferKind() == OfferKind.NORMAL &&
                    (PerkStreakBonus.isPending(state) || PerkStreakBonus.isCurrent(state))) {
                    val current = state.currentOffer().orEmpty().mapNotNull { PerkRegistry.byId(it) }.toMutableList()
                    if (PerkStreakBonus.applyToOffer(state, current)) {
                        state.pendingOffers[0] = current.map { it.id }
                    }
                }
                PerkRollBias.ensureSpecialization(state, 0)
                val options = state.currentOffer().orEmpty().mapNotNull { PerkRegistry.byId(it) }

                PerkNetworking.sendOffer(
                    player,
                    options.map {
                        PerkOptionData(it.id, it.rarity.ordinal, it.archetype.ordinal, it.icon(), it.isOneTime, it.maxUses, it.maxUses)
                    },
                    PerkRefreshCharges.charges(state),
                )
                return
            }
            null -> return
        }
    }

    /** 下发剩余特质列表 (每次特质选择都从 13 条里挑一条, 已拥有的不再出现) */
    private fun sendTraitOffer(player: ServerPlayer, state: PlayerPerkState): Boolean {
        val options = TraitPerks.available(state)
        if (options.isEmpty()) {
            // 特质池已经抽完: 丢掉队首连续的特质机会, 继续后面的机会
            var skipped = 0
            while (state.nextChoiceKind() == ChoiceKind.TRAIT) {
                state.consumeTraitChoice()
                skipped++
            }
            if (skipped > 0) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.trait_pool_empty", skipped),
                    false,
                )
            }
            PerkGrantService.notifyChoices(player)
            return false
        }

        PerkNetworking.sendTraitOffer(
            player,
            options.map {
                PerkOptionData(it.id, it.rarity.ordinal, it.archetype.ordinal, it.icon(), it.isOneTime, it.maxUses, it.maxUses)
            },
        )
        return true
    }

    /** 玩家选择了某个特质 (按 id, 避免界面列表顺序变化导致错位) */
    fun handleTraitPick(player: ServerPlayer, perkId: String) {
        if (!PerkSession.isEnabled()) return
        val state = PerkStateManager.getOrCreate(player.uuid)
        if (state.nextChoiceKind() != ChoiceKind.TRAIT) return

        val perk = PerkRegistry.byId(perkId) ?: return
        if (perk.archetype != PerkArchetype.TRAIT) return
        if (state.hasPerk(perk.id)) return

        PerkStatsService.recordPicked(state, perk.id)
        state.consumeTraitChoice()
        state.ownedPerks.add(perk)
        com.randomperks.recap.RecapService.recordPerkPick(player, perk.id)
        perk.onAcquire(PerkContext(player, state))
        PerkGrantService.notifyPerkListChanged(player)

        val rarityName = Component.translatable("random-perks-bingo.rarity.trait").withStyle(ChatFormatting.GRAY)
        player.sendSystemMessage(
            Component.translatable("random-perks-bingo.message.acquired", rarityName, Component.translatable("random-perks-bingo.perk.${perk.id}.name")),
            false,
        )

        PerkGrantService.notifyChoices(player)
        PerkGrantService.syncAbilities(player)
    }

    /** 玩家选择了第 index 项 */
    fun handlePick(player: ServerPlayer, index: Int) {
        val id = PerkStateManager.get(player.uuid)?.currentOffer()?.getOrNull(index) ?: return
        handlePick(player, id)
    }

    fun handlePick(player: ServerPlayer, perkId: String) {
        val state = PerkStateManager.get(player.uuid) ?: return
        if (perkId !in state.currentOffer().orEmpty()) return
        val perk = PerkRegistry.byId(perkId)
        if (perk == null || !perk.isAvailable() || state.hasPerk(perkId) ||
            (perk.rarity == PerkRarity.MYTHIC && PerkStateManager.isOwnedByAnyone(perkId))) {
            handleRequest(player)
            return
        }

        if (!claimOffer(state, perk)) {
            player.sendSystemMessage(RewindService.unavailableMessage(), true)
            return
        }
        com.randomperks.recap.RecapService.recordPerkPick(player, perk.id)
        perk.onAcquire(PerkContext(player, state))
        // 词条列表已变化: 触发"同流派联动"类词条的即时重算
        PerkGrantService.notifyPerkListChanged(player)
        // "专研"进度: 统计这次选择是否属于选定流派
        PerkStreakBonus.recordPick(player, state, perk)

        // 反馈
        val rarityName = when (perk.rarity) {
            PerkRarity.BLUE -> Component.translatable("random-perks-bingo.rarity.blue").withStyle(ChatFormatting.BLUE)
            PerkRarity.GREEN -> Component.translatable("random-perks-bingo.rarity.green").withStyle(ChatFormatting.GREEN)
            PerkRarity.PURPLE -> Component.translatable("random-perks-bingo.rarity.purple").withStyle(ChatFormatting.LIGHT_PURPLE)
            PerkRarity.GOLD -> Component.translatable("random-perks-bingo.rarity.gold").withStyle(ChatFormatting.GOLD)
            PerkRarity.RED -> Component.translatable("random-perks-bingo.rarity.red").withStyle(ChatFormatting.RED)
            PerkRarity.MYTHIC -> Component.translatable("random-perks-bingo.rarity.mythic").withStyle(ChatFormatting.LIGHT_PURPLE)
            PerkRarity.TRAIT -> Component.translatable("random-perks-bingo.rarity.trait").withStyle(ChatFormatting.GRAY)
        }
        player.sendSystemMessage(
            Component.translatable("random-perks-bingo.message.acquired", rarityName, Component.translatable("random-perks-bingo.perk.${perk.id}.name")),
            false,
        )

        // 金色及以上词条向全服公告 (特质是灰色, 不公告)
        if (perk.rarity == PerkRarity.GOLD || perk.rarity == PerkRarity.RED || perk.rarity == PerkRarity.MYTHIC) {
            val announce = Component.translatable(
                "random-perks-bingo.message.high_rarity_announce",
                player.name,
                rarityName,
                Component.translatable("random-perks-bingo.perk.${perk.id}.name"),
            )
            player.level().getServer().playerList.players.forEach { it.sendSystemMessage(announce, false) }
        }

        PerkGrantService.notifyChoices(player)
        PerkGrantService.syncAbilities(player)
        RandomPerksMod.logger.info(
            "[RandomPerks] {} acquired perk {} ({}), {} choice(s) left",
            player.name.string, perk.id, perk.rarity, state.pendingChoices,
        )
    }

    /** 逆转时间必须立即生效，检查点就绪前保留原候选、保底和待选次数。 */
    internal fun claimOffer(state: PlayerPerkState, perk: PerkDefinition): Boolean {
        if (perk === MythicPerks.TimeRewind && !RewindService.canBegin) return false
        PerkStatsService.recordPicked(state, perk.id)
        state.consumeOffer()
        PerkHighRarityOffer.clearCurrent(state)
        PerkStreakBonus.clearCurrent(state)
        state.ownedPerks.add(perk)
        return true
    }

    // 只缓存能改变卡片或分组的字段，避免定时刷新重复创建物品图标。
    internal data class Member(
        val uuid: java.util.UUID, val name: String, val team: String?,
        val cards: List<Pair<String, Int>>,
    )

    /** 玩家请求查看词条列表 —— 下发**所有在线玩家**的, 客户端用 tab 页切换 */
    fun handleListRequest(player: ServerPlayer, update: Boolean = false) {
        val server = player.level().getServer()
        val state = PerkStateManager.getOrCreate(player.uuid)

        val online = server.playerList.players
        val previous = state.listMembers
        val members = online.map { other ->
            val owner = PerkStateManager.get(other.uuid)
            val cards = owner?.ownedPerks?.map {
                it.id to if (other === player) 0 else owner.usesRemaining(it)
            }.orEmpty()
            Member(other.uuid, other.name.string, other.team?.name, cards)
        }
        if (update && previous == members) {
            updateStatus(player, state)
            return
        }
        val mode = when {
            !update -> ListMode.OPEN
            previous == null || previous.size != members.size ||
                members.indices.any { members[it].uuid != previous[it].uuid } -> ListMode.REPLACE
            else -> ListMode.PATCH
        }
        val players = online.mapIndexedNotNull { index, other ->
            if (mode == ListMode.PATCH && previous?.get(index) == members[index]) return@mapIndexedNotNull null
            val otherState = PerkStateManager.get(other.uuid)

            // 所有词条 (含神话) 对所有人可见
            val visiblePerks = otherState?.ownedPerks ?: emptyList()

            val team = other.team
            // 队伍名在 bingo 里是可翻译文本 (如 bingo.team.red); 直接取 .string 会在服务端
            // 按服务端语言解析成英文, 客户端就永远看到 "Red"。这里把 key 一起发过去,
            // 让客户端按玩家自己的语言显示 (红队 / Red)。
            // 临时队伍的名字是 "队伍：%s" 这种带 1 个参数的形式, 参数也一并带上。
            val teamNameText = team?.displayName?.contents as? TranslatableContents
            val teamNameKey: String
            val teamNameArg: String
            if (teamNameText != null && teamNameText.args.size <= 1) {
                teamNameKey = teamNameText.key
                teamNameArg = teamNameText.args.firstOrNull()?.toString() ?: ""
            } else {
                teamNameKey = ""
                teamNameArg = ""
            }

            PlayerPerkList(
                other.uuid,
                other.name.string,
                visiblePerks.map {
                    PerkOptionData(
                        it.id, it.rarity.ordinal, it.archetype.ordinal, it.icon(), it.isOneTime,
                        it.maxUses,
                        if (it.isOneTime) (otherState?.usesRemaining(it) ?: it.maxUses) else it.maxUses,
                    )
                },
                visiblePerks
                    .filter { otherState != null && it.canActivate(otherState) }
                    .map { it.id },
                team?.name ?: "",
                team?.displayName?.string ?: "",
                teamNameKey,
                teamNameArg,
                team?.color?.orElse(null)?.rgb() ?: 0xFFFFFF,
            )
        }

        if (PerkNetworking.sendPerkList(player, state.totalPending, players, mode)) {
            state.listMembers = members
            if (players.any { it.uuid == player.uuid }) state.listStatus = null
            updateStatus(player, state)
        }
    }

    private fun updateStatus(player: ServerPlayer, state: PlayerPerkState) {
        val next = PerkStatus.snapshot(player)
        val delta = next.changesSince(state.listStatus) ?: return
        if (PerkNetworking.sendStatus(player, delta)) state.listStatus = next
    }

    /**
     * 玩家在 V 界面点击可用词条，按当前状态重新校验。
     *
     * 这里只负责"打开使用流程"(目标选择器 / 装备选择器 / 偷窃目标);
     * 贮藏词条的使用次数由各词条在效果真正生效时通过 [PlayerPerkState.consumeUse] 扣除,
     * 所以中途取消选择不会浪费词条。
     */
    fun handleActivate(player: ServerPlayer, perkId: String) {
        if (!PerkSession.isEnabled()) return

        val state = PerkStateManager.get(player.uuid) ?: return
        val perk = state.ownedPerks.firstOrNull { it.id == perkId } ?: return
        if (!perk.canActivate(state)) return

        perk.onActivate(PerkContext(player, state))
    }

    fun stale(player: ServerPlayer) {
        PerkGrantService.notifyChoices(player)
        player.sendSystemMessage(Component.translatable("random-perks-bingo.message.offer_stale"), true)
    }

    internal enum class Repair { UNCHANGED, REPLACED, REDUCED, EMPTY }

    /** 在展示前统一处理回放、神话被抢、旧存档和可选依赖变化。只修队首，保留后续组。 */
    internal fun repairHead(state: PlayerPerkState): Repair {
        val old = state.currentOffer() ?: return Repair.EMPTY
        val taken = PerkStateManager.globallyOwnedMythicIds()
        val blocked = PerkExclusion.archetype(state)
        val blue = state.currentOfferKind() == OfferKind.BLUE
        val high = PerkHighRarityOffer.isCurrentHigh(state)
        val reserved = PerkRollService.excludedIds(state, taken).toMutableSet()
        val seen = mutableSetOf<String>()
        val slots = old.map { id ->
            PerkRegistry.byId(id)?.takeIf {
                it.isAvailable() && !state.hasPerk(id) && id !in taken && seen.add(id) &&
                    it.archetype != blocked && it.archetype != PerkArchetype.TRAIT &&
                    (!blue || it.rarity == PerkRarity.BLUE) &&
                    (!high || it.rarity == PerkRarity.GOLD || it.rarity == PerkRarity.RED)
            }
        }.toMutableList()
        if (slots.isEmpty()) return Repair.EMPTY
        if (slots.none { it == null }) return Repair.UNCHANGED

        val bias = PerkRollBias.bias(state)?.takeUnless { it == blocked }
        for (i in slots.indices) {
            if (slots[i] != null) continue
            val wantBias = bias != null && slots.none { it?.archetype == bias }
            val pick = if (blue || high) {
                val pool = if (blue) PerkRegistry.all.filter {
                    it.rarity == PerkRarity.BLUE && it.archetype != blocked && it.id !in reserved
                } else PerkHighRarityOffer.candidates(state, reserved)
                val preferred = if (wantBias) pool.filter { it.archetype == bias } else emptyList()
                preferred.randomOrNull() ?: pool.randomOrNull()
            } else {
                val preferred = if (wantBias) PerkRollService.rollSingleOfArchetype(reserved, bias) else null
                preferred ?: PerkRollService.rollSingle(reserved, excludedArchetype = blocked)
            } ?: break
            slots[i] = pick
            reserved.add(pick.id)
        }
        val valid = slots.filterNotNull().toMutableList()
        state.closeMenu()
        if (valid.isEmpty()) return Repair.EMPTY
        state.pendingOffers[0] = valid.map { it.id }
        return if (valid.size == old.size) Repair.REPLACED else Repair.REDUCED
    }

    /** 玩家请求词条百科: 下发全部词条定义 + 已收集标记 */
    fun handleCatalogRequest(player: ServerPlayer) {
        val state = PerkStateManager.getOrCreate(player.uuid)
        PerkNetworking.sendCatalog(
            player,
            state.ownedPerks.map { it.id },
            PerkRegistry.all.map {
                val remaining = if (it.isOneTime && state.hasPerk(it.id)) state.usesRemaining(it) else it.maxUses
                PerkOptionData(it.id, it.rarity.ordinal, it.archetype.ordinal, it.icon(), it.isOneTime, it.maxUses, remaining)
            },
        )
    }
}
