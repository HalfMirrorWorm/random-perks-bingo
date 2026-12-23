package com.randomperks.perk.content

import com.randomperks.effect.PerkEffects
import com.randomperks.effect.PermanentEffects
import com.randomperks.game.BhopRules
import com.randomperks.game.CrawlService
import com.randomperks.game.DashRules
import com.randomperks.game.PerkAbilityService
import com.randomperks.game.PerkBoostQuery
import com.randomperks.game.PerkDownsideSuppression
import com.randomperks.state.PlayerPerkState
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkContext
import com.randomperks.perk.PerkDefinition
import com.randomperks.perk.PerkRarity
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.component.Fireworks
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.resources.Identifier

/**
 * 疾风 SWIFT —— 跑图 / 位移 / 机动。
 */
object SwiftPerks {

    private val MOD_SPEED = Identifier.fromNamespaceAndPath("random-perks-bingo", "swift_speed")
    private val MOD_FALL = Identifier.fromNamespaceAndPath("random-perks-bingo", "swift_feather_fall")
    private val MOD_TAILWIND = Identifier.fromNamespaceAndPath("random-perks-bingo", "swift_tailwind")

    /** 蓝 · 轻装疾行: 移动速度 +8% */
    object Speed : PerkDefinition {
        override val id = "swift_speed"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.FEATHER)

