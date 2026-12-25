package com.randomperks.perk.content

import com.randomperks.effect.PerkEffects
import com.randomperks.game.FlyingCatService
import com.randomperks.game.cursor.CursorService
import com.randomperks.game.LoyalGuardService
import com.randomperks.game.PerkApplicationHistory
import com.randomperks.game.PerkBoostQuery
import com.randomperks.game.PerkBoss
import com.randomperks.game.PerkCounterService
import com.randomperks.game.PerkGrantService
import com.randomperks.game.RemoteTransferDelivery
import com.randomperks.game.ResonanceService
import com.randomperks.game.PerkSession
import com.randomperks.game.PerkTargets
import com.randomperks.game.SwapService
import com.randomperks.network.PerkNetworking
import com.randomperks.network.PlayerTargetEntry
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkContext
import com.randomperks.perk.PerkDefinition
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.PerkRegistry
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import com.randomperks.state.InventorySelection
import com.randomperks.state.takeSelection
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.Fireworks
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.ServerLevel
import net.minecraft.network.chat.Component
import net.minecraft.core.BlockPos
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * 唤法 SUMMON —— 召唤 / 随从 / 驭兽。
 */
object SummonPerks {

    /** 金 · 唤法: **驯龙高手** —— 右键任意生物即可骑乘 (玩家与 Boss 除外)。
     *  地面坐骑 WASD 移动、跳跃起跳; 飞行坐骑沿准星飞, 跳跃上升, 松开悬停。
     *  右键让坐骑使出它自己的招式, 潜行下马。
     *  由 [com.randomperks.game.DragonTamerService] 实现。 */
    object DragonTamer : PerkDefinition {
        override val id = "summon_dragon_tamer"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.DRAGON_HEAD)

