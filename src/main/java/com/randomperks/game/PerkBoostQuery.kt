package com.randomperks.game

import com.randomperks.state.PerkStateManager
import net.minecraft.SharedConstants
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.food.FoodConstants
import net.minecraft.world.food.FoodData
import net.minecraft.world.food.FoodProperties
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball
import net.minecraft.world.item.ItemStack
import net.minecraft.tags.BlockTags
import net.minecraft.tags.ItemTags
import net.minecraft.server.level.ServerPlayer
import net.minecraft.resources.Identifier

/**
 * 供 Java mixin 查询词条状态的轻量桥接 (避免 Java 侧直接操作 Kotlin 状态对象)。
 */
object PerkBoostQuery {

    /** 玩家是否持有"猎人直觉" (对怪物造成伤害 +25%) */
    fun hasHunterInstinct(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_strength") == true

    /** 玩家是否持有"小鸟胃" (进食恢复翻倍) */
    fun hasEatBoost(player: Player): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_gourmet") == true

    /** 蛋糕给出的是饱和度系数，FoodProperties 需要饱和度点数。 */
    fun cakeSlice(nutrition: Int, modifier: Float): FoodProperties =
        FoodProperties(nutrition, FoodConstants.saturationByModifier(nutrition, modifier), false)

    /** 原版已恢复一份。「小鸟胃」再恢复一份，沿用原版上限，返回结算后是否吃饱。 */
    internal fun applyMealBonus(data: FoodData, food: FoodProperties, boosted: Boolean): Boolean {
        if (boosted) data.eat(food)
        return !data.needsFood()
    }

    // ---- "村庄英雄": 交易不会让村民缺货 (由 VillageHeroTradeMixin 调用) ----

    /** 玩家是否持有"村庄英雄" */
    fun hasVillageHero(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("seeker_village_hero") == true

    /** 玩家是否持有"救生桶" (摔落伤害时副手水桶当图腾) */
    fun hasFallBucket(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("swift_life_bucket") == true

    // ---- "矿工手腕": 挖矿石时额外提速 (由 MinerWristMixin 在 Player.getDestroySpeed 调用) ----

    private const val MINER_WRIST_PERK = "delver_mining"

    /** 矿石的额外倍率: 在 +15% 属性之上再乘 1.25 (合计约 1.4375 倍) */
    private const val MINER_WRIST_ORE_MULTIPLIER = 1.25f

    /** 不是矿石的方块返回 1.0; 持有"矿工手腕"且目标是矿石时返回额外倍率 */
    fun miningBreakSpeedMultiplier(
        player: Player,
        state: net.minecraft.world.level.block.state.BlockState,
    ): Float {
        // 客户端也要算这 1.25 倍, 否则进度条会比服务端慢 (服务端先破坏, 方块"突然消失")
        val hasPerk = if (player.level().isClientSide()) {
            ClientPerkFlags.has(MINER_WRIST_PERK)
        } else {
            PerkStateManager.get(player.uuid)?.hasPerk(MINER_WRIST_PERK) == true
        }
        if (!hasPerk) return 1.0f
        return if (isOreBlock(state)) MINER_WRIST_ORE_MULTIPLIER else 1.0f
    }

    /** 矿石判定 (与 DelverPerks.isOreBlock 保持一致, 供 mixin 侧复用) */
    private val ORE_TAGS = listOf(
        net.minecraft.tags.BlockTags.ORES,
    )

    fun isOreBlock(state: net.minecraft.world.level.block.state.BlockState): Boolean {
        if (ORE_TAGS.any { state.`is`(it) }) return true
        val path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.block).path
        return path == "ancient_debris" || path.endsWith("_ore")
    }

    /** 玩家是否持有"破壁人" (基岩可挖, 由 BedrockBreakMixin 调用) */
    fun hasWallbreaker(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("delver_wallbreaker") == true

    /** 玩家是否持有"哈基米" (对苦力怕等效于猫, 由 CatAuraMixin 调用) */
    fun hasCatAura(player: Player): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_cat_aura") == true

    /** 玩家是否持有"地下视野" (bingo 夜视管制器放行用, 由 NightVisionControllerMixin 调用) */
    fun hasNightVisionPerk(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("delver_night_vision") == true

    // ---- "风之步伐": 疾跑加成 (与原版疾跑修饰符同机制, 由 WindStrideMixin 在疾跑状态切换时调用) ----

    private val WIND_STRIDE_MOD = Identifier.fromNamespaceAndPath("random-perks-bingo", "wind_stride_sprint")
    private const val WIND_STRIDE_BONUS = 0.30
    private const val WIND_STRIDE_PERK = "swift_wind_stride"

    /** 疾跑状态变化时: 持有词条 → 挂/摘 +30% 疾跑加成。
     *  ADD_MULTIPLIED_TOTAL 在 26.3 里是逐个相乘 (1.3 × 1.3), 所以 +30% 得到 1.69 倍,
     *  即比原版疾跑再快 30% */
    fun updateWindStride(player: ServerPlayer, sprinting: Boolean) {
        if (PerkStateManager.get(player.uuid)?.hasPerk(WIND_STRIDE_PERK) != true) return
        if (sprinting) applyWindStride(player) else clearWindStride(player)
    }

    /** 挂上疾跑加成 (临时修饰符: 与效果类修饰符一样不随存档保存; 获得词条时正在疾跑也会调用) */
    fun applyWindStride(player: ServerPlayer) {
        val instance = player.getAttribute(Attributes.MOVEMENT_SPEED) ?: return
        instance.removeModifier(WIND_STRIDE_MOD)
        instance.addTransientModifier(
            AttributeModifier(WIND_STRIDE_MOD, WIND_STRIDE_BONUS, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
        )
    }

    /** 清除疾跑加成 */
    fun clearWindStride(player: ServerPlayer) {
        player.getAttribute(Attributes.MOVEMENT_SPEED)?.removeModifier(WIND_STRIDE_MOD)
    }

    // ---- "透视之眼"的代价: 35% 不掉落 ----
    //
    // 关键: 判定必须在**破坏方块流程的最开始**掷一次并记下, 因为
    // PlayerBlockBreakEvents.AFTER (领奖/连锁挖矿等) 在原版生成掉落**之前**触发。
    // 若等到 Block.dropStacks 里才掷骰, onBlockBreak 里的词条读到的是上一次的结果。
    // 所以由 XrayDecisionMixin 在 ServerPlayerInteractionManager.tryBreakBlock 的 HEAD
    // 掷一次, 记下 (tick, pos) → 结果; 掉落入口和各个 onBlockBreak 都读同一份结果。

    private const val XRAY_PERK = "delver_xray_vision"
    private const val XRAY_SUPPRESS_CHANCE = 0.35f

    private const val XRAY_DECISION_KEY = "xray_decision"
    private const val XRAY_DECISION_RESULT_KEY = "xray_decision_result"

    private const val EXTRA_DROP_DECISION_KEY = "extra_drop_decision"
    private const val EXTRA_DROP_RESULT_KEY = "extra_drop_result"

    /**
     * 每次玩家开始破坏方块时调用 (tryBreakBlock HEAD): 一次掷出本次破坏的所有随机判定,
     * 以 (tick, pos) 为键记录下来。
     *
     * <p>必须在流程最开头完成, 因为 PlayerBlockBreakEvents.AFTER (領奖/连锁/3×3)
     * 在原版生成掉落**之前**触发; 让掉落入口和所有 onBlockBreak 读同一份结果。
     */
    fun rollBreakDecisions(
        player: ServerPlayer,
        pos: net.minecraft.core.BlockPos,
        blockState: net.minecraft.world.level.block.state.BlockState,
    ) {
        val state = PerkStateManager.get(player.uuid) ?: return
        val key = decisionKey(player, pos)

        val suppress = state.hasPerk(XRAY_PERK) &&
            !PerkDownsideSuppression.isSuppressed(state, XRAY_PERK) &&
            (player.mainHandItem.`is`(ItemTags.PICKAXES) ||
                (blockState.`is`(BlockTags.MINEABLE_WITH_PICKAXE) || blockState.`is`(net.minecraft.world.level.block.Blocks.BEDROCK)) &&
                    EquivalentTools.countsAs(player, player.mainHandItem, ItemTags.PICKAXES)) &&
            !player.isCreative &&
            player.random.nextFloat() < XRAY_SUPPRESS_CHANCE
        state.memory[XRAY_DECISION_KEY] = key
        state.memory[XRAY_DECISION_RESULT_KEY] = if (suppress) "1" else "0"

        val extraChance = if (player.isCreative) 0f else miningExtraDropChance(player, blockState)
        val doubled = extraChance > 0f && player.random.nextFloat() < extraChance
        state.memory[EXTRA_DROP_DECISION_KEY] = key
        state.memory[EXTRA_DROP_RESULT_KEY] = if (doubled) "1" else "0"
    }

    /** 本次破坏 (指定方块) 的透视判定是否为"不掉落" */
    fun isXraySuppressed(player: ServerPlayer, pos: net.minecraft.core.BlockPos): Boolean =
        decisionResult(player, pos, XRAY_DECISION_KEY, XRAY_DECISION_RESULT_KEY)

    /** 本次破坏 (指定方块) 的额外掉落判定: 命中时整批掉落翻倍 (主方块 + 连锁/3×3 的额外方块) */
    fun isExtraDropDoubled(player: ServerPlayer, pos: net.minecraft.core.BlockPos): Boolean =
        decisionResult(player, pos, EXTRA_DROP_DECISION_KEY, EXTRA_DROP_RESULT_KEY)

    private fun decisionResult(
        player: ServerPlayer,
        pos: net.minecraft.core.BlockPos,
        keyName: String,
        resultName: String,
    ): Boolean {
        val state = PerkStateManager.get(player.uuid) ?: return false
        return state.memory[keyName] == decisionKey(player, pos) &&
            state.memory[resultName] == "1"
    }

    private fun decisionKey(player: ServerPlayer, pos: net.minecraft.core.BlockPos): String =
        "${player.level().getServer().tickCount}:${pos.asLong()}"

    /** 是否是成熟作物 (小麦/胡萝卜/马铃薯/甜菜 + 下界疣) —— "拾穗"/"田园修补"共用 */
    fun isMatureCrop(state: net.minecraft.world.level.block.state.BlockState): Boolean {
        val block = state.block
        if (block is net.minecraft.world.level.block.CropBlock) return block.isMaxAge(state)
        if (block is net.minecraft.world.level.block.NetherWartBlock) {
            return state.getValue(net.minecraft.world.level.block.NetherWartBlock.AGE) >= 3
        }
        return false
    }

    // ---- "老矿工": 挖掘等级 +1 (由 OldMinerMixin 在 PlayerEntity.canHarvest 拦截) ----

    /** 玩家是否持有"老矿工" */
    fun hasOldMiner(player: Player): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("delver_collector") == true

    // ---- "矿脉嗅觉" + "老矿工": 合并概率, 命中时整份掉落翻倍 (由 MiningDropMixin 调用) ----

    private const val VEIN_SCENT_PERK = "delver_vein_scent"
    private const val COLLECTOR_PERK = "delver_collector"

    /** 矿脉嗅觉基础概率 */
    private const val VEIN_SCENT_BASE = 0.18f

    /** 每拥有一个其他深掘词条的概率加成 */
    private const val VEIN_SCENT_PER_ALLY = 0.03f

    internal fun tailwindPercent(others: Int) = 18 + 3 * others.coerceAtLeast(0)

    internal fun veinChance(allies: Int) = VEIN_SCENT_BASE + VEIN_SCENT_PER_ALLY * allies.coerceAtLeast(0)

    /** 老矿工的额外掉落概率 */
    private const val COLLECTOR_CHANCE = 0.40f

    /**
     * 本次挖掘"额外一份"的总概率 (0 = 不触发)。
     *
     * 多个词条的概率**合并为一个**判定: `1 - (1-p1)(1-p2)` —— 等价于"至少命中一个",
     * 但只掷一次随机数、只结算一次时运, 命中时用同一份掉落结果生成两遍。
     *
     * 注意: 透视之眼的抑制在调用方**先**判定, 抑制时直接返回、不会走到这里,
     * 所以"额外份也被透视惩罚"是天然成立的 (不需要再传 suppress 标记)。
     */
    fun miningExtraDropChance(player: Player, blockState: net.minecraft.world.level.block.state.BlockState): Float {
        val state = PerkStateManager.get(player.uuid) ?: return 0f
        var chance = 0f

        if (state.hasPerk(VEIN_SCENT_PERK) && isOreBlock(blockState)) {
            val allies = state.ownedPerks.count {
                it.archetype == com.randomperks.perk.PerkArchetype.DELVER
            } - 1
            val vein = veinChance(allies)
            chance = combineChance(chance, vein)
        }

        if (state.hasPerk(COLLECTOR_PERK) && (isOreBlock(blockState) || isStoneBlock(blockState))) {
            chance = combineChance(chance, COLLECTOR_CHANCE)
        }

        return chance.coerceIn(0f, 1f)
    }

    /** 两个独立概率"至少命中一个"的合并值 */
    private fun combineChance(a: Float, b: Float): Float = 1f - (1f - a) * (1f - b)

    /** "石头"判定 (与 DelverPerks.isStoneBlock 一致) */
    private fun isStoneBlock(state: net.minecraft.world.level.block.state.BlockState): Boolean =
        state.`is`(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD) ||
            state.`is`(net.minecraft.tags.BlockTags.BASE_STONE_NETHER) ||
            state.`is`(net.minecraft.world.level.block.Blocks.COBBLESTONE) ||
            state.`is`(net.minecraft.world.level.block.Blocks.COBBLED_DEEPSLATE)

    // "喵人斧"不走自定义秒杀逻辑 —— 它是一把**金斧 + 锋利 255 + 1 点耐久**,
    // 靠极高等级的附魔本身打出致命伤害 (见 ArtisanPerks.NyaAxe)。

    // ---- "大胃袋": 满饱食度也能吃 (由 BigStomachMixin 在 ConsumableComponent.canConsume 拦截) ----

    /** 玩家是否持有"大胃袋" */
    fun hasBigStomach(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_big_stomach") == true

    // ---- "大背包": 玩家背包内的堆叠上限 ×4 (由 BigBackpackInventoryMixin / BigBackpackSlotMixin 调用) ----

    /** 玩家是否持有"大背包" */
    fun hasBigBackpack(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("artisan_big_backpack") == true

    // ---- "老玩家": 剑的攻击冷却始终蓄满 (由 OldSchoolCombatMixin 在 getAttackCooldownProgress 拦截) ----

    /** 玩家是否持有"老玩家" */
    fun hasOldSchoolCombat(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_veteran") == true

    // ---- "渔者之幸": 钓饵 III、海之眷顾 III 和额外鹦鹉螺壳 ----

    /** 玩家是否持有"渔者之幸" */
    fun hasLuckyFishing(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_lucky_fishing") == true

    /** 原版钓饵每级缩短 5 秒，III 级对应 15 秒（300 tick）。 */
    fun luckyFishingReductionTicks(originalTicks: Int): Int =
        originalTicks.coerceAtLeast(15 * SharedConstants.TICKS_PER_SECOND)

    // ---- "不死鸟": 免疫火焰伤害 (由 PhoenixMixin 在 LivingEntity.damage 拦截) ----

    /** 玩家是否持有"不死鸟" */
    fun hasPhoenix(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("delver_phoenix") == true

    // ---- "无忧的安眠": 在床上爆炸的维度里放大床爆炸 (由 BedBombMixin 调用) ----

    /** 玩家是否持有"无忧的安眠" */
    fun hasCarefreeSleep(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("delver_carefree_sleep") == true

    // ---- "老吴!?" (拟声: 猫叫): 猫主动攻击持词条的玩家 (由 CatTargetMixin / CatFleeMixin 调用) ----

    /** 玩家是否持有"老吴!?" */
    fun hasYowl(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_yowl") == true

    // ---- "天启日" (红): 被他击杀的玩家强制死亡掉落 (由 DoomsdayMixin 调用) ----

    /** 玩家是否持有"天启日" */
    fun hasDoomsday(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("mythic_doomsday") == true

    /** "天启日"效果持续时间: 20 分钟 */
    private const val DOOMSDAY_DURATION_TICKS = 20L * 60L * 20L

    /** 剩余时长 (tick), 每 20 tick 扣一次; 不存在表示效果已结束。
     *  用"剩余时长"而不是绝对 tickCount —— 后者在服务器重启后会算错 */
    internal const val DOOMSDAY_REMAINING_KEY = "doomsday_remaining"

    /** 获得词条时开始计时 */
    fun beginDoomsday(player: ServerPlayer) {
        val state = PerkStateManager.get(player.uuid) ?: return
        state.memory[DOOMSDAY_REMAINING_KEY] = DOOMSDAY_DURATION_TICKS.toString()
    }

    /** 效果立即结束 (被敌方玩家击杀时调用) */
    fun endDoomsday(player: ServerPlayer) {
        PerkStateManager.get(player.uuid)?.memory?.remove(DOOMSDAY_REMAINING_KEY)
    }

    /** 天启日效果是否仍在持续: 持有词条、剩余时间为正 */
    fun hasDoomsdayEffect(player: ServerPlayer): Boolean {
        val state = PerkStateManager.get(player.uuid) ?: return false
        if (!state.hasPerk("mythic_doomsday")) return false
        val remaining = state.memory[DOOMSDAY_REMAINING_KEY]?.toLongOrNull() ?: return false
        return remaining > 0L
    }

    /** 每 20 tick 由词条的 onTick 调用一次 */
    fun tickDoomsday(player: ServerPlayer) {
        val state = PerkStateManager.get(player.uuid) ?: return
        val remaining = state.memory[DOOMSDAY_REMAINING_KEY]?.toLongOrNull() ?: return
        val next = remaining - 20L
        if (next <= 0L) {
            state.memory.remove(DOOMSDAY_REMAINING_KEY)
        } else {
            state.memory[DOOMSDAY_REMAINING_KEY] = next.toString()
        }
    }

    /** "天启日"最多对几次击杀生效 */
    internal const val DOOMSDAY_KILL_LIMIT = 4

    /** 已生效次数记在 state.memory 里, 随对局重置 */
    private const val DOOMSDAY_KILL_KEY = "doomsday_kills"

    internal fun dropsLeft(state: com.randomperks.state.PlayerPerkState) =
        (DOOMSDAY_KILL_LIMIT - (state.memory[DOOMSDAY_KILL_KEY]?.toIntOrNull() ?: 0)).coerceIn(0, DOOMSDAY_KILL_LIMIT)

    /**
     * 记一次由"天启日"触发的强制掉落。
     *
     * @return 是否仍在前 [DOOMSDAY_KILL_LIMIT] 次以内 (之后一直返回 false)
     */
    fun consumeDoomsdayKill(killer: ServerPlayer): Boolean {
        val state = PerkStateManager.get(killer.uuid) ?: return false
        val used = state.memory[DOOMSDAY_KILL_KEY]?.toIntOrNull() ?: 0
        if (used >= DOOMSDAY_KILL_LIMIT) return false
        state.memory[DOOMSDAY_KILL_KEY] = (used + 1).toString()
        com.randomperks.recap.RecapService.recordTrigger(killer, "mythic_doomsday")
        return true
    }

    // ---- "这不是挂?" (紫): 射出的箭自动追踪 (由 HomingArrowMixin 在 PersistentProjectileEntity.tick 中转向) ----

    /** 玩家是否持有"这不是挂?" */
    fun hasHomingBow(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_homing_bow") == true

    // ---- "驯龙高手" (金 · 唤法): 可骑乘其他生物并控制它们使用能力 ----

    /** 玩家是否持有"驯龙高手" */
    fun hasDragonTamer(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("summon_dragon_tamer") == true

    // ---- "雪球大作战" (蓝): 扔出的雪球变大 + 3 伤害 + 击飞 (由 BigSnowballMixin 实现) ----

    /** 玩家是否持有"雪球大作战" */
    fun hasBigSnowball(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("summon_big_snowball") == true

    /** "雪球大作战" 大雪球的 commandTag (服务端标记; commandTags 不同步给客户端) */
    const val BIG_SNOWBALL_TAG = "randomperks_big_snowball"

    /** 该实体是否是"雪球大作战"的大雪球 */
    fun isBigSnowball(entity: Entity): Boolean =
        entity is Snowball && BIG_SNOWBALL_TAG in entity.entityTags()

    // ---- "恶魔契约" (金): 造成伤害翻倍, 受到伤害也翻倍 (由 LivingEntityDamageMixin 调用) ----

    /** 玩家是否持有"恶魔契约" */
    fun hasDemonPact(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_demon_pact") == true

    // ---- "珠光护手" (紫): 每次攻击都暴击 (由 PearlGauntletMixin 在 PlayerEntity.attack 里实现) ----

    /** 玩家是否持有"珠光护手" */
    fun hasPearlGauntlet(player: Player): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_pearl_gauntlet") == true

    // ---- "逃跑计划" (蓝): 受到生物伤害后获得速度 II + 抗性 I (由 PerkWorldEventService 处理) ----

    /** 玩家是否持有"逃跑计划" */
    fun hasEscapePlan(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("swift_escape_plan") == true

    // ---- "良子冲击" (紫): 饱食度满时造成伤害 +50% (由 LivingEntityDamageMixin 调用) ----

    /** 玩家是否持有"良子冲击" */
    fun hasSatiationStrike(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_satiation_strike") == true

    // ---- "宝可梦" (紫): 鸡蛋砸中非 Boss 生物 → 变成刷怪蛋 (由 PokemonEggMixin 实现) ----

    /** 玩家是否持有"宝可梦" */
    fun hasPokemon(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("summon_pokemon") == true

    // ---- "拾穗" (蓝): 收获成熟作物时 50% 额外掉一个随机种子 (由 PerkWorldEventService 处理) ----

    /** 玩家是否持有"拾穗" */
    fun hasGleaning(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_gleaning") == true

    // ---- "TNT 投手" (紫): 手持 TNT 右键改为抛射 (由 TntThrowService 处理) ----

    /** 玩家是否持有"TNT 投手" */
    fun hasTntThrow(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("summon_tnt_throw") == true

    // ---- "骨粉撒花": 对草方块用骨粉时额外长出随机花 ----

    /** 玩家是否持有"骨粉撒花" */
    fun hasBoneMealFlowers(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_bone_meal_flowers") == true

    // ---- "苔藓侵蚀" (金): 攻击敌方玩家时转化对方物品 ----

    /** 玩家是否持有"苔藓侵蚀" */
    fun hasFungalInfection(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_fungal_infection") == true

    // ---- "细嚼慢咽" (绿): 进食食物期间受到伤害 -75% ----

    /** 玩家是否持有"细嚼慢咽" */
    fun hasSlowChewing(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("harvest_slow_chewing") == true

    // ---- "刺猬" (紫): 受到生物伤害时反弹 75% ----

    /** 玩家是否持有"刺猬" */
    fun hasHedgehog(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_hedgehog") == true

    // ---- "急救拳" (紫): 攻击队友时伤害转化为治疗 (由 PerkWorldEventService 的 ALLOW_DAMAGE 处理) ----

    /** 玩家是否持有"急救拳" */
    fun hasFirstAidPunch(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_first_aid_punch") == true

    // ---- "复活甲" (紫): 致命伤害时自动触发不死图腾 ----

    /** 玩家是否持有"复活甲" */
    fun hasReviveArmor(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk(ReviveArmorService.PERK_ID) == true

    // ---- "忠心护主" (紫): 受到的伤害由宠物承受 ----

    /** 玩家是否持有"忠心护主" */
    fun hasLoyalGuard(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk(LoyalGuardService.PERK_ID) == true

    // ---- "不痛不痒" (金): 5 点及以下伤害改为 1 点 ----

    /** 玩家是否持有"不痛不痒" */
    fun hasSmallDamageGuard(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("artisan_barely_a_scratch") == true

    // ---- "野人魔了" (紫): 职业方块把傻子村民变成大师级村民 ----

    /** 玩家是否持有"野人魔了" */
    fun hasSavageMagic(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk(SavageMagicService.PERK_ID) == true

    // ---- "盘丝大仙" (绿): 受到你伤害的蜘蛛获得织网效果 ----

    /** 玩家是否持有"盘丝大仙" */
    fun hasSpiderWeaving(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("hunter_spider_weaving") == true

    // ---- "古拉鲨鱼" (红): 陆地上无法疾跑 ----

    /** 玩家是否持有"古拉鲨鱼" (由 GuraSharkSprintMixin 拦截 setSprinting) */
    fun hasGuraShark(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("swift_gura_shark") == true

    // ---- "冰！" (蓝): 可以食用糖 ----

    /** 玩家是否持有"冰！" (由 EdibleSugarMixin 在 ItemStack 的消耗相关方法上放行) */
    fun hasEdibleSugar(player: ServerPlayer): Boolean =
        PerkStateManager.get(player.uuid)?.hasPerk("swift_edible_sugar") == true
}

