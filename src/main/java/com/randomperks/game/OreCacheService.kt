package com.randomperks.game

import com.randomperks.effect.PerkEffects
import com.randomperks.perk.content.SeekerPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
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
    fun pending(player: ServerPlayer, state: BlockState, pos: BlockPos): ChestBlockEntity? {
        if (!PerkSession.isEnabled() || !PerkTargets.isActive(player) || !CarryChests.isChest(state) ||
            PerkStateManager.get(player.uuid)?.hasPerk(SeekerPerks.OreCache.id) != true) return null
        return unopened(pos, state) { player.level().getBlockEntity(it) as? ChestBlockEntity }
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

    fun reward(player: ServerPlayer, chest: ChestBlockEntity, menuId: Int) {
        val menu = player.containerMenu as? ChestMenu ?: return
        if (menu.containerId != menuId || !opened(chest, menu.container)) return
        val ores = BuiltInRegistries.BLOCK.getTagOrEmpty(BlockTags.ORES)
            .map { it.value().asItem() }
            .filter { it !== Items.AIR && it.isEnabled(player.level().enabledFeatures()) }
            .distinct()
        val stacks = roll(ores, player.random::nextInt)
        if (stacks.isEmpty()) return
        for (stack in stacks) PerkEffects.giveStack(player, stack)
        RecapService.recordTrigger(player, SeekerPerks.OreCache.id)
    }
}
