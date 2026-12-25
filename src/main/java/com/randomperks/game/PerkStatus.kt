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
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.Items
import net.minecraft.tags.ItemTags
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
        val blocked = PerkControls.blocked(player)
        val counts = state.ownedPerks.groupingBy { it.archetype }.eachCount()
        val entries = state.ownedPerks.associate { perk ->
            val available = perk.canActivate(state) && !(perk.id == SwapService.PERK_ID && SwapService.isCountingDown(player)) &&
                !(perk.id == SoulOutService.PERK_ID && SoulOutService.isSoul(player))
            if (available) {
                traitAction(player, state, perk)?.let { return@associate perk.id to it }
            }
            val label = if (blocked != null && perk.id in controlled) text(blocked)
                else describe(player, state, perk, now, available, link, counts.getValue(perk.archetype) - 1)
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

    private val controlled = setOf(
        "swift_double_jump", DashRules.PERK_ID, CrawlService.PERK_ID, BhopRules.PERK_ID,
        "swift_auto_bridge", "swift_water_skip", "swift_climbing", "swift_vault",
        "hunter_flying_axe", "artisan_line_builder", "artisan_magnet", "artisan_portal_gun",
        "artisan_air_steps", "artisan_multitask", "harvest_cuttings", "harvest_bone_growth",
        CarryService.PERK_ID, DragonTamerService.PERK_ID, FlyingCatService.PERK_ID
    )

    internal fun steps(held: Int, deadlines: List<Long>, now: Long): Component {
        val earliest = deadlines.minOrNull() ?: return text("steps_left", held)
        return text("steps_due", held, deadlines.size, clock(earliest - now))
    }

    private fun describe(
        player: ServerPlayer, state: PlayerPerkState, perk: PerkDefinition, now: Long,
        available: Boolean, link: Component?, others: Int,
    ): Component {
        val id = perk.id
        val memory = state.memory
        val main = player.mainHandItem
        val off = player.offhandItem
        fun holds(item: net.minecraft.world.item.Item) = main.`is`(item) || off.`is`(item)
        fun usable(item: net.minecraft.world.item.Item) =
            main.`is`(item) && !player.cooldowns.isOnCooldown(main) ||
                off.`is`(item) && !player.cooldowns.isOnCooldown(off)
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
            CarryService.PERK_ID -> when {
                player.isPassenger -> text("inactive")
                CarryService.view(player) != 0 -> Component.translatable("random-perks-bingo.carry.lifted")
                !player.isShiftKeyDown -> text("need_sneak")
                else -> text("ready")
            }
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
            "swift_auto_bridge" -> if (!main.`is`(Items.COBBLESTONE)) text("need_cobble")
                else condition(AutoBridgePlan.canBridge(player), "inactive")
            "swift_life_bucket" -> text(if ((0 until player.inventory.containerSize).any {
                player.inventory.getItem(it).`is`(Items.WATER_BUCKET)
            }) "ready" else "need_water_bucket")
            "swift_climbing" -> text(when {
                !TerrainMovement.eligible(player) -> "inactive"
                player.isShiftKeyDown -> "release_sneak"
                TerrainMovement.climb(player, false) -> "active"
                else -> "climb"
            })
            "swift_vault" -> text(when {
                !TerrainMovement.eligible(player) -> "inactive"
                player.isShiftKeyDown -> "release_sneak"
                player.isSprinting -> "active"
                else -> "sprint"
            })
            "swift_water_skip" -> text(when {
                player.isShiftKeyDown -> "release_sneak"
                !player.isSprinting -> "sprint"
                WaterSkipRules.eligible(player) -> "ready"
                else -> "inactive"
            })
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
            FlyingCatService.PERK_ID -> text(when {
                !holds(Items.FIREWORK_ROCKET) -> "need_rocket"
                !usable(Items.FIREWORK_ROCKET) -> "item_cooldown"
                player.team == null -> "no_team"
                else -> "aim_teammate"
            })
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
            "artisan_multitask" -> text(when {
                MultitaskService.simultaneous(player) -> "both_hands"
                MultitaskService.canStartOffhand(player) -> "offhand_ready"
                else -> "offhand_unavailable"
            })
            "artisan_life_pack" -> Component.translatable("random-perks-bingo.explore.empty", RiskPerks.freeSlots(player))
            "hunter_levelism" -> Component.translatable("random-perks-bingo.explore.level", player.experienceLevel, player.experienceLevel * 3)
            "artisan_endurance" -> text(if (RiskPerks.wearActive(player)) "double_cost" else "active")
            "seeker_ruin_sight" -> text("active")
            "artisan_air_steps" -> steps(player.inventory.nonEquipmentItems.sumOf {
                if (TemporaryTerrain.marked(it)) it.count else 0
            } + if (TemporaryTerrain.marked(off)) off.count else 0, TemporaryTerrain.pending(player), player.level().gameTime)
            "artisan_magnet" -> MagnetService.distance(player)?.let { text("grip", it.roundToInt()) }
                ?: text(if (MagnetService.marked(main)) "ready" else "need_rod")
            "artisan_line_builder" -> text(when {
                !player.mayBuild() || player.isUsingItem -> "inactive"
                player.isShiftKeyDown -> "release_sneak"
                LineBuilding.block(main) == null -> "need_block"
                main.`is`(Items.CRAFTING_TABLE) && state.hasPerk(ArtisanPerks.PortableCrafting.id) -> "portable"
                else -> "ready"
            })
            "seeker_adventurer" -> text("visits", memory.keys.count { it.startsWith("adventure:") })
            "seeker_atlas" -> Exploration.atlasSelection(player)?.let {
                Component.translatable("random-perks-bingo.explore.track",
                    Component.translatable("random-perks-bingo.structure.$it"))
            } ?: text("need_atlas")
            "seeker_treasure_hunter" -> when {
                Exploration.visibleBeacon(player) != null -> text("beacon")
                Exploration.usingAtlas(player) -> text("atlas_first")
                Exploration.holdingTreasure(player) -> text("checking_map")
                else -> text("need_map")
            }
            "summon_beast_tamer" -> text("pets", BeastService.count(player.uuid, true))
            "summon_hypnotist" -> text("pacified", BeastService.count(player.uuid, false))
            "harvest_cuttings" -> text(if (holds(Items.SHEARS)) "need_leaves" else "need_shears")
            "harvest_bone_growth" -> text(if (holds(Items.BONE_MEAL)) "need_baby" else "need_meal")
            "harvest_fruit_ninja" -> text(when {
                player.isCreative -> "inactive"
                main.`is`(ItemTags.SWORDS) -> "ready"
                else -> "need_sword"
            })
            "hunter_parry" -> text(when {
                CombatSkills.parrying(player) -> "parry_window"
                player.isBlocking -> "blocking"
                !holds(Items.SHIELD) -> "need_shield"
                !usable(Items.SHIELD) -> "item_cooldown"
                else -> "raise_shield"
            })
            "harvest_crossbreed", "hunter_backstab", "hunter_ricochet",
            "seeker_private_loot" -> text("wait")
            "seeker_surface_route", "seeker_relic_sight" -> text("active")
            "summon_necromancer" -> Component.translatable("random-perks-bingo.extra.followers", NecromancerService.count(player.uuid))
            "hunter_flying_axe" -> when {
                FlyingAxeService.busy(player) -> Component.translatable("random-perks-bingo.extra.flight")
                !main.`is`(ItemTags.AXES) -> text("need_axe")
                main.nextDamageWillBreak() && !RiskPerks.infinite(player) -> text("fragile")
                !FlyingAxeService.canUse(player, main) -> text("inactive")
                player.isUsingItem && player.useItem === main -> text("charging")
                else -> text("ready")
            }
            "delver_fine_touch" -> text(when {
                !main.has(DataComponents.TOOL) -> "need_tool"
                MiningProducts.silk(main) -> "native_silk"
                MiningProducts.fineTouch(player, main) -> "active"
                else -> "need_sneak"
            })
            "delver_auto_smelt" -> text(when {
                player.isCreative -> "inactive"
                MiningProducts.silk(main) || MiningProducts.fineTouch(player, main) -> "silk_first"
                player.isShiftKeyDown -> "keep_raw"
                else -> "ready"
            })
            "delver_dowsing" -> {
                val sample = OreSurvey.sample(main) ?: OreSurvey.sample(off)
                when {
                    sample == null -> text("need_ore")
                    !player.isShiftKeyDown -> text("need_sneak")
                    else -> text("highlight", sample.name)
                }
            }
            "delver_trench" -> text(when {
                player.isCreative || !player.mayBuild() -> "inactive"
                !EquivalentTools.countsAs(player, main, ItemTags.SHOVELS) -> "need_shovel"
                else -> "ready"
            })
            "delver_prospector" -> text(if (OreSurvey.scanning(player)) "scanning" else "mine_ore")
            "delver_salvage" -> if (RiskPerks.infinite(player)) text("no_wear") else
                MaterialRecovery.refund(player, main)?.let { text("refund", it.hoverName, it.count) } ?: text("wait")
            "artisan_extraction", "artisan_dismantling_table",
            com.randomperks.perk.content.SeekerPerks.OreCache.id,
            "swift_escape_plan", "hunter_vampire", "hunter_predator",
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
