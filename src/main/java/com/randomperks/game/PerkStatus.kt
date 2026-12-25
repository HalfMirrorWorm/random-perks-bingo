package com.randomperks.game

import com.randomperks.effect.PerkEffects
import com.randomperks.network.LivePerk
import com.randomperks.network.PerkStatusS2C
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkDefinition
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.perk.content.DelverPerks
import com.randomperks.perk.content.HunterPerks
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.perk.content.TraitPerks
import com.randomperks.roll.PerkExclusion
import com.randomperks.roll.PerkRollBias
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import kotlin.math.roundToInt

/** 按需读取服务端的实际状态。倒计时按游戏 tick 向上取整，避免提前显示就绪。 */
internal object PerkStatus {
    fun clock(ticks: Long): String {
        val seconds = (ticks.coerceAtLeast(0) + 19) / 20
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    private fun text(key: String, vararg args: Any) =
        Component.translatable("random-perks-bingo.status.$key", *args)

    private fun hp(value: Float) = if (value == value.toInt().toFloat()) value.toInt().toString()
        else String.format(java.util.Locale.ROOT, "%.1f", value)

    private fun condition(active: Boolean, reason: String) = text(if (active) "active" else reason)

    internal fun supplyTicks(id: String, state: PlayerPerkState, now: Long): Long? = when (id) {
        "seeker_supply_line", "seeker_ender_supply", "seeker_ender_cache", "seeker_alchemist",
        "artisan_enchanter", "harvest_cat_aura" -> (state.cooldowns[id] ?: now) - now
        "hunter_homing_bow" -> (state.memory[HunterPerks.HomingBow.TICK_KEY]?.toLongOrNull() ?: now) + HunterPerks.HomingBow.INTERVAL_TICKS - now
        "summon_big_dog" -> state.memory[HarvestPerks.BigDog.TIMER_KEY]?.toLongOrNull()
        "harvest_pig_morph" -> (HarvestPerks.PigMorph.CARROT_INTERVAL_SECONDS - (state.memory[HarvestPerks.PigMorph.CARROT_TIMER_KEY]?.toLongOrNull() ?: 0)) * 20
        "harvest_well_fed" -> (HarvestPerks.WellFed.INTERVAL_SECONDS - (state.memory[HarvestPerks.WellFed.TIMER_KEY]?.toLongOrNull() ?: 0)) * 20
        else -> null
    }

    fun snapshot(player: ServerPlayer): PerkStatusS2C {
        val server = player.level().getServer()
        val now = server.tickCount.toLong()
        val state = PerkStateManager.getOrCreate(player.uuid)
        val partner = ResonanceService.partner(player.uuid)?.let { server.playerList.getPlayer(it) }
        val link = partner?.let {
            text("linked", it.name, hp(player.health), hp(player.maxHealth))
        }
        val counts = state.ownedPerks.groupingBy { it.archetype }.eachCount()
        val entries = state.ownedPerks.associate { perk ->
            val available = perk.canActivate(state) && !(perk.id == SwapService.PERK_ID && SwapService.isCountingDown(player)) &&
                !(perk.id == SoulOutService.PERK_ID && SoulOutService.isSoul(player))
            if (available) {
                traitAction(player, state, perk)?.let { return@associate perk.id to it }
            }
            val label = describe(player, state, perk, now, available, link, counts.getValue(perk.archetype) - 1)
            val status = if (PerkDownsideSuppression.isSuppressed(state, perk.id)) {
                text("cleansed").append(" · ").append(label)
            } else label
            perk.id to LivePerk(status, available, state.usesRemaining(perk))
        }
        return PerkStatusS2C(entries, link)
    }

    /** 提示和点击资格用同一次查询，避免高亮当前不能使用的特质。 */
    private fun traitAction(player: ServerPlayer, state: PlayerPerkState, perk: PerkDefinition): LivePerk? {
        fun action(label: Component, enabled: Boolean) = LivePerk(label, enabled, state.usesRemaining(perk))
        return when (perk) {
            TraitPerks.Cleanse -> {
                val count = PerkDownsideSuppression.eligibleOwned(state).size
                action(text("cleanse_options", count), count > 0)
            }
            TraitPerks.ChoiceTransfer -> {
                val needed = TraitPerks.ChoiceTransfer.TRANSFER_COUNT
                when {
                    state.pendingOffers.size < needed -> action(text("transfer", state.pendingOffers.size, needed), false)
                    TraitPerks.ChoiceTransfer.candidates(player).isEmpty() -> action(text("no_team"), false)
                    else -> action(text("ready"), true)
                }
            }
            TraitPerks.Transmute -> {
                val count = state.ownedPerks.count { it.rarity == PerkRarity.BLUE }
                if (count > 0 && TraitPerks.Transmute.purpleCandidates(state).isEmpty()) action(text("no_purple"), false)
                else action(text("transmute", count), count > 0)
            }
            else -> null
        }
    }

    private fun describe(
        player: ServerPlayer, state: PlayerPerkState, perk: PerkDefinition, now: Long,
        available: Boolean, link: Component?, others: Int,
    ): Component {
        val id = perk.id
        val memory = state.memory
        fun timer(deadline: Long?) = if (deadline != null && deadline > now) text("duration", clock(deadline - now)) else text("ended")
        fun cooldown(key: String): Component {
            val left = (state.cooldowns[key] ?: 0L) - now
            return if (left > 0) text("cooldown", clock(left)) else text("ready")
        }
        fun archetype(a: PerkArchetype?) = a?.let { Component.translatable("random-perks-bingo.archetype.${it.id}") }
        if (id == "harvest_cat_aura" && !player.isInWater) return text("water")
        supplyTicks(id, state, now)?.let { return text("next", clock(it)) }
        return when (id) {
            "swift_tailwind" -> text("tailwind", "+${PerkBoostQuery.tailwindPercent(others)}%", others)
            "delver_vein_scent" -> text("vein", "${(PerkBoostQuery.veinChance(others) * 100).roundToInt()}%", others)
            "delver_gluttonous_snake" -> {
                val count = DelverPerks.GluttonousSnake.stacks(state)
                val bonus = (100 * DelverPerks.GluttonousSnake.bonus(state)).roundToInt()
                text("mining", (if (bonus >= 0) "+" else "") + bonus + "%", count)
            }
            CarryService.PERK_ID -> if (CarryService.view(player) == 0) text("ready")
                else Component.translatable("random-perks-bingo.carry.lifted")
            "artisan_trimmed_armor" -> {
                val count = ArtisanPerks.TrimmedArmor.trimCount(player)
                text("trims", count * ArtisanPerks.TrimmedArmor.HEALTH_PER_PIECE.toInt(), count)
            }
            "hunter_headhunter" -> text("health", memory[HunterPerks.Headhunter.BONUS_KEY]?.toDoubleOrNull()?.toInt() ?: 0)
            "artisan_iron_skin", "hunter_bare_rage" -> condition(PerkEffects.hasNoArmor(player), "armor")
            "hunter_satiation_strike" -> condition(!player.foodData.needsFood(), "hunger")
            "swift_wind_stride" -> condition(player.isSprinting, "sprint")
            "delver_cave_phantom" -> condition(DelverPerks.CavePhantom.isInCave(player), "cave")
            "swift_double_jump" -> text(PerkAbilityService.doubleJumpBlocked(player, state) ?: "ready")
            BhopRules.PERK_ID -> condition(BhopRules.active(player), "inactive")
            CrawlService.PERK_ID -> text(when {
                state.crawling -> "crawling"
                CrawlService.canStart(player) -> "ready"
                else -> "inactive"
            })
            DashRules.PERK_ID -> when {
                (state.cooldowns[id] ?: 0L) > now -> cooldown(id)
                DashRules.velocityIfReady(player, now, state.cooldowns[id] ?: 0L) != null -> text("ready")
                else -> text(if (player.vehicle != null) "inactive" else "air")
            }
            "artisan_waypoint_clock" -> when {
                (state.cooldowns[WaypointService.COOLDOWN_KEY] ?: 0L) > now -> cooldown(WaypointService.COOLDOWN_KEY)
                player.level().dimension() != net.minecraft.world.level.Level.OVERWORLD -> text("overworld")
                else -> condition(player.mainHandItem.`is`(net.minecraft.world.item.Items.CLOCK), "clock")
            }
            "swift_auto_bridge" -> condition(AutoBridgePlan.canBridge(player), "inactive")
            HarvestPerks.WolfDown.id -> text("active")
            "harvest_slow_chewing" -> text(when {
                player.isUsingItem && player.useItem.has(net.minecraft.core.component.DataComponents.FOOD) -> "active"
                state.hasPerk(HarvestPerks.WolfDown.id) -> "instant_meals"
                else -> "eating"
            })
            EquivalentTools.ID, "swift_speed", "swift_feather_fall", "swift_jump", "hunter_vitality", "artisan_toughness",
            "artisan_long_arms", "artisan_big_backpack", "delver_night_vision", "delver_haste", "swift_deep_breath",
            "seeker_village_hero", "swift_omnimovement", "delver_mining", "hunter_roly_poly" -> text("active")
            com.randomperks.game.cursor.CursorService.ID ->
                com.randomperks.game.cursor.CursorService.counts(player)?.let { (active, patrol) ->
                    text("cursors", active, patrol)
                } ?: text("wait")
            FlyingCatService.PERK_ID -> text("wait")
            DragonTamerService.PERK_ID -> text("mount",
                clock((state.cooldowns[DragonTamerService.MOUNT_COOLDOWN_KEY] ?: 0L) - now), clock((state.cooldowns[id] ?: 0L) - now))
            FungalInfectionService.PERK_ID -> {
                val attack = cooldown(id)
                if (PerkDownsideSuppression.isSuppressed(state, id)) attack
                else text("infection", attack, clock((HarvestPerks.FungalInfection.SELF_INTERVAL_SECONDS - (memory[HarvestPerks.FungalInfection.SELF_TIMER_KEY]?.toLongOrNull() ?: 0)) * 20))
            }
            ResonanceService.PERK_ID -> link ?: text("unlinked")
            SwapService.PERK_ID -> SwapService.ticksLeft(player.uuid)?.let { text("casting", clock(it.toLong())) }
                ?: text(if (available) "ready" else "spent")
            SoulOutService.PERK_ID -> if (SoulOutService.isSoul(player)) timer(memory[SoulOutService.KEY_END]?.toLongOrNull())
                else text(if (available) "ready" else "spent")
            "mythic_creative_flash" -> timer(CreativeFlashService.deadline(player.uuid))
            "seeker_lay_flat" -> timer(LayFlatService.deadline(player.uuid))
            "mythic_doomsday" -> memory[PerkBoostQuery.DOOMSDAY_REMAINING_KEY]?.toLongOrNull()?.takeIf { it > 0 }?.let {
                text("doomsday", clock(it), PerkBoostQuery.dropsLeft(state), PerkBoostQuery.DOOMSDAY_KILL_LIMIT)
            } ?: text("ended")
            com.randomperks.perk.content.SeekerPerks.Navigator.id -> NavigatorService.status(player)
            "hunter_marked_prey" -> HunterPerks.MarkedPrey.trackedTarget(player, state)?.let { target ->
                if (target.level() !== player.level()) text("prey_far", target.name)
                else text(if (HunterPerks.MarkedPrey.boosted(player)) "prey_boost" else "prey",
                    target.name, player.position().distanceTo(target.position()).toInt())
            } ?: text("no_prey")
            "artisan_shared_fortune" -> text("sharing", SharedFortuneService.recipientCount(player))
            "artisan_revive_armor" -> text(if (memory[ReviveArmorService.USED_KEY] == "1") "spent" else "ready")
            "artisan_nya_axe" -> text(if (NyaAxeService.hasUsed(player)) "spent" else "granted")
            "swift_snow_boots" -> text(if (NightAndPack.onTerrain(player)) "active" else "inactive")
            "summon_wolf_pack" -> NightAndPack.packSize(player.uuid).let {
                Component.translatable("random-perks-bingo.gates.wolves", it, it * 10)
            }
            "artisan_portal_gun" -> Component.translatable("random-perks-bingo.gates.gates", PortalService.size(player.uuid))
            "hunter_vampirism" -> Component.translatable(if (NightAndPack.night(player))
                "random-perks-bingo.gates.night" else "random-perks-bingo.gates.day")
            "artisan_multitask" -> text("active")
            "artisan_life_pack" -> Component.translatable("random-perks-bingo.explore.empty", RiskPerks.freeSlots(player))
            "hunter_levelism" -> Component.translatable("random-perks-bingo.explore.level", player.experienceLevel, player.experienceLevel * 3)
            "artisan_endurance", "seeker_ruin_sight" -> text("active")
            "harvest_cuttings", "harvest_crossbreed", "harvest_fruit_ninja", "hunter_backstab",
            "seeker_treasure_hunter", "seeker_adventurer", "seeker_atlas", "artisan_air_steps",
            "harvest_bone_growth", "hunter_ricochet", "hunter_parry", "seeker_private_loot",
            "summon_beast_tamer", "summon_hypnotist", "artisan_magnet", "artisan_line_builder" -> text("wait")
            "seeker_surface_route", "seeker_relic_sight" -> text("active")
            "summon_necromancer" -> Component.translatable("random-perks-bingo.extra.followers", NecromancerService.count(player.uuid))
            "hunter_flying_axe" -> if (FlyingAxeService.busy(player))
                Component.translatable("random-perks-bingo.extra.flight") else text("ready")
            "delver_fine_touch", "delver_auto_smelt", "delver_salvage", "delver_dowsing", "delver_trench",
            "delver_prospector", "artisan_extraction", "swift_climbing", "swift_vault",
            "swift_water_skip", "artisan_dismantling_table",
            com.randomperks.perk.content.SeekerPerks.OreCache.id,
            "swift_life_bucket", "swift_escape_plan", "hunter_vampire", "hunter_predator",
            "hunter_hedgehog", "hunter_first_aid_punch", "hunter_spider_weaving", "hunter_bounty_hunter", HunterPerks.StrikeIron.id,
            "hunter_soul_harvest", "hunter_scavenger", "harvest_gleaning", "harvest_bountiful_meal",
            "harvest_lucky_fishing", "harvest_field_mender", "harvest_timber", "harvest_beekeeper",
            "summon_loyal_guard", "delver_lucky_digger", "delver_chain_mining", "harvest_tree_feller" -> text("wait")
            "harvest_bounty", "harvest_gardener", "harvest_saplings", "harvest_lumberjack", "harvest_herder",
            "artisan_supply", "artisan_toolkit", "artisan_builder", "artisan_fire_temper", "artisan_tempering",
            "summon_rancher", "summon_boss_egg", "hunter_munitions", "artisan_turtle_master",
            "artisan_treasure_chest", "delver_unforgettable", "seeker_village_compass" -> text("granted")
            "trait_02" -> archetype(PerkRollBias.bias(state)) ?: text("choose")
            "trait_03" -> text("charges", PerkRefreshCharges.charges(state))
            "trait_04" -> PerkDownsideSuppression.suppressedFor(state)?.let {
                Component.translatable("random-perks-bingo.perk.$it.name")
            } ?: text("spent")
            "trait_06" -> text(when {
                PerkHighRarityOffer.isNextPending(state) -> "next_high"
                PerkHighRarityOffer.isCurrentHigh(state) -> "current_high"
                else -> "spent"
            })
            "trait_09" -> text(if (PerkCounterService.isArmed(state)) "ready" else "spent")
            "trait_12" -> archetype(PerkStreakBonus.archetype(state))?.let {
                it.append(" · ").append(if (PerkStreakBonus.isPending(state) || PerkStreakBonus.isCurrent(state))
                    text("ready") else Component.literal((memory[PerkStreakBonus.PROGRESS_KEY] ?: "0") + "/" + PerkStreakBonus.REQUIRED_PICKS))
            } ?: text("choose")
            "trait_13" -> archetype(PerkExclusion.archetype(state)) ?: text("choose")
            else -> text(when {
                available -> "ready"
                perk.isOneTime -> "spent"
                else -> "owned"
            })
        }
    }
}
