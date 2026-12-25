package com.randomperks.perk.content

import com.randomperks.state.PlayerPerkState

import com.randomperks.effect.PerkEffects
import com.randomperks.game.GlowMarkService
import com.randomperks.game.NukeExplosionService
import com.randomperks.game.PerkApplicationHistory
import com.randomperks.game.PerkCounterService
import com.randomperks.game.PerkDownsideSuppression
import com.randomperks.game.PerkSession
import com.randomperks.game.PerkTargets
import com.randomperks.state.PerkStateManager
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.alchemy.PotionContents
import java.util.UUID
import com.randomperks.mixin.MobLootInvoker
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkContext
import com.randomperks.perk.PerkDefinition
import com.randomperks.perk.PerkRegistry
import com.randomperks.perk.PerkRarity
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.ServerLevel
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.Level
import com.randomperks.recap.RecapService

/**
 * 猎杀 HUNTER —— 战斗 / 怪物掉落。
 */
object HunterPerks {

    private val MOD_ATTACK = Identifier.fromNamespaceAndPath("random-perks-bingo", "hunter_strength")
    private val MOD_HEALTH = Identifier.fromNamespaceAndPath("random-perks-bingo", "hunter_health")

    /** 蓝 · 猎人直觉: **对怪物**造成的伤害 +25% (结算在 LivingEntityDamageMixin)。
     *  旧实现是全局攻击力 +25% 的持久化修饰符, 获得/重生/失去时都清一遍, 免老存档残留。 */
    object Strength : PerkDefinition {
        override val id = "hunter_strength"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.IRON_SWORD)

        override fun onAcquire(ctx: PerkContext) = clearLegacy(ctx)
        override fun onRespawn(ctx: PerkContext) = clearLegacy(ctx)
        override fun onRemove(ctx: PerkContext) = clearLegacy(ctx)