        override fun onAcquire(ctx: PerkContext) = apply(ctx)
        override fun onRespawn(ctx: PerkContext) = apply(ctx)
        private fun apply(ctx: PerkContext) =
            PerkEffects.setAttribute(ctx.player, Attributes.MOVEMENT_SPEED, MOD_SPEED, 0.08, AttributeModifier.Operation.ADD_MULTIPLIED_BASE)

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.MOVEMENT_SPEED, MOD_SPEED)
    }

    /** 蓝 · 疾风: **边走边用** —— 使用物品 (进食/喝药/拉弓/举盾等) 时不再减速, 也不会因此被禁止疾跑。
     *  (原版减速在客户端 LocalPlayer.modifyInput / isSlowDueToUsingItem, 由 UseItemSpeedClientMixin 处理) */
    object UseOnMove : PerkDefinition {
        override val id = "swift_use_on_move"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.COOKED_BEEF)
    }

    /** 紫 · 疾风: **传送时钟** —— 获得一个时钟; 手持右键消耗时钟,
     *  随机传送到当前维度 2000 格以内的安全地面上。 */
    object WaypointClock : PerkDefinition {
        // 旧 id 保留, 分组/联动以 archetype 为准
        override val id = "artisan_waypoint_clock"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.CLOCK)

        override fun onAcquire(ctx: PerkContext) {
            PerkEffects.giveStack(ctx.player, ItemStack(Items.CLOCK))
        }
    }

    /** 蓝 · 柔软鞋底: 摔落伤害 -50% */
    object FeatherFall : PerkDefinition {
        override val id = "swift_feather_fall"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.LEATHER_BOOTS)

        override fun onAcquire(ctx: PerkContext) = apply(ctx)
        override fun onRespawn(ctx: PerkContext) = apply(ctx)
        private fun apply(ctx: PerkContext) =
            PerkEffects.setAttribute(ctx.player, Attributes.FALL_DAMAGE_MULTIPLIER, MOD_FALL, -0.5, AttributeModifier.Operation.ADD_MULTIPLIED_BASE)

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.FALL_DAMAGE_MULTIPLIER, MOD_FALL)
    }

    /** 绿 · 弹簧腿: 跳跃高度提升到约 2 格 (原版默认约 1.25 格) */
    object Jump : PerkDefinition {
        override val id = "swift_jump"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.RABBIT_FOOT)

        private val MOD_JUMP = Identifier.fromNamespaceAndPath("random-perks-bingo", "swift_jump")

        /** 原版跳跃初速度 0.42 → 约 1.25 格; 跳跃高度 ∝ 初速度², 故 0.42 + 0.13 = 0.55 → 约 2.1 格 */
        private const val JUMP_BONUS = 0.13

        override fun onAcquire(ctx: PerkContext) = apply(ctx)
        override fun onRespawn(ctx: PerkContext) = apply(ctx)
        private fun apply(ctx: PerkContext) =
            PerkEffects.setAttribute(ctx.player, Attributes.JUMP_STRENGTH, MOD_JUMP, JUMP_BONUS)

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.JUMP_STRENGTH, MOD_JUMP)
    }

    /** 紫 · 风之步伐: 疾跑速度比原版疾跑再快 30% (1.3 → 1.69 倍基础速度) ——
     *  与原版疾跑加成同机制 (属性修饰符), 由 WindStrideMixin / WindStrideClientMixin
     *  在疾跑状态切换时挂/摘 (无轮询, 即开即停) */
    object WindStride : PerkDefinition {
        override val id = "swift_wind_stride"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.SUGAR)

        /** 获得时若正在疾跑, 立即生效 (否则等下一次疾跑状态切换) */
        override fun onAcquire(ctx: PerkContext) {
            if (ctx.player.isSprinting) PerkBoostQuery.applyWindStride(ctx.player)
        }

        override fun onRemove(ctx: PerkContext) = PerkBoostQuery.clearWindStride(ctx.player)
    }

    /** 紫 · 顺风而行: 移动速度 +18%, 每个其他疾风词条额外 +3% (流派联动; 词条列表变化时即时重算, 无定时轮询) */
    object Tailwind : PerkDefinition {
        override val id = "swift_tailwind"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.PHANTOM_MEMBRANE)

        override fun onAcquire(ctx: PerkContext) = apply(ctx)
        override fun onRespawn(ctx: PerkContext) = apply(ctx)

        /** 获得/移除任一词条时即时重算 (替代每秒轮询) */
        override fun onPerkListChanged(ctx: PerkContext) = apply(ctx)

        private fun apply(ctx: PerkContext) {
            val allies = (ctx.countArchetype(PerkArchetype.SWIFT) - 1).coerceAtLeast(0)
            val bonus = PerkBoostQuery.tailwindPercent(allies) / 100.0
            PerkEffects.setAttribute(ctx.player, Attributes.MOVEMENT_SPEED, MOD_TAILWIND, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_BASE)
        }

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.MOVEMENT_SPEED, MOD_TAILWIND)
    }

    /** 紫 · 疾风: 空中可以再跳跃一次 (每段离地一次, 水中不可用;
     *  由 PerkAbilityService + PlayerLandingMixin 实现) */
    object DoubleJump : PerkDefinition {
        override val id = "swift_double_jump"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.SLIME_BALL)

        /** 重生后复位"每段离地一次"标记 (新实体的空中状态已重置) */
        override fun onRespawn(ctx: PerkContext) = PerkAbilityService.clearDoubleJumpUsed(ctx.player)
    }

    /** 金 · 疾风 · 质变: 获得一只**剩余 3/4 耐久**的鞘翅和 2 个烟花火箭, 移动速度降低 30%。 */
    object ElytraBond : PerkDefinition {
        override val id = "swift_elytra_bond"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.ELYTRA)

        private val MOD_SPEED = Identifier.fromNamespaceAndPath("random-perks-bingo", "elytra_bond_speed")
        private const val SPEED_PENALTY = -0.3

        override fun onAcquire(ctx: PerkContext) {
            applySpeed(ctx)

            val elytra = ItemStack(Items.ELYTRA)
            // 最大耐久 432 → 扣掉 1/4 = 108, 剩余 324 (3/4)
            elytra.damageValue = elytra.maxDamage / 4
            PerkEffects.giveStack(ctx.player, elytra)

            // 附赠 2 个烟花火箭 (飞行时长 2) —— 没有 FIREWORKS 组件的裸火箭是废品, 飞不了
            val rocket = ItemStack(Items.FIREWORK_ROCKET, 2)
            rocket.set(DataComponents.FIREWORKS, Fireworks(2, emptyList()))
            PerkEffects.giveStack(ctx.player, rocket)
        }

        override fun onRespawn(ctx: PerkContext) = applySpeed(ctx)

        /** 移动速度降低 30% (总速度 x0.7); "净化"后不再降低 */
        private fun applySpeed(ctx: PerkContext) = refresh(ctx.player, ctx.state)

        fun refresh(player: ServerPlayer, state: PlayerPerkState) {
            if (PerkDownsideSuppression.isSuppressed(state, id)) {
                PerkEffects.removeAttribute(player, Attributes.MOVEMENT_SPEED, MOD_SPEED)
            } else {
                PerkEffects.setAttribute(
                    player, Attributes.MOVEMENT_SPEED, MOD_SPEED,
                    SPEED_PENALTY, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
                )
            }
        }

        override fun onRemove(ctx: PerkContext) {
            PerkEffects.removeAttribute(ctx.player, Attributes.MOVEMENT_SPEED, MOD_SPEED)
        }
    }

    /** 绿 · 疾风: 仅在受到**致命**摔落伤害时, 背包里的水桶会像不死图腾一样救你一命
     *  (只消耗水, 保留空桶; 带"水桶上浮旋转"的图腾式演出) */
    object LifeBucket : PerkDefinition {
        override val id = "swift_life_bucket"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.WATER_BUCKET)
        // 效果由 FallBucketMixin 实现 (仅摔落伤害)
    }

    /** 红 · 疾风: **古拉鲨鱼** —— 获得一把**激流 II** 的三叉戟 —— 在水中或雨中按住右键即可朝准星
     *  方向高速冲出; 并永久获得**海豚祝福**; 在水中/雨中每秒续一次**潮涌能量**
     *  (自带水下呼吸 + 水下速掘).
     *
     *  潮涌能量故意**不做成永久效果**: 1.21.7 里它的加速与呼吸判定本身不看环境,
     *  "只在水里生效"完全靠原版导管方块**只给站在水/雨中的玩家续期**来保证 ——
     *  所以这里照抄原版: 每秒检查一次, 只有 `isTouchingWaterOrRain` 时才续 260 tick,
     *  上岸约 13 秒后自然失效。
     *
     *  代价: **陆地上无法疾跑** (GuraSharkSprintMixin 在 setSprinting 的 HEAD 拦截,
     *  客户端另有 GuraSharkSprintClientMixin 清理上岸后残留的疾跑标记;
     *  水里/雨中不受限制, 创意飞行也不拦)。 */
    object GuraShark : PerkDefinition {
        override val id = "swift_gura_shark"
        override val rarity = PerkRarity.RED
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.TRIDENT)

        private const val RIPTIDE_LEVEL = 2

        override fun onAcquire(ctx: PerkContext) {
            val trident = ItemStack(Items.TRIDENT)
            PerkEffects.enchant(ctx.player, trident, Enchantments.RIPTIDE, RIPTIDE_LEVEL)
            PerkEffects.giveStack(ctx.player, trident)
            applyPermanent(ctx)
        }

        override fun onRespawn(ctx: PerkContext) = applyPermanent(ctx)

        /** 描述写明海豚祝福与潮涌能量都是永久 —— 都挂无限时长,
         *  不再"只在水里/雨里续 13 秒、上岸就掉" */
        private fun applyPermanent(ctx: PerkContext) {
            PerkEffects.permanentEffect(ctx.player, MobEffects.DOLPHINS_GRACE, 0)
            PerkEffects.permanentEffect(ctx.player, MobEffects.CONDUIT_POWER, 0)
        }

        override fun onRemove(ctx: PerkContext) {
            PermanentEffects.removePermanent(ctx.player, MobEffects.DOLPHINS_GRACE, 0)
            PermanentEffects.removePermanent(ctx.player, MobEffects.CONDUIT_POWER, 0)
        }
    }

    /** 紫 · 疾风: **骑兵** —— 获得一把**突进 III** 的铁矛;
     *  接触到水时会获得**缓慢 I** (离开水面后约 2 秒自然消失)。
     *  被"净化"选中后不再受水缓慢影响。 */
    object Cavalry : PerkDefinition {
        override val id = "swift_cavalry"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.IRON_SPEAR)

        private const val LUNGE_LEVEL = 3

        /** 短时长反复续期: 离开水后自然过期。
         *  不用 removeEffect 手动摘 —— 那会把玩家自己喝的缓慢药水也一起摘掉。 */
        private const val WATER_SLOWNESS_TICKS = 40

        override fun onAcquire(ctx: PerkContext) {
            val spear = ItemStack(Items.IRON_SPEAR)
            PerkEffects.enchant(ctx.player, spear, Enchantments.LUNGE, LUNGE_LEVEL)
            PerkEffects.giveStack(ctx.player, spear)
        }

        override fun onTick(ctx: PerkContext) {
            if (!ctx.player.isInWater) return
            if (PerkDownsideSuppression.isSuppressed(ctx.state, id)) return
            ctx.player.addEffect(MobEffectInstance(MobEffects.SLOWNESS, WATER_SLOWNESS_TICKS, 0))
        }
    }

    /** 蓝 · 疾风: **全向移动** —— 八个方向都能疾跑, 而不是单纯加移速。
     *
     *  原版疾跑判定只认"前进": ClientPlayerEntity 的 canStartSprinting / shouldStopSprinting /
     *  shouldStopSwimSprinting 里用的都是 input.hasForwardMovement(), 所以侧移和后退永远跑不起来。
     *  OmnimovementMixin 在客户端把这一条换成"任意方向有输入", 于是 W/A/S/D 与四个斜向
     *  都能进入并保持疾跑 (疾跑本身的 +30% 仍由原版 LivingEntity.setSprinting 挂)。 */
    object Omnimovement : PerkDefinition {
        override val id = "swift_omnimovement"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.FEATHER)

        /**
         * 【兼容清理 · 可移除】旧实现给的是常驻 +30% 移速修饰符, 而且用 addPersistentModifier
         * 写进了玩家 NBT。现版本改成"放行疾跑判定"后不再需要它, 这里保留清理只为抹掉**旧存档**
         * 里残留的修饰符 (旧版客户端曾获得过该词条的玩家)。
         *
         * 何时可以删掉这三行 + [LEGACY_SPEED]: 确认没有玩家存档还带着旧版残留时
         * (旧版已停止分发一段时间, 且没有玩家从旧版本升级上来)。
         */
        private val LEGACY_SPEED = Identifier.fromNamespaceAndPath("random-perks-bingo", "omnimovement_speed")

        override fun onAcquire(ctx: PerkContext) = clearLegacy(ctx)
        override fun onRespawn(ctx: PerkContext) = clearLegacy(ctx)
        override fun onRemove(ctx: PerkContext) = clearLegacy(ctx)

        private fun clearLegacy(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.MOVEMENT_SPEED, LEGACY_SPEED)
    }

    /** 蓝 · 疾风: **冰！** —— 你可以**食用糖**, 吃完获得 15 秒速度 I。
     *  糖本身没有食物组件, 由 EdibleSugarMixin 在 ItemStack 的消耗相关方法上按玩家放行,
     *  非持有者完全不受影响。 */
    object EdibleSugar : PerkDefinition {
        override val id = "swift_edible_sugar"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.SUGAR)
    }

    /** 紫 · 疾风：水平速度由地面摩擦与方向加速决定。 */
    object Bhop : PerkDefinition {
        override val id = BhopRules.PERK_ID
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.RABBIT_HIDE)
    }

    /** 蓝 · 疾风：在地面连按四次潜行键切换趴下。 */
    object Crawl : PerkDefinition {
        override val id = CrawlService.PERK_ID
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.OAK_TRAPDOOR)

        override fun onRespawn(ctx: PerkContext) = CrawlService.stop(ctx.player, ctx.state)
        override fun onRemove(ctx: PerkContext) = CrawlService.stop(ctx.player, ctx.state)
    }

    /** 金 · 疾风: **冲刺** —— 在空中按下潜行键，朝视线方向冲刺，冷却 3 秒。
     *  由客户端 AbilityHandler 检测按键, 服务端 PerkAbilityService.handleDash 验证并施加冲量。 */
    object Dash : PerkDefinition {
        override val id = DashRules.PERK_ID
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.WIND_CHARGE)

        // 读档和重生都会重挂词条。即使已就绪也要清掉客户端先前预测的冷却。
        override fun onRespawn(ctx: PerkContext) {
            val now = ctx.player.level().getServer().tickCount.toLong()
            ctx.player.connection.send(DashRules.cooldownPacket(now, ctx.state.cooldowns[id] ?: 0L))
        }
    }

    /** 金 · 疾风: **自动搭路** —— 手持圆石时, 自动在脚下铺设圆石。
     *  放置由客户端 AutoBridgeClient 走原版 `interactBlock` 完成 (本地先预测 + 服务端权威校验),
     *  服务端每 tick 直接 setBlockState 会让客户端先预测下落再被纠正, 出现位置回弹。 */
    object AutoBridge : PerkDefinition {
        override val id = "swift_auto_bridge"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.COBBLESTONE)
    }

    /** 蓝 · 疾风: **深海之息** —— 永久水下呼吸 */
    object DeepBreath : PerkDefinition {
        override val id = "swift_deep_breath"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.TURTLE_HELMET)

        override fun onAcquire(ctx: PerkContext) = apply(ctx)
        override fun onRespawn(ctx: PerkContext) = apply(ctx)
        private fun apply(ctx: PerkContext) =
            PerkEffects.permanentEffect(ctx.player, MobEffects.WATER_BREATHING, 0)

        override fun onRemove(ctx: PerkContext) =
            PermanentEffects.removePermanent(ctx.player, MobEffects.WATER_BREATHING, 0)
    }

    /** 蓝 · 疾风: **逃跑计划** —— 受到生物伤害后, 自动获得速度 II 与抗性提升 I, 持续 10 秒。
     *  (触发逻辑在 PerkWorldEventService 的 ServerLivingEntityEvents.AFTER_DAMAGE) */
    object EscapePlan : PerkDefinition {
        override val id = "swift_escape_plan"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.RABBIT_FOOT)
    }

    /** 蓝 · 疾风：疾跑接触水面时连续弹跳。 */
    object WaterSkip : PerkDefinition {
        override val id = "swift_water_skip"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.LILY_PAD)
    }

    /** 攀岩 */
    object Climbing : PerkDefinition {
        override val id = "swift_climbing"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.LADDER)
    }

    /** 翻越 */
    object Vault : PerkDefinition {
        override val id = "swift_vault"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.OAK_FENCE)
    }

    /** 雪地靴 */
    object SnowBoots : PerkDefinition {
        override val id = "swift_snow_boots"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.SWIFT
        override fun icon() = ItemStack(Items.LEATHER_BOOTS)
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.NightAndPack.removeBoots(ctx.player)
    }

    fun registerAll() {
        com.randomperks.perk.PerkRegistry.register(SnowBoots)
        com.randomperks.perk.PerkRegistry.register(Climbing)
        com.randomperks.perk.PerkRegistry.register(Vault)
        com.randomperks.perk.PerkRegistry.register(WaterSkip)
        com.randomperks.perk.PerkRegistry.register(AutoBridge)
        com.randomperks.perk.PerkRegistry.register(DeepBreath)
        com.randomperks.perk.PerkRegistry.register(EscapePlan)
        com.randomperks.perk.PerkRegistry.register(Speed)
        com.randomperks.perk.PerkRegistry.register(UseOnMove)
        com.randomperks.perk.PerkRegistry.register(WaypointClock)
        com.randomperks.perk.PerkRegistry.register(FeatherFall)
        com.randomperks.perk.PerkRegistry.register(Jump)
        com.randomperks.perk.PerkRegistry.register(WindStride)
        com.randomperks.perk.PerkRegistry.register(Tailwind)
        com.randomperks.perk.PerkRegistry.register(DoubleJump)
        com.randomperks.perk.PerkRegistry.register(ElytraBond)
        com.randomperks.perk.PerkRegistry.register(LifeBucket)
        com.randomperks.perk.PerkRegistry.register(GuraShark)
        com.randomperks.perk.PerkRegistry.register(Cavalry)
        com.randomperks.perk.PerkRegistry.register(Omnimovement)
        com.randomperks.perk.PerkRegistry.register(EdibleSugar)
        com.randomperks.perk.PerkRegistry.register(Bhop)
        com.randomperks.perk.PerkRegistry.register(Crawl)
        com.randomperks.perk.PerkRegistry.register(Dash)
    }
}
