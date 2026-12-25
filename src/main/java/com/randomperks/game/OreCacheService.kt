package com.randomperks.game

import com.randomperks.effect.PerkEffects
import com.randomperks.perk.content.SeekerPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.storage.loot.LootTable
import net.minecraft.world.CompoundContainer
import net.minecraft.world.Container
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.state.BlockState

object OreCacheService {
    private const val COUNT = 8

    /** 双箱任选一个尚有战利品表的半箱作凭据。原版保存开箱进度，不另存坐标。 */
    data class Pending(val chest: ChestBlockEntity, val source: ResourceKey<LootTable>)

    fun pending(player: ServerPlayer, state: BlockState, pos: BlockPos): Pending? {
        // 即使开箱者没有开箱词条，也要让其他玩家的藏宝图跳过这处宝藏。
        if (!PerkSession.isEnabled() || !PerkTargets.isActive(player) || !CarryChests.isChest(state)) return null
        val chest = unopened(pos, state) { player.level().getBlockEntity(it) as? ChestBlockEntity } ?: return null
        return Pending(chest, chest.lootTable ?: return null)
    }

    internal fun unopened(pos: BlockPos, state: BlockState, lookup: (BlockPos) -> ChestBlockEntity?) =
        CarryChests.halves(pos, state).firstNotNullOfOrNull { lookup(it)?.takeIf { chest -> chest.lootTable != null } }

    internal fun opened(chest: ChestBlockEntity, container: Container): Boolean =
        !chest.isRemoved && chest.lootTable == null &&
            (container === chest || container is CompoundContainer && container.contains(chest))

    internal fun roll(ores: List<Item>, nextInt: (Int) -> Int): List<ItemStack> {
        if (ores.isEmpty()) return emptyList()
        val stacks = mutableListOf<ItemStack>()
        repeat(COUNT) {
            val item = ores[nextInt(ores.size)]
            val stack = stacks.firstOrNull { it.item === item && it.count < it.maxStackSize }
            if (stack == null) stacks.add(ItemStack(item)) else stack.grow(1)
        }
        return stacks
    }

    fun reward(player: ServerPlayer, pending: Pending, menuId: Int) {
        val menu = player.containerMenu as? ChestMenu ?: return
        if (menu.containerId != menuId || !opened(pending.chest, menu.container)) return
        if (pending.source == net.minecraft.world.level.storage.loot.BuiltInLootTables.BURIED_TREASURE)
            Exploration.opened(player.level(), pending.chest.blockPos)
        val perks = PerkStateManager.get(player.uuid) ?: return
        val bonus = if (perks.hasPerk(SeekerPerks.PrivateLoot.id))
            RelicService.reward(player, pending.source, pending.chest.blockPos) else null
        if (!perks.hasPerk(SeekerPerks.OreCache.id)) {
            if (bonus != null) player.sendSystemMessage(bonus, true)
            return
        }
        val ores = BuiltInRegistries.BLOCK.getTagOrEmpty(BlockTags.ORES)
            .map { it.value().asItem() }
            .filter { it !== Items.AIR && it.isEnabled(player.level().enabledFeatures()) }
            .distinct()
        val stacks = roll(ores, player.random::nextInt)
        if (stacks.isEmpty()) {
            if (bonus != null) player.sendSystemMessage(bonus, true)
            return
        }
        val summary = net.minecraft.network.chat.Component.translatable("random-perks-bingo.balance.ores", COUNT, stacks.size)
        if (bonus != null) summary.append(" · ").append(bonus)
        var overflow = false
        for (stack in stacks) {
            val item = stack.item
            val expected = player.inventory.countItem(item) + stack.count
            PerkEffects.giveStack(player, stack)
            if (player.inventory.countItem(item) < expected) overflow = true
        }
        if (overflow) summary.append(" · ").append(net.minecraft.network.chat.Component.translatable("random-perks-bingo.balance.spill"))
        player.sendSystemMessage(summary, true)
        RecapService.recordTrigger(player, SeekerPerks.OreCache.id)
    }
}