        private fun clearLegacy(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.ATTACK_DAMAGE, MOD_ATTACK)
    }

    /** 蓝 · 强壮体魄: 最大生命 +4 */
    object Vitality : PerkDefinition {
        override val id = "hunter_vitality"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.GOLDEN_APPLE)

        override fun onAcquire(ctx: PerkContext) {
            apply(ctx)
            ctx.player.heal(4f)
        }

        override fun onRespawn(ctx: PerkContext) {
            apply(ctx)
            // 原版重生会把血量设成"当时的最大值"(20) —— ServerPlayerEntity.copyFrom 的 alive=false 分支,
            // 而 Fabric 的 AFTER_RESPAWN 在 copyFrom 之后才触发; 不补的话重生后永远是 20/24
            ctx.player.heal(4f)
        }

        private fun apply(ctx: PerkContext) =
            PerkEffects.setAttribute(ctx.player, Attributes.MAX_HEALTH, MOD_HEALTH, 4.0, AttributeModifier.Operation.ADD_VALUE)

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.MAX_HEALTH, MOD_HEALTH)
    }

    /** 紫 · 急救拳: 攻击同队玩家时, 伤害不生效, 改为给对方回复等量生命
     *  (结算在 PerkWorldEventService 的 ALLOW_DAMAGE, 取消伤害前先把 amount 转成治疗) */
    object FirstAidPunch : PerkDefinition {
        override val id = "hunter_first_aid_punch"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.GLISTERING_MELON_SLICE)
    }

    /** 蓝 · 战地急救: 击杀生物回复 2 生命 */
    object Vampire : PerkDefinition {
        override val id = "hunter_vampire"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.DYE.red())

        override fun onKill(ctx: PerkContext, victim: LivingEntity) {
            ctx.player.heal(2f)
            RecapService.recordTrigger(ctx.player, id)
        }
    }

    /** 紫 · 剥皮专家: 击杀怪物 30% 额外掉落一件战利品
     *  —— 以**真实掉落物**形态落在怪物死亡位置 (带默认拾取延迟), 奖池为常见材料 + 中档材料 */
    object Scavenger : PerkDefinition {
        override val id = "hunter_scavenger"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.BONE)

        /** 奖池 (物品 → 权重): 常见材料权重 3、中档材料权重 1
         *  —— 常见 6 项×3 = 18, 中档 8 项×1 = 8 → 常见占 69%、中档占 31% */
        private val loot = listOf(
            Items.BONE to 3, Items.STRING to 3, Items.LEATHER to 3,
            Items.ROTTEN_FLESH to 3, Items.FEATHER to 3, Items.GUNPOWDER to 3,
            Items.SPIDER_EYE to 1, Items.SLIME_BALL to 1, Items.MAGMA_CREAM to 1, Items.COBWEB to 1,
            Items.PHANTOM_MEMBRANE to 1, Items.BLAZE_POWDER to 1, Items.ENDER_PEARL to 1, Items.GHAST_TEAR to 1,
        )

        private val lootTotalWeight = loot.sumOf { it.second }

        /** 按权重随机抽一件 */
        private fun rollLoot(random: net.minecraft.util.RandomSource): net.minecraft.world.item.Item {
            var roll = random.nextInt(lootTotalWeight)
            for ((item, weight) in loot) {
                if (roll < weight) return item
                roll -= weight
            }
            error("loot pool weights exhausted")
        }

        override fun onKill(ctx: PerkContext, victim: LivingEntity) {
            // 防御: 允许被其它词条复用抽奖函数, 但必须先确认自己真的拥有该词条
            if (!ctx.state.hasPerk(id)) return
            // "怪物"必须用 Monster 接口判定: HostileEntity 只是个抽象类, 史莱姆 / 岩浆怪 / 恶魂 /
            // 幻翼 / 潜影贝 / 疣猪兽 / 末影龙 都只实现 Monster 接口而不继承它, 用类判定会把这批全漏掉
            if (victim !is Enemy) return
            if (ctx.player.random.nextFloat() >= 0.30f) return
            val world = ctx.player.level() as? ServerLevel ?: return
            victim.spawnAtLocation(world, ItemStack(rollLoot(ctx.player.random)))
            RecapService.recordTrigger(ctx.player, id)
        }
    }

    /** 蓝 · 灵魂收割: 击杀 10% 概率额外掉落**与该怪物对应**的战利品 (僵尸只掉僵尸会有的东西) */
    object SoulHarvest : PerkDefinition {
        override val id = "hunter_soul_harvest"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.NETHER_STAR)

        private const val CHANCE = 0.10f

        override fun onKill(ctx: PerkContext, victim: LivingEntity) {
            if (!ctx.state.hasPerk(id)) return
            // 同"剥皮专家": 用 Monster 接口判定 (HostileEntity 会漏掉史莱姆/恶魂/幻翼/末影龙等)
            if (victim !is Enemy) return
            if (ctx.player.random.nextFloat() >= CHANCE) return

            val world = ctx.player.level() as? ServerLevel ?: return
            val prizes = prizesFor(victim)
            if (prizes.isNotEmpty()) {
                // 有专属条目: 直接以掉落物形态落在怪物死亡位置
                prizes.forEach { victim.spawnAtLocation(world, it) }
            } else {
                // 未收录的怪物 (蠹虫/末影龙/凋灵/模组怪等): 回退成"让它自己的战利品表再滚一次",
                // 掉出来的东西天生与这只怪对应
                val source = victim.lastDamageSource ?: return
                (victim as? MobLootInvoker)?.invokeDropLoot(world, source, true)
            }
            RecapService.recordTrigger(ctx.player, id)
            ctx.player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("random-perks-bingo.message.loot_bag"), false)
        }

        /**
         * 每种怪物的"灵魂战利品" —— 全部取自它自己的原版掉落表, 但**加量**,
         * 并把原本的稀有掉落 (头颅 / 唱片 / 蛙明灯 / 湿海绵 / 不死图腾 / 不祥之瓶) 转成稳定奖励,
         * 让 10% 的触发真正有实感。
         *
         * 依据: 1.21.7 的 `data/minecraft/loot_table/entities/` 下各实体的战利品表。
         */
        private fun prizesFor(victim: LivingEntity): List<ItemStack> = when (victim.type) {
            EntityTypes.ZOMBIE, EntityTypes.HUSK, EntityTypes.ZOMBIE_VILLAGER -> listOf(
                ItemStack(Items.IRON_INGOT, 3), ItemStack(Items.ROTTEN_FLESH, 16),
            )
            EntityTypes.DROWNED -> listOf(
                ItemStack(Items.COPPER_INGOT, 4), ItemStack(Items.ROTTEN_FLESH, 16),
            )
            EntityTypes.SKELETON, EntityTypes.STRAY, EntityTypes.BOGGED -> listOf(
                ItemStack(Items.BONE, 8), ItemStack(Items.ARROW, 16),
            )
            EntityTypes.CREEPER -> listOf(
                ItemStack(Items.GUNPOWDER, 8), ItemStack(Items.MUSIC_DISC_CAT),
            )
            EntityTypes.SPIDER, EntityTypes.CAVE_SPIDER -> listOf(
                ItemStack(Items.STRING, 8), ItemStack(Items.SPIDER_EYE, 2),
            )
            EntityTypes.ENDERMAN -> listOf(ItemStack(Items.ENDER_PEARL, 4))
            EntityTypes.BLAZE -> listOf(ItemStack(Items.BLAZE_ROD, 4))
            EntityTypes.GHAST -> listOf(
                ItemStack(Items.GHAST_TEAR, 2), ItemStack(Items.GUNPOWDER, 8),
            )
            EntityTypes.WITHER_SKELETON -> listOf(
                ItemStack(Items.WITHER_SKELETON_SKULL), ItemStack(Items.COAL, 8),
            )
            EntityTypes.ZOMBIFIED_PIGLIN -> listOf(
                ItemStack(Items.GOLD_INGOT, 4), ItemStack(Items.GOLD_NUGGET, 16),
            )
            EntityTypes.PIGLIN -> listOf(ItemStack(Items.GOLD_INGOT, 4))
            EntityTypes.MAGMA_CUBE -> listOf(
                ItemStack(Items.MAGMA_CREAM, 4), ItemStack(Items.OCHRE_FROGLIGHT),
            )
            EntityTypes.SLIME -> listOf(ItemStack(Items.SLIME_BALL, 8))
            EntityTypes.PHANTOM -> listOf(ItemStack(Items.PHANTOM_MEMBRANE, 4))
            EntityTypes.GUARDIAN -> listOf(
                ItemStack(Items.PRISMARINE_CRYSTALS, 4), ItemStack(Items.COD, 4),
            )
            EntityTypes.ELDER_GUARDIAN -> listOf(
                ItemStack(Items.WET_SPONGE), ItemStack(Items.PRISMARINE_CRYSTALS, 4),
            )
            EntityTypes.SHULKER -> listOf(ItemStack(Items.SHULKER_SHELL, 2))
            EntityTypes.WITCH -> listOf(
                ItemStack(Items.GLOWSTONE_DUST, 8), ItemStack(Items.REDSTONE, 8),
            )
            EntityTypes.PILLAGER -> listOf(ItemStack(Items.OMINOUS_BOTTLE, 2))
            EntityTypes.VINDICATOR -> listOf(ItemStack(Items.EMERALD, 4))
            EntityTypes.EVOKER -> listOf(
                ItemStack(Items.TOTEM_OF_UNDYING), ItemStack(Items.EMERALD, 4),
            )
            EntityTypes.RAVAGER -> listOf(ItemStack(Items.SADDLE))
            else -> emptyList()
        }
    }

    /** 蓝 · 猎杀: 未穿护甲时攻击力 +25% (高风险高收益; 鞘翅不算护甲) */
    object BareRage : PerkDefinition {
        override val id = "hunter_bare_rage"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.DIAMOND_SWORD)

        private val MOD_BARE_RAGE = Identifier.fromNamespaceAndPath("random-perks-bingo", "hunter_bare_rage")

        override fun onAcquire(ctx: PerkContext) = refresh(ctx)
        override fun onRespawn(ctx: PerkContext) = refresh(ctx)

        /** 穿/脱护甲的**瞬间**重算 —— EquipmentChangeMixin(手上换) + PlayerInventoryEquipMixin(界面里拖)
         *  两条路径都分发事件, 与"铁皮"同一机制, 不再每秒轮询 */
        override fun onEquipmentChange(ctx: PerkContext) = refresh(ctx)

        private fun refresh(ctx: PerkContext) {
            if (PerkEffects.hasNoArmor(ctx.player)) {
                PerkEffects.setAttribute(
                    ctx.player, Attributes.ATTACK_DAMAGE, MOD_BARE_RAGE,
                    0.25, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
                )
            } else {
                PerkEffects.removeAttribute(ctx.player, Attributes.ATTACK_DAMAGE, MOD_BARE_RAGE)
            }
        }

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.ATTACK_DAMAGE, MOD_BARE_RAGE)
    }

    /** 金 · 猎杀: 始终标记**距离最近**的敌方玩家 (每秒跟随切换) —— 持续显示其方位/坐标/距离并高亮轮廓;
     *  **目标 256 格以内**时移速 +50% */
    object MarkedPrey : PerkDefinition {
        override val id = "hunter_marked_prey"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.COMPASS)

        private val MOD_SPEED = Identifier.fromNamespaceAndPath("random-perks-bingo", "marked_prey_speed")
        private const val TARGET_KEY = "marked_prey_target"

        /** 在目标这个距离内就常驻 +50% 移速 */
        private const val SPEED_RADIUS = 256

        override fun onAcquire(ctx: PerkContext) = markTarget(ctx)

        override fun onTick(ctx: PerkContext) = refresh(ctx)

        override fun onRespawn(ctx: PerkContext) = refresh(ctx)

        private fun refresh(ctx: PerkContext) {
            val player = ctx.player

            // **始终跟随当前最近的敌人**: 每秒重新评估一次, 最近的人换了就立刻切换目标
            val target = nearestEnemy(player)
            if (target == null) {
                // 场上没有敌人 (全部离线, 或只剩自己): 清掉加速与标记, 有人上线后会自动重新锁定
                PerkEffects.removeAttribute(player, Attributes.MOVEMENT_SPEED, MOD_SPEED)
                ctx.state.memory.remove(TARGET_KEY)
                return
            }

            // 记下当前目标 id (仅供调试/其他词条参考; 加速只看距离, 不再需要距离基准)
            ctx.state.memory[TARGET_KEY] = target.uuid.toString()

            // 跨维度: 两个世界的坐标硬算出来的距离/方位没有意义 → 只提示目标在哪个维度, 不给加速
            if (target.level() !== player.level()) {
                PerkEffects.removeAttribute(player, Attributes.MOVEMENT_SPEED, MOD_SPEED)
                player.sendSystemMessage(
                    Component.translatable(
                        "random-perks-bingo.message.prey_tracker_dimension",
                        target.name,
                        dimensionName(target.level()),
                    ),
                    true,
                )
                return
            }

            // 轮廓高亮: 仅同队可见 (每秒刷新, 5 秒过期)
            GlowMarkService.markFor(GlowMarkService.teamViewers(player), target, 5_000L)

            // **在目标 256 格以内就常驻 +50% 移速**
            // (旧逻辑是"这一秒比上一秒更近才加速", 走动/绕圈时会反复开关, 手感很差)
            val dist = player.position().distanceTo(target.position()).toInt()
            if (dist <= SPEED_RADIUS) {
                PerkEffects.setAttribute(
                    player, Attributes.MOVEMENT_SPEED, MOD_SPEED,
                    0.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
                )
            } else {
                PerkEffects.removeAttribute(player, Attributes.MOVEMENT_SPEED, MOD_SPEED)
            }

            // actionbar: 方位 + 坐标 + 距离
            player.sendSystemMessage(
                Component.translatable(
                    "random-perks-bingo.message.prey_tracker",
                    target.name,
                    dist,
                    target.blockPosition().x,
                    target.blockPosition().z,
                    directionHint(player.position().x, player.position().z, target.position().x, target.position().z),
                ),
                true,
            )
        }

        /** 当前**距离最近**的敌方在线玩家 (以原版队伍判断归属; 无队伍时视为全体为敌)。
         *  距离只在同维度内可比 (跨维度坐标无意义) → 同维度有敌人时取其中最近的;
         *  同维度一个敌人都没有时, 才退化为其他维度中的一名。 */
        private fun nearestEnemy(player: ServerPlayer): ServerPlayer? {
            val server = player.level().getServer()
            val myTeam = player.team?.name
            val enemies = server.playerList.players.filter { other ->
                !other.isSpectator &&
                    other.uuid != player.uuid &&
                    (myTeam == null || other.team?.name != myTeam)
            }
            if (enemies.isEmpty()) return null
            return enemies.filter { it.level() === player.level() }
                .minByOrNull { it.position().distanceToSqr(player.position()) }
                ?: enemies.first()
        }

        /** 获得词条时立即锁定当前最近的敌人 (之后由 refresh 每秒跟随切换) */
        private fun markTarget(ctx: PerkContext) {
            val target = nearestEnemy(ctx.player) ?: return
            ctx.state.memory[TARGET_KEY] = target.uuid.toString()
        }

        internal fun trackedTarget(player: ServerPlayer, state: PlayerPerkState): ServerPlayer? {
            val id = state.memory[TARGET_KEY] ?: return null
            val uuid = runCatching { java.util.UUID.fromString(id) }.getOrNull() ?: return null
            return player.level().getServer().playerList.getPlayer(uuid)
        }

        internal fun boosted(player: ServerPlayer) =
            player.getAttribute(Attributes.MOVEMENT_SPEED)?.getModifier(MOD_SPEED) != null

        /** 方位提示 (N/S/E/W 组合; MC 中 +Z 为南, +X 为东) */
        private fun directionHint(px: Double, pz: Double, tx: Double, tz: Double): String {
            val dx = tx - px
            val dz = tz - pz
            val ns = when {
                dz > 8.0 -> "S"
                dz < -8.0 -> "N"
                else -> ""
            }
            val ew = when {
                dx > 8.0 -> "E"
                dx < -8.0 -> "W"
                else -> ""
            }
            return (ns + ew).ifEmpty { "~" }
        }

        /** 维度显示名 (原版三维度走本地化; 其他维度直接显示 id) */
        private fun dimensionName(world: Level): Component = when (world.dimension()) {
            Level.OVERWORLD -> Component.translatable("random-perks-bingo.dimension.overworld")
            Level.NETHER -> Component.translatable("random-perks-bingo.dimension.nether")
            Level.END -> Component.translatable("random-perks-bingo.dimension.end")
            else -> Component.literal(world.dimension().identifier().toString())
        }

        override fun onRemove(ctx: PerkContext) {
            PerkEffects.removeAttribute(ctx.player, Attributes.MOVEMENT_SPEED, MOD_SPEED)
            ctx.state.memory.remove(TARGET_KEY)
        }
    }

    /** 蓝 · 猎杀: 每击杀一只生物, 立即恢复 2 点饥饿值与 2 点饱和度 */
    object Predator : PerkDefinition {
        override val id = "hunter_predator"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.COOKED_BEEF)

        override fun onKill(ctx: PerkContext, victim: LivingEntity) {
            // add(food, saturationModifier): 饱和度增量 = food * saturationModifier * 2
            ctx.player.foodData.eat(2, 0.5f)
            RecapService.recordTrigger(ctx.player, id)
        }
    }

    /** 紫 · 猎杀: 每击杀一名**敌方玩家** (非自己/非同队), 永久 +2 最大生命;
     *  通过本词条最多累计 +20 (10 颗心), 重生保留 */
    object Headhunter : PerkDefinition {
        override val id = "hunter_headhunter"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.PLAYER_HEAD)

        private val MOD_MAX_HEALTH = Identifier.fromNamespaceAndPath("random-perks-bingo", "headhunter_health")
        internal const val BONUS_KEY = "headhunter_bonus"

        /** 每击杀一名敌方玩家 +2 最大生命 (1 颗心), 描述没有写上限, 不设封顶 */
        private const val BONUS_PER_KILL = 2.0

        override fun onAcquire(ctx: PerkContext) = applyBonus(ctx)

        override fun onRespawn(ctx: PerkContext) {
            applyBonus(ctx)
            // 原版重生把血量设成"当时的最大值"(20), 而 Fabric 的 AFTER_RESPAWN 在其后才触发,
            // 不补的话重生后血条永远缺 N 点 (与"强壮体魄"同一处理)
            val bonus = ctx.state.memory[BONUS_KEY]?.toDoubleOrNull() ?: return
            ctx.player.heal(bonus.toFloat())
        }

        override fun onKill(ctx: PerkContext, victim: LivingEntity) {
            if (victim !is ServerPlayer) return
            if (victim.uuid == ctx.player.uuid) return                     // 自爆不算 ("每击杀一名其他玩家")
            // 只算敌方: 与"猎杀印记"同一口径 (同队不算; 自己无队伍时视为全体为敌)
            val myTeam = ctx.player.team?.name
            if (myTeam != null && victim.team?.name == myTeam) return

            val current = ctx.state.memory[BONUS_KEY]?.toDoubleOrNull() ?: 0.0
            val bonus = current + BONUS_PER_KILL
            ctx.state.memory[BONUS_KEY] = bonus.toString()
            RecapService.recordTrigger(ctx.player, id)
            applyBonus(ctx)
            ctx.player.heal(BONUS_PER_KILL.toFloat())
        }

        private fun applyBonus(ctx: PerkContext) {
            val bonus = ctx.state.memory[BONUS_KEY]?.toDoubleOrNull() ?: return
            PerkEffects.setAttribute(
                ctx.player, Attributes.MAX_HEALTH, MOD_MAX_HEALTH,
                bonus, AttributeModifier.Operation.ADD_VALUE,
            )
        }

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.MAX_HEALTH, MOD_MAX_HEALTH)
    }

    /** 绿 · 唤法: 获得 16 个火焰弹 —— 手持右键即可像恶魂一样发射火球 (发射逻辑见 FireballService) */
    object Fireball : PerkDefinition {
        override val id = "summon_fireball"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.FIRE_CHARGE)

        override fun onAcquire(ctx: PerkContext) {
            PerkEffects.giveStack(ctx.player, ItemStack(Items.FIRE_CHARGE, 16))
        }
    }

    /** 蓝 · 唤法: 在 V 界面点击使用后弹出玩家选择器, 选中**任意一名玩家**后在他的位置召唤一次闪电;
     *  16 格内若有引雷针, 闪电会被引导过去 */
    object CallLightning : PerkDefinition {
        override val id = "summon_call_lightning"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.LIGHTNING_ROD.weathering().unaffected())

        override val isOneTime = true

        override fun onActivate(ctx: PerkContext) {
            PerkTargets.openPicker(ctx.player, "lightning", "random-perks-bingo.message.lightning_no_target")
        }

        /** 客户端在选择器里选中了一名玩家 → 在他的位置劈雷 */
        fun handleTargetPick(player: ServerPlayer, uuid: UUID) {
            if (!PerkSession.isEnabled()) return

            val state = PerkStateManager.get(player.uuid) ?: return
            if (!state.hasPerk(id)) return
            if (state.isUsed(id)) return

            val target = PerkTargets.resolve(player, uuid) ?: return
            if (PerkCounterService.tryCounter(target, player, id)) return
            if (!strike(target)) return PerkEffects.summonFailed(player)
            state.markUsed(id)
            PerkApplicationHistory.record(target, id, player)
        }

        /** 在目标位置劈一次闪电 (16 格内的引雷针会把闪电引过去); @return 是否成功生成 */
        private fun strike(target: ServerPlayer): Boolean {
            val world = target.level() as? ServerLevel ?: return false

            val rod = findNearbyLightningRod(world, target.blockPosition(), 16)
            val lightning = net.minecraft.world.entity.EntityTypes.LIGHTNING_BOLT
                .create(world, net.minecraft.world.entity.EntitySpawnReason.TRIGGERED) ?: return false

            if (rod != null) {
                lightning.snapTo(rod.x + 0.5, rod.y.toDouble(), rod.z + 0.5)
            } else {
                lightning.snapTo(target.x, target.y, target.z)
            }
            return world.addFreshEntity(lightning)
        }

        /** 在半径内寻找最近的引雷针 (找不到返回 null) */
        private fun findNearbyLightningRod(
            world: ServerLevel,
            center: net.minecraft.core.BlockPos,
            radius: Int,
        ): net.minecraft.core.BlockPos? {
            var best: net.minecraft.core.BlockPos? = null
            var bestDist = Int.MAX_VALUE

            for (dx in -radius..radius) {
                for (dy in -radius..radius) {
                    for (dz in -radius..radius) {
                        val pos = center.offset(dx, dy, dz)
                        if (world.getBlockState(pos).block !in net.minecraft.world.level.block.Blocks.LIGHTNING_ROD.asList()) continue
                        val dist = dx * dx + dy * dy + dz * dz
                        if (dist < bestDist) {
                            bestDist = dist
                            best = pos.immutable()
                        }
                    }
                }
            }
            return best
        }
    }

    /** 金 · 猎杀: **老玩家** —— 完全 1.9 战斗更新前的手感:
     *  1) 手持剑时攻击冷却始终视为已蓄满 (由 OldSchoolCombatMixin 实现)
     *  2) **没有横扫攻击** (1.9 新增的机制; 把 SWEEPING_DAMAGE_RATIO 压到 0)
     *  3) **右键举剑格挡**, 受到的伤害减半 (OldSchoolBlockMixin 让剑可以被"使用",
     *     LivingEntityDamageMixin 负责减伤) */
    object Veteran : PerkDefinition {
        override val id = "hunter_veteran"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.IRON_SWORD)

        // 横扫由 NoSweepMixin 直接让 isSweepAttack 返回 false 关掉。
        // 以前改 SWEEPING_DAMAGE_RATIO 的写法无效: 它只影响横扫伤害, 而且会被夹到 0,
        // 横扫判定本身照旧, 音效和周围生物那 1 点伤害都还在。

        override fun onAcquire(ctx: PerkContext) {}

        override fun onRespawn(ctx: PerkContext) {}

        override fun onRemove(ctx: PerkContext) {}
    }

    /** 绿 · 猎杀: **不倒翁** —— 受到的击退效果降低 80% */
    object RolyPoly : PerkDefinition {
        override val id = "hunter_roly_poly"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.IRON_BLOCK)

        private val MOD_KNOCKBACK = Identifier.fromNamespaceAndPath("random-perks-bingo", "roly_poly_knockback")

        override fun onAcquire(ctx: PerkContext) = apply(ctx)
        override fun onRespawn(ctx: PerkContext) = apply(ctx)

        /** 原版击退抗性属性 (0 ~ 1), +0.8 即击退距离只剩 20% */
        private fun apply(ctx: PerkContext) =
            PerkEffects.setAttribute(
                ctx.player, Attributes.KNOCKBACK_RESISTANCE, MOD_KNOCKBACK,
                0.8, AttributeModifier.Operation.ADD_VALUE,
            )

        override fun onRemove(ctx: PerkContext) =
            PerkEffects.removeAttribute(ctx.player, Attributes.KNOCKBACK_RESISTANCE, MOD_KNOCKBACK)
    }

    /** 蓝 · 唤法: **核电轻而易举** —— 在 V 界面点击使用后弹出玩家选择器, 选中一名玩家后**在他头顶**生成一只
     *  **高亮显示的闪电苦力怕** (charged creeper), 并直接让它仇恨该玩家;
     *  爆炸炸掉的方块会变成随机矿石 (NukeExplosionMixin) */
    object Nuclear : PerkDefinition {
        override val id = "hunter_easy_nuke"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.CREEPER_HEAD)

        override val isOneTime = true

        override fun onActivate(ctx: PerkContext) {
            PerkTargets.openPicker(ctx.player, "nuke", "random-perks-bingo.message.nuke_no_target")
        }

        /** 客户端在选择器里选中了一名玩家 → 在他头顶生成闪电苦力怕 */
        fun handleTargetPick(player: ServerPlayer, uuid: UUID) {
            if (!PerkSession.isEnabled()) return

            val state = PerkStateManager.get(player.uuid) ?: return
            if (!state.hasPerk(id)) return
            if (state.isUsed(id)) return

            val target = PerkTargets.resolve(player, uuid) ?: return
            if (PerkCounterService.tryCounter(target, player, id)) return
            if (!spawnChargedCreeper(target)) return PerkEffects.summonFailed(player)
            state.markUsed(id)
            PerkApplicationHistory.record(target, id, player)
            player.sendSystemMessage(
                Component.translatable("random-perks-bingo.message.nuke_spawned", target.name),
                false,
            )
        }

        /** 在目标**头顶**生成一只**发光**的闪电苦力怕, 并直接让它仇恨目标。
         *
         *  仇恨是必须的: 苦力怕靠 CreeperIgniteGoal 点火, 而那个 goal 只在
         *  {@code getTarget() != null} 且距离 < 3 格时才会启动 —— 不设目标它就只会站桩。
         *
         *  引信不做任何调整, 就是原版苦力怕的 30 tick (1.5 秒)。
         *
         *  头顶位置 (脚下往上 2 格) 被挡住时退回脚下生成, 免得苦力怕卡在方块里憋死。 */
        private fun spawnChargedCreeper(target: ServerPlayer): Boolean {
            val world = target.level() as? ServerLevel ?: return false
            val random = world.random

            val headPos = target.blockPosition().above(2)
            val pos = if (world.getBlockState(headPos).isAir) headPos else target.blockPosition()

            val creeper = net.minecraft.world.entity.EntityTypes.CREEPER
                .create(world, net.minecraft.world.entity.EntitySpawnReason.EVENT) ?: return false
            creeper.snapTo(
                pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5,
                random.nextFloat() * 360f, 0f,
            )
            // 闪电苦力怕 (爆炸强度翻倍) —— 直接写 TrackedData, 不用闪电实体 (避免额外伤害/点燃)
            creeper.entityData.set(com.randomperks.mixin.CreeperChargedAccessor.getChargedTracker(), true)
            creeper.setGlowingTag(true)     // 高亮: 隔着墙也能看到它
            // 仇恨: 没有目标时 CreeperIgniteGoal 不会启动, 苦力怕就只会站着不动
            creeper.setTarget(target)
            // 标记: 只有这只苦力怕的爆炸会把方块变成矿石
            NukeExplosionService.mark(creeper)
            return world.addFreshEntity(creeper)
        }
    }

    /** 紫 · 猎杀: **这不是挂?** —— 获得一把弓, 箭袋**每 2 分钟**补一次:
     *  随机一种药水 × 4 支 (同一批同一种)。
     *
     *  持词条期间射出的**箭**会自动追踪 16 格内最近的敌对目标
     *  (自己、队友、自己驯服的生物除外; 由 HomingArrowMixin 每 tick 转向);
     *  其中**玩家**目标会被满转向锁定, 并在贴近时直接判定命中。 */
    object HomingBow : PerkDefinition {
        override val id = "hunter_homing_bow"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.BOW)

        /** 每次补充的支数 */
        private const val ARROWS_PER_GRANT = 4

        /** 补充间隔: 2 分钟 (onTick 每 20 tick 驱动一次) */
        internal const val INTERVAL_TICKS = 2 * 60 * 20

        /** 上次补箭的 tick 记在 state.memory 里, 不额外维护全局表 */
        internal const val TICK_KEY = "homing_quiver_tick"

        /** 随机药水池 —— 箭是射向敌人的, 所以以负面为主 */
        private val TIPPED_POTIONS = listOf(
            Potions.POISON,
            Potions.STRONG_POISON,
            Potions.LONG_POISON,
            Potions.SLOWNESS,
            Potions.STRONG_SLOWNESS,
            Potions.LONG_SLOWNESS,
            Potions.WEAKNESS,
            Potions.LONG_WEAKNESS,
            Potions.HARMING,
            Potions.STRONG_HARMING,
            Potions.TURTLE_MASTER,
            Potions.STRONG_TURTLE_MASTER,
        )

        override fun onAcquire(ctx: PerkContext) {
            PerkEffects.giveStack(ctx.player, ItemStack(Items.BOW))
            // 先给一组, 之后每 2 分钟由 onTick 续
            ctx.player.level().getServer().let { ctx.state.memory[TICK_KEY] = it.tickCount.toString() }
            giveArrows(ctx)
        }

        override fun onTick(ctx: PerkContext) {
            val now = ctx.player.level().getServer().tickCount
            val last = ctx.state.memory[TICK_KEY]?.toLongOrNull()
            if (last == null) {
                ctx.state.memory[TICK_KEY] = now.toString()
                return
            }
            if (now - last < INTERVAL_TICKS) return
            ctx.state.memory[TICK_KEY] = now.toString()
            giveArrows(ctx)
            RecapService.recordTrigger(ctx.player, id)
        }

        /** 发一组: **同一种**随机药水 × 4 支 */
        private fun giveArrows(ctx: PerkContext) {
            val potion = TIPPED_POTIONS[ctx.player.random.nextInt(TIPPED_POTIONS.size)]
            repeat(ARROWS_PER_GRANT) {
                PerkEffects.giveStack(ctx.player, PotionContents.createItemStack(Items.TIPPED_ARROW, potion))
            }
        }
    }

    /** 绿 · 唤法: **打雪仗** —— 获得 32 个雪球; 你扔出的雪球会变大, 命中造成 3 点伤害并击飞目标 */
    object BigSnowball : PerkDefinition {
        override val id = "summon_big_snowball"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.SNOWBALL)

        /** 发放的雪球数量 */
        private const val COUNT = 32

        override fun onAcquire(ctx: PerkContext) {
            PerkEffects.giveStack(ctx.player, ItemStack(Items.SNOWBALL, COUNT))
        }
    }

    /** 金 · 猎杀: **恶魔契约** —— 你造成的伤害翻倍, 但你受到的**任何**伤害也翻倍;
     *  击杀生物时 50% 概率让它的**掉落表再滚一次** (= 额外掉落一份它自己的战利品)。
     *  (伤害两侧由 LivingEntityDamageMixin 结算; 掉落与原"贪婪之手"同范式, 由生物自己结算) */
    object DemonPact : PerkDefinition {
        override val id = "hunter_demon_pact"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.WITHER_SKELETON_SKULL)

        private const val EXTRA_DROP_CHANCE = 0.5f

        override fun onKill(ctx: PerkContext, victim: LivingEntity) {
            if (!ctx.state.hasPerk(id)) return
            if (victim !is Mob) return                                    // 只有生物有掉落表 (玩家/盔甲架没有)
            if (ctx.player.random.nextFloat() >= EXTRA_DROP_CHANCE) return      // 每次击杀掷一次, 不是每件物品
            val world = ctx.player.level() as? ServerLevel ?: return
            if (!world.gameRules.get(GameRules.MOB_DROPS)) return      // 跟随原版"生物掉落"游戏规则
            val source = victim.lastDamageSource ?: return
            // 让这只怪的掉落表再滚一次 —— 掉落物直接从它自己身上出来; 与原版死亡掉落同一套结算
            (victim as MobLootInvoker).invokeDropLoot(world, source, true)
            RecapService.recordTrigger(ctx.player, id)
        }
    }

    /** 蓝 · 猎杀: **珠光护手** —— 你的每次攻击都会暴击 (伤害 ×1.5 + 暴击粒子);
     *  代价是剑不再能横扫。
     *  (暴击由 PearlGauntletMixin 把原版判定条件逐项 redirect 成恒真) */
    object PearlGauntlet : PerkDefinition {
        override val id = "hunter_pearl_gauntlet"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.DIAMOND_SWORD)

        // 横扫由 NoSweepMixin 直接关掉 (改 SWEEPING_DAMAGE_RATIO 只会把伤害压到 1, 判定仍然触发)

        override fun onAcquire(ctx: PerkContext) {}

        override fun onRespawn(ctx: PerkContext) {}

        override fun onRemove(ctx: PerkContext) {}
    }

    /** 紫 · 猎杀: **良子冲击** —— 饱食度满 (饥饿值 20) 时, 你造成的伤害 +50%;
     *  代价是**更容易饿**: 每秒额外累积消耗度, 饥饿掉得比常人快。
     *  (伤害结算在 LivingEntityDamageMixin, 与"恶魔契约"等按乘法叠加) */
    object SatiationStrike : PerkDefinition {
        override val id = "hunter_satiation_strike"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.COOKED_BEEF)

        /** 每秒额外增加的消耗度 —— 原版 4 点消耗度掉 1 点饥饿, 0.5/s 即 8 秒掉 1 点 */
        private const val EXTRA_EXHAUSTION_PER_SECOND = 0.5f

        override fun onTick(ctx: PerkContext) {
            if (PerkDownsideSuppression.isSuppressed(ctx.state, id)) return
            ctx.player.causeFoodExhaustion(EXTRA_EXHAUSTION_PER_SECOND)
        }
    }

    /** 绿 · 唤法: **TNT 投手** —— 获得 4 个 TNT; 手持 TNT 右键时改为抛射一枚点燃的 TNT
     *  (而非放置方块)。实现见 TntThrowService。 */
    object TntThrow : PerkDefinition {
        override val id = "summon_tnt_throw"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.TNT)

        /** 获得时附赠的 TNT 数量 */
        private const val STARTING_TNT = 4

        override fun onAcquire(ctx: PerkContext) {
            PerkEffects.giveStack(ctx.player, ItemStack(Items.TNT, STARTING_TNT))
        }
    }

    /** 绿 · 猎杀: **军火补给** —— 一次性获得 1 个末地水晶、4 个 TNT、6 个烈焰弹和 8 个火药 */
    object Munitions : PerkDefinition {
        override val id = "hunter_munitions"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.END_CRYSTAL)

        override fun onAcquire(ctx: PerkContext) {
            PerkEffects.giveStack(ctx.player, ItemStack(Items.END_CRYSTAL, 1))
            PerkEffects.giveStack(ctx.player, ItemStack(Items.TNT, 4))
            PerkEffects.giveStack(ctx.player, ItemStack(Items.FIRE_CHARGE, 6))
            PerkEffects.giveStack(ctx.player, ItemStack(Items.GUNPOWDER, 8))
        }
    }

    /** 绿 · 猎杀: **赏金猎人** —— 每击杀一种**此前没杀过**的敌对生物, 获得 3 个金锭 */
    object BountyHunter : PerkDefinition {
        override val id = "hunter_bounty_hunter"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.GOLD_INGOT)

        /** 每解锁一种新生物的赏金 */
        private const val REWARD = 3

        /** 已解锁的生物类型 (逗号分隔的注册表 id) 存在 state.memory 里, 随对局自动清理 */
        private const val MEMORY_KEY = "bounty_hunter_types"

        override fun onKill(ctx: PerkContext, victim: LivingEntity) {
            if (victim !is Enemy) return

            val typeId = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(victim.type).toString()
            val known = ctx.state.memory[MEMORY_KEY].orEmpty()
            if (known.split(',').contains(typeId)) return

            ctx.state.memory[MEMORY_KEY] = if (known.isEmpty()) typeId else "$known,$typeId"
            PerkEffects.giveStack(ctx.player, ItemStack(Items.GOLD_INGOT, REWARD))
            RecapService.recordTrigger(ctx.player, id)
        }
    }

    /** 金 · 猎杀: **刺猬** —— 受到其他生物伤害时, 攻击者受到该次伤害 75% 的反弹
     *  (反弹使用 THORNS 伤害类型, 不会与另一个刺猬无限递归) */
    object Hedgehog : PerkDefinition {
        override val id = "hunter_hedgehog"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.CACTUS)
    }

    /** 蓝 · 猎杀: **盘丝大仙** —— 受到你伤害的蜘蛛获得 5 秒盘丝 (织网) 效果 */
    object SpiderWeaving : PerkDefinition {
        override val id = "hunter_spider_weaving"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.COBWEB)
    }

    /** 蓝 · 猎杀：每次有效攻击额外掉落一个铁锭，不改动铁傀儡的死亡战利品。 */
    object StrikeIron : PerkDefinition {
        override val id = "hunter_strike_iron"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.IRON_INGOT)

        internal fun reward(state: PlayerPerkState?, source: DamageSource): ItemStack? {
            if (state?.hasPerk(id) != true) return null
            if (!source.`is`(DamageTypeTags.IS_PLAYER_ATTACK) && !source.`is`(DamageTypeTags.IS_PROJECTILE)) return null
            return ItemStack(Items.IRON_INGOT, 1)
        }

        fun onHit(victim: LivingEntity, source: DamageSource) {
            if (victim !is IronGolem) return
            val attacker = source.entity as? ServerPlayer ?: return
            val stack = reward(PerkStateManager.get(attacker.uuid), source) ?: return
            val world = victim.level() as? ServerLevel ?: return
            val used = com.randomperks.game.ResourceLimits.used(victim)
            if (used >= com.randomperks.game.ResourceLimits.IRON) return
            val drop = ItemEntity(world, victim.x, victim.y, victim.z, stack)
            drop.setDefaultPickUpDelay()
            if (world.addFreshEntity(drop)) {
                val left = com.randomperks.game.ResourceLimits.IRON - used - 1
                com.randomperks.game.ResourceLimits.record(victim, used + 1)
                if (used == 0 || left == 0) attacker.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                    "random-perks-bingo.balance.iron_left", left), true)
                RecapService.recordTrigger(attacker, id)
            }
        }
    }

    /** 飞斧 */
    object FlyingAxe : PerkDefinition {
        override val id = "hunter_flying_axe"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.DIAMOND_AXE)
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.FlyingAxeService.recall(ctx.player)
    }

    /** 弹射 */
    object Ricochet : PerkDefinition {
        override val id = "hunter_ricochet"
        override val rarity = PerkRarity.GREEN
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.SPECTRAL_ARROW)
    }

    /** 盾反 */
    object Parry : PerkDefinition {
        override val id = "hunter_parry"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.SHIELD)
    }

    /** 背刺 */
    object Backstab : PerkDefinition {
        override val id = "hunter_backstab"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.IRON_SWORD)
    }

    /** 等级主义 */
    object Levelism : PerkDefinition {
        override val id = "hunter_levelism"
        override val rarity = PerkRarity.RED
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.EXPERIENCE_BOTTLE)
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.RiskPerks.removeLevel(ctx.player)
    }

    /** 吸血鬼 */
    object Vampirism : PerkDefinition {
        override val id = "hunter_vampirism"
        override val rarity = PerkRarity.RED
        override val archetype = PerkArchetype.HUNTER
        override fun icon() = ItemStack(Items.REDSTONE)
        override fun onAcquire(ctx: PerkContext) = com.randomperks.game.NightAndPack.shelter(ctx.player)
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.NightAndPack.remove(ctx.player)
    }

    fun registerAll() {
        PerkRegistry.register(Vampirism)
        PerkRegistry.register(Backstab)
        PerkRegistry.register(Levelism)
        PerkRegistry.register(Ricochet)
        PerkRegistry.register(Parry)
        PerkRegistry.register(FlyingAxe)
        PerkRegistry.register(Strength)
        PerkRegistry.register(Vitality)
        PerkRegistry.register(FirstAidPunch)
        PerkRegistry.register(Vampire)
        PerkRegistry.register(Scavenger)
        PerkRegistry.register(SoulHarvest)
        PerkRegistry.register(BareRage)
        PerkRegistry.register(MarkedPrey)
        PerkRegistry.register(Predator)
        PerkRegistry.register(Headhunter)
        PerkRegistry.register(Fireball)
        PerkRegistry.register(CallLightning)
        PerkRegistry.register(Veteran)
        PerkRegistry.register(RolyPoly)
        PerkRegistry.register(Nuclear)
        PerkRegistry.register(HomingBow)
        PerkRegistry.register(BigSnowball)
        PerkRegistry.register(DemonPact)
        PerkRegistry.register(PearlGauntlet)
        PerkRegistry.register(SatiationStrike)
        PerkRegistry.register(TntThrow)
        PerkRegistry.register(Munitions)
        PerkRegistry.register(BountyHunter)
        PerkRegistry.register(Hedgehog)
        PerkRegistry.register(SpiderWeaving)
        PerkRegistry.register(StrikeIron)
    }
}