        /** 对局结束/词条被清掉时别把人留在坐骑上 */
        override fun onRemove(ctx: PerkContext) {
            if (ctx.player.isPassenger()) ctx.player.stopRiding()
        }
    }

    /** 蓝 · 唤法 · 贮藏: **远程传输** —— 点击使用并选择一名**同队**玩家,
     *  然后从自己的物品栏里挑选 4 格物品传送给他
     *  (交互见 ActionTargetPick / ItemSelect 的 remote_transfer 分支) */
    object RemoteTransfer : PerkDefinition {
        override val id = "summon_remote_transfer"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.ENDER_CHEST)

        override val isOneTime = true

        /** 主背包格数 (快捷栏 9 + 主背包 27) */
        private const val SLOT_COUNT = 36

        /** 传送的物品数量 (按格计算) */
        private const val TRANSFER_COUNT = 4

        private const val PURPOSE = "remote_transfer"

        override fun onActivate(ctx: PerkContext) {
            val player = ctx.player
            ctx.state.selection = null
            val candidates = candidates(player)
            if (candidates.isEmpty()) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.remote_transfer_no_target"),
                    true,
                )
                return
            }
            if (itemSlots(player).isEmpty()) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.remote_transfer_empty"),
                    true,
                )
                return
            }
            PerkNetworking.sendActionTargets(
                player,
                PURPOSE,
                candidates.map { PlayerTargetEntry(it.uuid, it.name.string) },
            )
        }

        /** 客户端选中队友 → 记住目标, 打开物品选择界面 */
        fun handleTargetPick(player: ServerPlayer, uuid: UUID) {
            if (!PerkSession.isEnabled()) return

            val state = PerkStateManager.get(player.uuid) ?: return
            if (!state.hasPerk(id)) return
            if (state.isUsed(id)) return

            // 校验: 必须是当下的合法候选, 防止客户端伪造 uuid 传给队外玩家
            state.selection = null
            val target = candidates(player).firstOrNull { it.uuid == uuid }
            if (target == null) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.remote_transfer_no_target"),
                    true,
                )
                return
            }

            if (itemSlots(player).isEmpty()) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.remote_transfer_empty"),
                    true,
                )
                return
            }

            val items = (0 until SLOT_COUNT).map { player.inventory.getItem(it).copy() }
            val snapshot = InventorySelection(id, target.uuid, items)
            state.selection = snapshot
            PerkNetworking.sendItemSelectOpen(player, PURPOSE, items, TRANSFER_COUNT, snapshot.token)
        }

        /** 客户端提交选中的物品格 → 传送过去 */
        fun handleItemPick(player: ServerPlayer, slots: List<Int>, token: UUID) {
            if (!PerkSession.isEnabled()) return

            val state = PerkStateManager.get(player.uuid) ?: return
            if (!state.hasPerk(id)) return
            if (state.isUsed(id)) return

            if (!PerkTargets.isActive(player)) return
            val snapshot = state.takeSelection(id, token) ?: return
            val target = candidates(player).firstOrNull { it.uuid == snapshot.target }
            if (target == null) {
                player.sendSystemMessage(Component.translatable("random-perks-bingo.message.remote_transfer_no_target"), true)
                return
            }

            val required = minOf(TRANSFER_COUNT, itemSlots(player).size)
            if (!snapshot.matches(slots, required, player.inventory::getItem)) {
                player.sendSystemMessage(Component.translatable("random-perks-bingo.message.inventory_changed"), true)
                return
            }

            val taken = mutableListOf<ItemStack>()
            for (slot in slots) {
                val stack = player.inventory.removeItemNoUpdate(slot)
                if (!stack.isEmpty) taken += stack
            }
            if (taken.isEmpty()) return

            // 投递会消耗取出的物品栈，先记录完整的传输清单。
            val itemSummary = summarize(taken)

            for (stack in taken) {
                RemoteTransferDelivery.insert(target.inventory, stack)
                if (!stack.isEmpty) {
                    target.spawnAtLocation(target.level(), stack)?.addTag(RemoteTransferDelivery.DROP_TAG)
                }
            }
            target.inventory.setChanged()

            state.markUsed(id)
            PerkApplicationHistory.record(target, id, player)
            PerkGrantService.notifyPerkListChanged(player)
            PerkGrantService.syncAbilities(player)

            player.sendSystemMessage(
                Component.translatable(
                    "random-perks-bingo.message.remote_transfer_success",
                    itemSummary,
                    target.name,
                ),
                false,
            )
            target.sendSystemMessage(
                Component.translatable(
                    "random-perks-bingo.message.remote_transfer_received",
                    player.name,
                    itemSummary,
                ),
                false,
            )
        }

        /** 把物品列表拼成 "钻石 ×4, 面包 ×16" 这样的提示文本 */
        private fun summarize(stacks: List<ItemStack>): Component {
            var text = Component.empty()
            stacks.forEachIndexed { index, stack ->
                if (index > 0) text = text.append(Component.literal(", "))
                text = text.append(stack.hoverName.copy())
                if (stack.count > 1) text = text.append(Component.literal(" ×${stack.count}"))
            }
            return text
        }

        /** 主背包里所有非空格子 */
        private fun itemSlots(player: ServerPlayer): MutableList<Int> {
            val slots = mutableListOf<Int>()
            for (slot in 0 until SLOT_COUNT) {
                if (!player.inventory.getItem(slot).isEmpty) slots += slot
            }
            return slots
        }

        /** 候选: 与自己在同一支原版队伍里的其他在线且存活玩家 (无队伍时没有候选) */
        private fun candidates(player: ServerPlayer): List<ServerPlayer> {
            val myTeam = player.team?.name ?: return emptyList()
            // 死亡界面上的队友仍留在玩家列表里, 物品塞进尸体会直接消失, 必须排除
            return player.level().getServer().playerList.players.filter {
                it.getUUID() != player.uuid &&
                    PerkTargets.isActive(it) &&
                    it.team?.name == myTeam
            }
        }
    }

    /** 金 · 唤法: **何易位** —— 在 V 界面点击使用后选择一名玩家, **5 秒倒计时后**传送到他的位置
     *  (可跨维度); 倒计时期间双方都能在动作栏看到剩余秒数, 被选中的人有 5 秒反应时间。 */
    object Swap : PerkDefinition {
        override val id = "summon_swap"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.ENDER_PEARL)

        override val isOneTime = true

        private const val PURPOSE = "swap"

        override fun onActivate(ctx: PerkContext) {
            val player = ctx.player
            val candidates = player.level().getServer().playerList.players
                ?.filter { it.isAlive && !it.isSpectator && it.getUUID() != player.uuid }
                ?.map { PlayerTargetEntry(it.getUUID(), it.name.string) }
                ?: emptyList()

            if (candidates.isEmpty()) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.swap_not_enough"),
                    true,
                )
                return
            }
            PerkNetworking.sendActionTargets(player, PURPOSE, candidates)
        }

        /** 客户端选中目标后调用: 开始 5 秒倒计时 (到期后由 [SwapService] 传送并消耗词条) */
        fun handleTargetPick(player: ServerPlayer, uuid: UUID) {
            if (!PerkSession.isEnabled()) return

            val state = PerkStateManager.get(player.uuid) ?: return
            if (!state.hasPerk(id)) return
            if (state.isUsed(id)) return

            val target = player.level().getServer().playerList.getPlayer(uuid) ?: return
            if (target === player || !target.isAlive || target.isRemoved || target.isSpectator) return

            if (!SwapService.startCountdown(player, target)) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.swap_in_progress"),
                    true,
                )
            }
        }
    }

    /** 紫 · 唤法: **共鸣** —— 获得时选择队友，未连接时可在 V 界面重选。
     *  由 [ResonanceService] 维护 (每秒重算共享上限, 每 tick 同步当前生命, 一方死亡另一方同死)。 */
    object Resonance : PerkDefinition {
        override val id = ResonanceService.PERK_ID
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.ECHO_SHARD)

        private const val PURPOSE = "resonance"

        override fun canActivate(state: PlayerPerkState) = !ResonanceService.isLinked(state.uuid)

        override fun onAcquire(ctx: PerkContext) = openPicker(ctx.player)
        override fun onRespawn(ctx: PerkContext) = openPicker(ctx.player)
        override fun onActivate(ctx: PerkContext) = openPicker(ctx.player)

        private fun openPicker(player: ServerPlayer) {
            if (!PerkTargets.isActive(player) || ResonanceService.isLinked(player.uuid)) return
            val candidates = player.level().getServer().playerList.players.filter {
                ResonanceService.canLink(player, it)
            }
            if (candidates.isEmpty()) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.resonance_no_target", Component.keybind("key.random-perks-bingo.open_perk_list")),
                    true,
                )
                return
            }
            PerkNetworking.sendActionTargets(
                player,
                PURPOSE,
                candidates.map { PlayerTargetEntry(it.uuid, it.name.string) },
            )
        }

        fun handleTargetPick(player: ServerPlayer, uuid: UUID) {
            if (!PerkSession.isEnabled()) return

            val state = PerkStateManager.get(player.uuid) ?: return
            if (!state.hasPerk(id) || !canActivate(state)) return

            val target = player.level().getServer().playerList.getPlayer(uuid)
            if (target != null && ResonanceService.link(player, target)) {
                PerkApplicationHistory.record(target, id, player)
            } else {
                val reason = if (ResonanceService.isLinked(uuid)) "resonance_busy" else "target_unavailable"
                player.sendSystemMessage(Component.translatable("random-perks-bingo.message.$reason"), true)
            }
        }

        override fun onRemove(ctx: PerkContext) =
            ResonanceService.unlinkPlayer(ctx.player.uuid, true)
    }

    /** 蓝 · 唤法 · 贮藏: **失眠** —— 点击使用并选择一名玩家, 在他附近生成 3 只幻翼,
     *  并给他一把**多重射击**的弩和 16 根光灵箭 */
    object Insomnia : PerkDefinition {
        override val id = "summon_insomnia"
        override val rarity = PerkRarity.BLUE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.PHANTOM_MEMBRANE)

        override val isOneTime = true

        private const val PHANTOM_COUNT = 3
        private const val PURPOSE = "phantoms"

        override fun onActivate(ctx: PerkContext) {
            PerkTargets.openPicker(ctx.player, PURPOSE, "random-perks-bingo.message.phantoms_no_target")
        }

        fun handleTargetPick(player: ServerPlayer, uuid: UUID) {
            if (!PerkSession.isEnabled()) return

            val state = PerkStateManager.get(player.uuid) ?: return
            if (!state.hasPerk(id)) return
            if (state.isUsed(id)) return

            val target = PerkTargets.resolve(player, uuid) ?: return
            if (PerkCounterService.tryCounter(target, player, id)) return
            val world = target.level() as? ServerLevel ?: return

            var spawned = 0
            for (index in 0 until PHANTOM_COUNT) {
                val phantom = EntityTypes.PHANTOM.create(world, EntitySpawnReason.COMMAND) ?: continue

                // 在目标周围 4-8 格、上方 3-7 格找一个空气位置
                var placed = false
                for (attempt in 0 until 16) {
                    val angle = world.random.nextDouble() * Math.PI * 2
                    val radius = 4.0 + world.random.nextDouble() * 4.0
                    val x = target.x + cos(angle) * radius
                    val z = target.z + sin(angle) * radius
                    val y = target.y + 3.0 + world.random.nextDouble() * 4.0
                    val pos = BlockPos.containing(x, y, z)
                    if (!world.isEmptyBlock(pos)) continue

                    phantom.snapTo(x, y, z, world.random.nextFloat() * 360f, 0f)
                    placed = true
                    break
                }
                if (!placed) {
                    phantom.snapTo(
                        target.x, target.y + 6.0, target.z,
                        world.random.nextFloat() * 360f, 0f,
                    )
                }

                phantom.setPhantomSize(1)
                phantom.setTarget(target)
                if (world.addFreshEntity(phantom)) spawned++
            }

            if (spawned <= 0) return PerkEffects.summonFailed(player)

            // 被选中的玩家会拿到一把多重射击的弩和 16 根光灵箭
            val crossbow = ItemStack(Items.CROSSBOW)
            PerkEffects.enchant(target, crossbow, Enchantments.MULTISHOT, 1)
            PerkEffects.giveStack(target, crossbow)
            PerkEffects.giveStack(target, ItemStack(Items.SPECTRAL_ARROW, 16))

            state.markUsed(id)
            PerkApplicationHistory.record(target, id, player)
            PerkGrantService.notifyPerkListChanged(player)
            PerkGrantService.syncAbilities(player)

            player.sendSystemMessage(
                Component.translatable("random-perks-bingo.message.insomnia_spawned", target.name, spawned),
                false,
            )
            target.sendSystemMessage(
                Component.translatable("random-perks-bingo.message.insomnia_target", player.name, spawned),
                true,
            )
        }
    }

    /** 紫 · 唤法: **Boss盲盒** —— 随机获得一个 Boss 刷怪蛋 */
    object BossEgg : PerkDefinition {
        override val id = "summon_boss_egg"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.ENDER_DRAGON_SPAWN_EGG)

        override fun onAcquire(ctx: PerkContext) {
            val boss = PerkBoss.entries[ctx.player.random.nextInt(PerkBoss.entries.size)]
            PerkEffects.giveStack(ctx.player, ItemStack(boss.spawnEgg))
        }
    }

    /** 金 · 唤法: **忠心护主** —— 受到伤害时, 由附近属于你的宠物替你承受 2 倍伤害 */
    object LoyalGuard : PerkDefinition {
        override val id = LoyalGuardService.PERK_ID
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.WOLF_SPAWN_EGG)
    }

    /** 金 · 唤法: **结束吧** —— 在头顶生成一格末地传送门方块, 并向全服公告坐标 */
    object EndPortal : PerkDefinition {
        override val id = "summon_end_portal"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.END_PORTAL_FRAME)

        override fun onAcquire(ctx: PerkContext) {
            val player = ctx.player
            val world = player.level() as? ServerLevel ?: return

            // 头顶 (脚上方 2 格) 开始向上找第一个空气方块, 最多找 8 格;
            // 这一段全不是空气时直接覆盖脚下上方那格 (词条就是要生成一格传送门)
            val base = player.blockPosition().above(2)
            val pos = (0..8).map { base.above(it) }.firstOrNull { world.getBlockState(it).isAir } ?: base
            // 只有越界导致写入失败时才提示, 不向全服公告一个不存在的传送门
            if (!world.setBlockAndUpdate(pos, Blocks.END_PORTAL.defaultBlockState())) {
                player.sendSystemMessage(
                    Component.translatable("random-perks-bingo.message.end_portal_no_space"),
                    true,
                )
                return
            }

            val dimension = Component.translatable(
                "dimension.${world.dimension().identifier().namespace}.${world.dimension().identifier().path}"
            )
            val message = Component.translatable(
                "random-perks-bingo.message.end_portal_announce",
                player.name,
                dimension,
                pos.x,
                pos.y,
                pos.z,
            )
            player.level().getServer().playerList.players.forEach { it.sendSystemMessage(message, false) }
        }
    }

    /** 紫 · 唤法：使用烟花火箭搭载一名队友升空。 */
    object FlyingCat : PerkDefinition {
        override val id = FlyingCatService.PERK_ID
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.FIREWORK_ROCKET)

        internal fun startingRockets() = ItemStack(Items.FIREWORK_ROCKET, 16).apply {
            set(DataComponents.FIREWORKS, Fireworks(2, emptyList()))
        }

        override fun onAcquire(ctx: PerkContext) = PerkEffects.giveStack(ctx.player, startingRockets())
    }

    /** 红 · 唤法：五个鼠标自动分工，持有者无法攻击其他玩家。 */
    object Cursor : PerkDefinition {
        override val id = CursorService.ID
        override val rarity = PerkRarity.RED
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.SPECTRAL_ARROW)
        override fun onRemove(ctx: PerkContext) = CursorService.forget(ctx.player)
    }

    /** 亡灵法师 */
    object Necromancer : PerkDefinition {
        override val id = "summon_necromancer"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.WITHER_SKELETON_SKULL)
        override fun onKill(ctx: PerkContext, victim: net.minecraft.world.entity.LivingEntity) =
            com.randomperks.game.NecromancerService.raise(ctx.player, victim)
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.NecromancerService.clear(ctx.player.uuid)
    }

    /** 驯兽师 */
    object BeastTamer : PerkDefinition {
        override val id = "summon_beast_tamer"
        override val rarity = PerkRarity.GOLD
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.LEAD)
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.BeastService.clear(ctx.player.uuid, true)
    }

    /** 催眠大师 */
    object Hypnotist : PerkDefinition {
        override val id = "summon_hypnotist"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.CLOCK)
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.BeastService.clear(ctx.player.uuid, false)
    }

    /** 狼群效应 */
    object WolfPack : PerkDefinition {
        override val id = "summon_wolf_pack"
        override val rarity = PerkRarity.PURPLE
        override val archetype = PerkArchetype.SUMMON
        override fun icon() = ItemStack(Items.BONE)
        override fun onAcquire(ctx: PerkContext) = PerkEffects.giveStack(ctx.player, ItemStack(Items.BONE, 3))
        override fun onRemove(ctx: PerkContext) = com.randomperks.game.NightAndPack.removePack(ctx.player.uuid)
    }

    fun registerAll() {
        PerkRegistry.register(WolfPack)
        PerkRegistry.register(BeastTamer)
        PerkRegistry.register(Hypnotist)
        PerkRegistry.register(Necromancer)
        PerkRegistry.register(Cursor)
        PerkRegistry.register(FlyingCat)
        PerkRegistry.register(DragonTamer)
        PerkRegistry.register(Insomnia)
        PerkRegistry.register(RemoteTransfer)
        PerkRegistry.register(Swap)
        PerkRegistry.register(Resonance)
        PerkRegistry.register(BossEgg)
        PerkRegistry.register(EndPortal)
        PerkRegistry.register(LoyalGuard)
    }
}
