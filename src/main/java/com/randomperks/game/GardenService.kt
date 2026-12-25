package com.randomperks.game

import com.randomperks.effect.PerkEffects
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionResult
import net.minecraft.world.inventory.*
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import java.util.WeakHashMap

object GardenService {
    internal fun sapling(block: Block): Item? = when (block) {
        Blocks.OAK_LEAVES -> Items.OAK_SAPLING
        Blocks.SPRUCE_LEAVES -> Items.SPRUCE_SAPLING
        Blocks.BIRCH_LEAVES -> Items.BIRCH_SAPLING
        Blocks.JUNGLE_LEAVES -> Items.JUNGLE_SAPLING
        Blocks.ACACIA_LEAVES -> Items.ACACIA_SAPLING
        Blocks.DARK_OAK_LEAVES -> Items.DARK_OAK_SAPLING
        Blocks.PALE_OAK_LEAVES -> Items.PALE_OAK_SAPLING
        Blocks.MANGROVE_LEAVES -> Items.MANGROVE_PROPAGULE
        Blocks.CHERRY_LEAVES -> Items.CHERRY_SAPLING
        Blocks.RED_POPLAR_LEAVES, Blocks.ORANGE_POPLAR_LEAVES, Blocks.YELLOW_POPLAR_LEAVES -> Items.POPLAR_SAPLING
        Blocks.AZALEA_LEAVES -> Items.AZALEA
        Blocks.FLOWERING_AZALEA_LEAVES -> Items.FLOWERING_AZALEA
        else -> null
    }

    fun register() {
        UseBlockCallback.EVENT.register { p, level, hand, hit ->
            val tool = p.getItemInHand(hand)
            if (!tool.`is`(Items.SHEARS) || p.isSpectator || !RiskPerks.has(p, HarvestPerks.Cuttings.id))
                return@register InteractionResult.PASS
            val output = sapling(level.getBlockState(hit.blockPos).block) ?: return@register InteractionResult.PASS
            if (!PerkControls.allowed(p)) return@register InteractionResult.FAIL
            if (p is ServerPlayer) {
                if (!p.mayInteract(p.level(), hit.blockPos) || !p.isWithinBlockInteractionRange(hit.blockPos, 1.0))
                    return@register InteractionResult.FAIL
                tool.hurtAndBreak(1, p, hand)
                PerkEffects.giveStack(p, ItemStack(output))
                RecapService.recordTrigger(p, HarvestPerks.Cuttings.id)
            }
            InteractionResult.SUCCESS
        }
    }

    internal fun fruit(block: Block): Item? = when (block) {
        Blocks.PUMPKIN -> Items.PUMPKIN_PIE
        Blocks.MELON -> Items.GLISTERING_MELON_SLICE
        else -> null
    }

    fun slice(p: ServerPlayer, pos: net.minecraft.core.BlockPos, block: Block) {
        val item = fruit(block) ?: return
        if (p.isCreative || !p.mainHandItem.`is`(ItemTags.SWORDS) || ResourceLimits.placedFruit(p.level(), pos)) return
        PerkEffects.giveStack(p, ItemStack(item))
        RecapService.recordTrigger(p, HarvestPerks.FruitNinja.id)
    }

    private val seeds by lazy { listOf(Items.WHEAT_SEEDS, Items.PUMPKIN_SEEDS, Items.MELON_SEEDS,
        Items.BEETROOT_SEEDS, Items.TORCHFLOWER_SEEDS, Items.PITCHER_POD) }
    private val previews = WeakHashMap<CraftingContainer, String>()

    // 六种种子最多十五组。用玩家的对局存档固定未领取的结果，重排或换工作台都不重抽。
    internal fun seedKey(grid: List<ItemStack>) = "hybrid:" + grid.filterNot { it.isEmpty }
        .map { seeds.indexOf(it.item) }.sorted().joinToString("-")

    private fun goal(p: ServerPlayer, pool: List<Item>): Item? {
        val bingo = com.randomperks.hook.BingoCardAccess.current ?: return null
        if (bingo.state.status != me.jfenn.bingo.api.data.BingoGameStatus.PLAYING) return null
        val team = bingo.teams.values.firstOrNull { t -> t.players.any { it.uuid == p.uuid } } ?: return null
        if (team.isFinished()) return null
        val board = com.randomperks.game.cursor.cursorBoard(bingo.getCard(team) ?: return null, team, p)
        return pool.filter { item -> board.needed(item) { p.inventory.countItem(it) } }
            .maxByOrNull { board.priority[it] ?: 0 }
    }

    internal fun options(grid: List<ItemStack>): List<Item> {
        val inputs = grid.filterNot { it.isEmpty }
        if (inputs.size != 2 || inputs[0].item === inputs[1].item ||
            inputs.any { it.item !in seeds || !it.componentsPatch.isEmpty }) return emptyList()
        return seeds.filter { it !== inputs[0].item && it !== inputs[1].item }
    }

    @JvmStatic
    fun preview(menu: AbstractContainerMenu, p: ServerPlayer, grid: CraftingContainer, output: ResultContainer) {
        previews.remove(grid)
        if (!output.getItem(0).isEmpty || !RiskPerks.has(p, HarvestPerks.Crossbreed.id)) return
        val pool = options(grid.items).filter { it.isEnabled(p.level().enabledFeatures()) }
        if (pool.isEmpty()) return
        val memory = PerkStateManager.get(p.uuid)?.memory ?: return
        val key = seedKey(grid.items)
        val locked = memory[key]?.toIntOrNull()?.let { seeds.getOrNull(it) }?.takeIf { it in pool }
        val chosen = locked ?: goal(p, pool) ?: pool[p.random.nextInt(pool.size)]
        memory[key] = seeds.indexOf(chosen).toString()
        val result = ItemStack(chosen)
        previews[grid] = key
        output.setRecipeUsed(null)
        output.setItem(0, result)
        menu.setRemoteSlot(0, result)
        p.connection.send(ClientboundContainerSetSlotPacket(menu.containerId, menu.incrementStateId(), 0, result))
    }

    // 无普通配方时原版会复制并退回全部输入。只对已产生杂交结果的网格禁用该回退。
    @JvmStatic
    fun take(p: ServerPlayer, grid: CraftingContainer): Boolean {
        val key = previews.remove(grid) ?: return false
        PerkStateManager.get(p.uuid)?.memory?.remove(key)
        RecapService.recordTrigger(p, HarvestPerks.Crossbreed.id)
        return true
    }

    fun revoke(p: ServerPlayer) {
        for (menu in listOfNotNull(p.inventoryMenu, p.containerMenu as? AbstractCraftingMenu).distinct()) {
            val grid = menu.inputGridSlots.first().container as? CraftingContainer ?: continue
            if (previews.remove(grid) != null) {
                menu.resultSlot.set(ItemStack.EMPTY)
                menu.broadcastChanges()
            }
        }
    }

    fun refresh(p: ServerPlayer) {
        val menu = p.containerMenu as? AbstractCraftingMenu ?: return
        menu.slotsChanged(menu.inputGridSlots.first().container)
    }
}
