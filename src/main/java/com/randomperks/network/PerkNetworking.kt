package com.randomperks.network

import com.randomperks.RandomPerksMod
import com.randomperks.game.CrawlService
import com.randomperks.game.cursor.CursorOrder
import com.randomperks.game.cursor.CursorService
import com.randomperks.game.PerkAbilityService
import com.randomperks.game.PerkBoostQuery
import com.randomperks.game.PerkOfferService
import com.randomperks.game.PerkRefreshService
import com.randomperks.game.StealService
import com.randomperks.game.WeatherService
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.perk.content.HunterPerks
import com.randomperks.perk.content.MythicPerks
import com.randomperks.perk.content.SeekerPerks
import com.randomperks.perk.content.SummonPerks
import com.randomperks.perk.content.SwiftPerks
import com.randomperks.perk.content.TraitPerks
import com.randomperks.state.ChoiceKind
import com.randomperks.state.PerkStateManager
import com.randomperks.stats.PerkStatsService
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.world.item.ItemStack
import net.minecraft.server.level.ServerPlayer
import java.util.UUID

/**
 * 服务端网络层: 注册 payload 与接收器。
 */
object PerkNetworking {

    /** 必须在 mod 初始化时调用 (PayloadTypeRegistry 只在启动期可注册) */
    fun registerServer() {
        PayloadTypeRegistry.clientboundPlay().register(PerkNotifyS2C.ID, PerkNotifyS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(PerkOfferS2C.ID, PerkOfferS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(TraitOfferS2C.ID, TraitOfferS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(ArchetypePickS2C.ID, ArchetypePickS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(DownsideOpenS2C.ID, DownsideOpenS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(TransmuteOpenS2C.ID, TransmuteOpenS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(PerkListS2C.ID, PerkListS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(PerkStatusS2C.ID, PerkStatusS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(PerkCatalogS2C.ID, PerkCatalogS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(PerkAbilitySyncS2C.ID, PerkAbilitySyncS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(NavigationS2C.ID, NavigationS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(GlowMarkS2C.ID, GlowMarkS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(WaterBucketTotemS2C.ID, WaterBucketTotemS2C.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(PerkRequestC2S.ID, PerkRequestC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(PerkPickC2S.ID, PerkPickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(PerkRefreshC2S.ID, PerkRefreshC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(TraitPickC2S.ID, TraitPickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(ArchetypePickC2S.ID, ArchetypePickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(DownsidePickC2S.ID, DownsidePickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(TransmutePickC2S.ID, TransmutePickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(PerkListRequestC2S.ID, PerkListRequestC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(PerkCatalogRequestC2S.ID, PerkCatalogRequestC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(PerkActivateC2S.ID, PerkActivateC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(DoubleJumpC2S.ID, DoubleJumpC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(CrawlToggleC2S.ID, CrawlToggleC2S.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(CrawlStateS2C.ID, CrawlStateS2C.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(DashC2S.ID, DashC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(MagnetAction.ID, MagnetAction.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(BuildLine.ID, BuildLine.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(AtlasScroll.ID, AtlasScroll.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(PortalShot.ID, PortalShot.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(CursorOrder.ID, CursorOrder.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(StealOpenS2C.ID, StealOpenS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(ItemSelectOpenS2C.ID, ItemSelectOpenS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(StealTargetsS2C.ID, StealTargetsS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(ActionTargetsS2C.ID, ActionTargetsS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(EquipmentPickOpenS2C.ID, EquipmentPickOpenS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(DualTargetsS2C.ID, DualTargetsS2C.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(StealRequestC2S.ID, StealRequestC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(StealPickC2S.ID, StealPickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(ItemSelectC2S.ID, ItemSelectC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(StealTargetPickC2S.ID, StealTargetPickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(ActionTargetPickC2S.ID, ActionTargetPickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(EquipmentPickC2S.ID, EquipmentPickC2S.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(DualTargetPickC2S.ID, DualTargetPickC2S.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(MorphS2C.ID, MorphS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(BigSnowballS2C.ID, BigSnowballS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(SoulOutS2C.ID, SoulOutS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(WeatherSelectS2C.ID, WeatherSelectS2C.CODEC)
        PayloadTypeRegistry.clientboundPlay().register(RecapOpenS2C.ID, RecapOpenS2C.CODEC)
        PayloadTypeRegistry.serverboundPlay().register(WeatherPickC2S.ID, WeatherPickC2S.CODEC)

        ServerPlayNetworking.registerGlobalReceiver(PerkRequestC2S.ID) { _, context ->
            val player = context.player()
            context.server().execute {
                PerkOfferService.handleRequest(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(PerkPickC2S.ID) { payload, context ->
            val player = context.player()
            context.server().execute {
                val state = PerkStateManager.get(player.uuid)
                if (state != null && state.accepts(payload.token, ChoiceKind.PERK, payload.perkId)) {
                    PerkOfferService.handlePick(player, payload.perkId)
                } else PerkOfferService.stale(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(PerkRefreshC2S.ID) { payload, context ->
            val player = context.player()
            context.server().execute {
                if (PerkStateManager.get(player.uuid)?.accepts(payload.token, ChoiceKind.PERK) == true) {
                    PerkRefreshService.handle(player)
                } else PerkOfferService.stale(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(TraitPickC2S.ID) { payload, context ->
            val player = context.player()
            context.server().execute {
                if (PerkStateManager.get(player.uuid)?.accepts(payload.token, ChoiceKind.TRAIT, payload.perkId) == true) {
                    PerkOfferService.handleTraitPick(player, payload.perkId)
                } else PerkOfferService.stale(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(ArchetypePickC2S.ID) { payload, context ->
            val player = context.player()
            val ordinal = payload.archetypeOrdinal
            context.server().execute {
                when (payload.purpose) {
                    "streak" -> TraitPerks.ArchetypeStreak.handlePick(player, ordinal)
                    "exclude" -> TraitPerks.ArchetypeExclusion.handlePick(player, ordinal)
                    else -> TraitPerks.ArchetypeBias.handlePick(player, ordinal)
                }
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(DownsidePickC2S.ID) { payload, context ->
            val player = context.player()
            val perkId = payload.perkId
            context.server().execute {
                com.randomperks.perk.content.TraitPerks.Cleanse.handlePick(player, perkId)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(TransmutePickC2S.ID) { payload, context ->
            val player = context.player()
            val perkId = payload.perkId
            context.server().execute {
                TraitPerks.Transmute.handlePick(player, perkId)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(PerkListRequestC2S.ID) { payload, context ->
            val player = context.player()
            context.server().execute {
                PerkOfferService.handleListRequest(player, payload.updateOnly)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(PerkCatalogRequestC2S.ID) { _, context ->
            val player = context.player()
            context.server().execute {
                PerkOfferService.handleCatalogRequest(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(PerkActivateC2S.ID) { payload, context ->
            val player = context.player()
            context.server().execute {
                PerkOfferService.handleActivate(player, payload.perkId)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(DoubleJumpC2S.ID) { _, context ->
            val player = context.player()
            context.server().execute {
                PerkAbilityService.handleDoubleJump(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(CrawlToggleC2S.ID) { _, context ->
            val player = context.player()
            context.server().execute { CrawlService.toggle(player) }
        }

        ServerPlayNetworking.registerGlobalReceiver(MagnetAction.ID) { packet, context ->
            val player = context.player()
            context.server().execute { com.randomperks.game.MagnetService.handle(player, packet.action) }
        }
        ServerPlayNetworking.registerGlobalReceiver(CursorOrder.ID) { order, context ->
            val player = context.player()
            context.server().execute { CursorService.order(player, order) }
        }
        ServerPlayNetworking.registerGlobalReceiver(PortalShot.ID) { packet, context ->
            val player = context.player()
            context.server().execute { com.randomperks.game.PortalService.shoot(player, packet.action) }
        }
        ServerPlayNetworking.registerGlobalReceiver(AtlasScroll.ID) { packet, context ->
            val player = context.player()
            context.server().execute { com.randomperks.game.Exploration.scroll(player, packet.forward) }
        }
        ServerPlayNetworking.registerGlobalReceiver(BuildLine.ID) { packet, context ->
            val player = context.player()
            context.server().execute { com.randomperks.game.LineBuilding.place(player, packet) }
        }
        ServerPlayNetworking.registerGlobalReceiver(DashC2S.ID) { _, context ->
            val player = context.player()
            context.server().execute {
                PerkAbilityService.handleDash(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(WeatherPickC2S.ID) { payload, context ->
            val player = context.player()
            val weather = payload.weather
            context.server().execute {
                WeatherService.handlePick(player, weather)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(StealRequestC2S.ID) { _, context ->
            val player = context.player()
            context.server().execute {
                StealService.handleRequest(player)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(StealPickC2S.ID) { payload, context ->
            val player = context.player()
            val index = payload.index
            context.server().execute {
                StealService.handlePick(player, index, payload.token)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(ItemSelectC2S.ID) { payload, context ->
            val player = context.player()
            context.server().execute {
                when (payload.purpose) {
                    "remote_transfer" -> SummonPerks.RemoteTransfer.handleItemPick(player, payload.slots, payload.token)
                }
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(StealTargetPickC2S.ID) { payload, context ->
            val player = context.player()
            val uuid = payload.uuid
            context.server().execute {
                StealService.handleTargetPick(player, uuid)
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(ActionTargetPickC2S.ID) { payload, context ->
            val player = context.player()
            val purpose = payload.purpose
            val uuid = payload.uuid
            context.server().execute {
                when (purpose) {
                    "lightning" -> HunterPerks.CallLightning.handleTargetPick(player, uuid)
                    "phantoms" -> SummonPerks.Insomnia.handleTargetPick(player, uuid)
                    "nuke" -> HunterPerks.Nuclear.handleTargetPick(player, uuid)
                    "puny" -> SeekerPerks.Puny.handleTargetPick(player, uuid)
                    "poisoner" -> ArtisanPerks.Poisoner.handleTargetPick(player, uuid)
                    "remote_transfer" -> SummonPerks.RemoteTransfer.handleTargetPick(player, uuid)
                    "hodgepodge" -> MythicPerks.Hodgepodge.handleTargetPick(player, uuid)
                    "swap" -> SummonPerks.Swap.handleTargetPick(player, uuid)
                    "resonance" -> SummonPerks.Resonance.handleTargetPick(player, uuid)
                    "transfer_choices" -> TraitPerks.ChoiceTransfer.handleTargetPick(player, uuid)
                }
            }
        }

        ServerPlayNetworking.registerGlobalReceiver(EquipmentPickC2S.ID) { payload, context ->
            val player = context.player()
            val purpose = payload.purpose
            val slot = payload.slot
            context.server().execute {
                when (purpose) {
                    "quick_enchant" -> ArtisanPerks.QuickEnchant.handlePick(player, slot)
                }
            }
        }

    }

    /** 通知玩家当前待选机会数 (客户端未安装本 mod 时静默跳过) */
    fun sendNotify(player: ServerPlayer, pendingCount: Int, invalidate: Boolean) {
        if (!ServerPlayNetworking.canSend(player, PerkNotifyS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, PerkNotifyS2C(pendingCount, invalidate)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send notify: {}", it.toString()) }
    }

    /** 下发三选一候选 (附带剩余刷新次数) */
    fun sendOffer(player: ServerPlayer, options: List<PerkOptionData>, refreshCharges: Int = 0) {
        if (!ServerPlayNetworking.canSend(player, PerkOfferS2C.ID)) return
        val token = PerkStateManager.get(player.uuid)?.openMenu(ChoiceKind.PERK, options.map { it.id }) ?: return
        runCatching { ServerPlayNetworking.send(player, PerkOfferS2C(options, refreshCharges, token)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send offer: {}", it.toString()) }
            .onSuccess { recordDisplay(player, options) }
    }

    /** 下发特质选择候选 */
    fun sendTraitOffer(player: ServerPlayer, options: List<PerkOptionData>) {
        if (!ServerPlayNetworking.canSend(player, TraitOfferS2C.ID)) return
        val token = PerkStateManager.get(player.uuid)?.openMenu(ChoiceKind.TRAIT, options.map { it.id }) ?: return
        runCatching { ServerPlayNetworking.send(player, TraitOfferS2C(options, token)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send trait offer: {}", it.toString()) }
            .onSuccess { recordDisplay(player, options) }
    }

    private fun recordDisplay(player: ServerPlayer, options: List<PerkOptionData>) {
        val state = PerkStateManager.get(player.uuid) ?: return
        PerkStatsService.recordDisplay(state, options.map { it.id })
    }

    /** 打开"专精"流派选择器 */
    /** 打开流派选择器 (purpose 区分"专精"与"专研") */
    fun sendArchetypePick(player: ServerPlayer, purpose: String = "specialization") {
        if (!ServerPlayNetworking.canSend(player, ArchetypePickS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, ArchetypePickS2C(purpose)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send archetype picker: {}", it.toString()) }
    }

    /** 打开"净化"的已拥有词条选择器 */
    fun sendDownsideOpen(player: ServerPlayer, options: List<PerkOptionData>) {
        if (!ServerPlayNetworking.canSend(player, DownsideOpenS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, DownsideOpenS2C(options)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send downside picker: {}", it.toString()) }
    }

    /** 打开"升华"的蓝色词条选择器 */
    fun sendTransmuteOpen(player: ServerPlayer, options: List<PerkOptionData>) {
        if (!ServerPlayNetworking.canSend(player, TransmuteOpenS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, TransmuteOpenS2C(options)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send transmute picker: {}", it.toString()) }
    }

    /** 仅刷新打开列表的玩家本人。 */
    fun sendStatus(player: ServerPlayer, status: PerkStatusS2C): Boolean {
        if (!ServerPlayNetworking.canSend(player, PerkStatusS2C.ID)) return false
        return runCatching { ServerPlayNetworking.send(player, status) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send perk status", it) }.isSuccess
    }

    fun sendPerkList(player: ServerPlayer, pendingCount: Int, players: List<PlayerPerkList>, mode: ListMode): Boolean {
        if (!ServerPlayNetworking.canSend(player, PerkListS2C.ID)) return false
        return runCatching { ServerPlayNetworking.send(player, PerkListS2C(pendingCount, players, mode)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send perk list: {}", it.toString()) }.isSuccess
    }

    /** 下发词条百科 (全部词条 + 已收集 id) */
    fun sendCatalog(player: ServerPlayer, ownedIds: List<String>, allPerks: List<PerkOptionData>) {
        if (!ServerPlayNetworking.canSend(player, PerkCatalogS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, PerkCatalogS2C(ownedIds, allPerks)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send catalog: {}", it.toString()) }
    }

    /** 同步玩家的词条能力列表 (客户端用于启用矿透/偷窃等能力) */
    fun sendAbilitySync(player: ServerPlayer, perkIds: List<String>, suppressedDownside: String = "") {
        if (!ServerPlayNetworking.canSend(player, PerkAbilitySyncS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, PerkAbilitySyncS2C(perkIds, suppressedDownside)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send ability sync: {}", it.toString()) }
    }

    /** 下发上局回顾 (JSON 串, 由 RecapService 序列化) */
    fun sendRecap(player: ServerPlayer, json: String) {
        if (!ServerPlayNetworking.canSend(player, RecapOpenS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, RecapOpenS2C(json)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send recap: {}", it.toString()) }
    }

    /** 下发天气选择器 (词条「世界一直下雨」) */
    fun sendWeatherSelect(player: ServerPlayer) {
        if (!ServerPlayNetworking.canSend(player, WeatherSelectS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, WeatherSelectS2C()) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send weather select: {}", it.toString()) }
    }

    /** 下发偷窃目标信息与背包内容 */
    fun sendStealOpen(player: ServerPlayer, targetName: String, items: List<ItemStack>, token: UUID) {
        if (!ServerPlayNetworking.canSend(player, StealOpenS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, StealOpenS2C(token, targetName, items)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send steal open: {}", it.toString()) }
    }

    /** 下发"从自己背包挑选若干格物品"的界面数据 */
    fun sendItemSelectOpen(
        player: ServerPlayer,
        purpose: String,
        items: List<ItemStack>,
        count: Int,
        token: UUID,
    ) {
        if (!ServerPlayNetworking.canSend(player, ItemSelectOpenS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, ItemSelectOpenS2C(token, purpose, items, count)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send item select open: {}", it.toString()) }
    }

    /** 下发"顺手牵羊"的候选目标列表 (客户端据此打开玩家选择器) */
    fun sendStealTargets(player: ServerPlayer, targets: List<PlayerTargetEntry>) {
        if (!ServerPlayNetworking.canSend(player, StealTargetsS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, StealTargetsS2C(targets)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send steal targets: {}", it.toString()) }
    }

    /** 下发"选一名玩家后立即生效"类词条的候选列表 (purpose 区分词条: lightning / nuke) */
    fun sendActionTargets(player: ServerPlayer, purpose: String, targets: List<PlayerTargetEntry>) {
        if (!ServerPlayNetworking.canSend(player, ActionTargetsS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, ActionTargetsS2C(purpose, targets)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send action targets: {}", it.toString()) }
    }

    /** 让客户端把指定实体显示为发光标记 (仅发给同队玩家) */
    fun sendEquipmentPickOpen(player: ServerPlayer, purpose: String) {
        if (!ServerPlayNetworking.canSend(player, EquipmentPickOpenS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, EquipmentPickOpenS2C(purpose)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send equipment pick open: {}", it.toString()) }
    }

    fun sendDualTargets(player: ServerPlayer, purpose: String, targets: List<PlayerTargetEntry>) {
        if (!ServerPlayNetworking.canSend(player, DualTargetsS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, DualTargetsS2C(purpose, targets)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send dual targets: {}", it.toString()) }
    }

    fun sendGlowMark(player: ServerPlayer, entityIds: List<Int>, durationMillis: Long) {
        if (!ServerPlayNetworking.canSend(player, GlowMarkS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, GlowMarkS2C(entityIds, durationMillis)) }
    }

    /** 通知客户端某个投掷物是"大雪球" (commandTag 不同步给客户端, 所以只能单独发) */
    fun sendBigSnowball(player: ServerPlayer, payload: BigSnowballS2C) {
        if (!ServerPlayNetworking.canSend(player, BigSnowballS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, payload) }
    }

    /** 同步某个玩家是否处于"变猪"状态 ("变群友") */
    fun sendMorph(player: ServerPlayer, payload: MorphS2C) {
        if (!ServerPlayNetworking.canSend(player, MorphS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, payload) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send morph: {}", it.toString()) }
    }

    /** 通知客户端播放"水桶演出" ("落地，水"救命的图腾式动画) */
    fun sendWaterBucketTotem(player: ServerPlayer) {
        if (!ServerPlayNetworking.canSend(player, WaterBucketTotemS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, WaterBucketTotemS2C()) }
    }

    /** 同步"灵魂出窍"状态 (客户端据此开启/关闭灵魂相机) */
    fun sendSoulOut(player: ServerPlayer, active: Boolean) {
        if (!ServerPlayNetworking.canSend(player, SoulOutS2C.ID)) return
        runCatching { ServerPlayNetworking.send(player, SoulOutS2C(active)) }
            .onFailure { RandomPerksMod.logger.warn("[RandomPerks] failed to send soul out: {}", it.toString()) }
    }
}
