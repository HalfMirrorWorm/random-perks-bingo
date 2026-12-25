package com.randomperks.game.cursor

import com.randomperks.mixin.VillagerFillRecipesInvoker
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.stats.Stats
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.npc.villager.VillagerProfession
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.MapItem
import net.minecraft.world.item.trading.MerchantOffer

/** 只购买已有的制图师地图。使用原版玩家报价，不刷新货架，也不打开交易窗口。 */
internal object CursorCartography {
    val maps by lazy {
        setOf(Items.DESERT_VILLAGE_MAP, Items.PLAINS_VILLAGE_MAP, Items.SAVANNA_VILLAGE_MAP,
            Items.SNOWY_VILLAGE_MAP, Items.TAIGA_VILLAGE_MAP, Items.SWAMP_HUT_MAP, Items.JUNGLE_PYRAMID_MAP,
            Items.BURIED_TRIAL_CHAMBERS_MAP, Items.OCEAN_MONUMENT_MAP, Items.WOODLAND_MANSION_MAP)
    }

    private fun eligible(p: ServerPlayer, v: Villager) =
        !p.isCreative && !p.isSpectator && p.containerMenu === p.inventoryMenu &&
            !v.isTrading && !v.isBaby && !v.isSleeping && v.villagerData.level() >= 2 &&
            v.villagerData.profession().`is`(VillagerProfession.CARTOGRAPHER) &&
            v.distanceToSqr(p) <= 64.0 && CursorActions.reachable(p, v) &&
            p.hasLineOfSight(v) && p.mayInteract(p.level(), v.blockPosition())

    private inline fun <T> priced(p: ServerPlayer, v: Villager, action: () -> T): T {
        val prices = v.offers.map { it to it.specialPriceDiff }
        try {
            (v as VillagerFillRecipesInvoker).`randomperks$updatePrices`(p)
            return action()
        } finally {
            for ((offer, price) in prices) offer.specialPriceDiff = price
        }
    }

    fun price(offer: MerchantOffer, wanted: Item): Map<Item, Int>? {
        val result = offer.result
        if (wanted !in maps || result.item !== wanted || !result.has(DataComponents.MAP_ID) ||
            result.count != 1 || offer.isOutOfStock) return null
        val emeralds = offer.costA
        val compass = offer.costB
        if (emeralds.item !== Items.EMERALD || compass.item !== Items.COMPASS || compass.count != 1 ||
            !offer.satisfiedBy(ItemStack(Items.EMERALD, emeralds.count), ItemStack(Items.COMPASS))) return null
        return mapOf(Items.EMERALD to emeralds.count, Items.COMPASS to 1)
    }

    fun offers(p: ServerPlayer, v: Villager, board: CursorBoard): Map<Item, Map<Item, Int>> {
        if (!eligible(p, v)) return emptyMap()
        if (v.offers.none { !it.isOutOfStock && it.result.item in board.goals && it.result.item in maps }) return emptyMap()
        return priced(p, v) {
            val result = mutableMapOf<Item, Map<Item, Int>>()
            for (offer in v.offers) {
                val item = offer.result.item
                if (item !in board.goals) continue
                val fee = price(offer, item) ?: continue
                if (MapItem.getSavedData(offer.result, p.level()) == null) continue
                if (fee.getValue(Items.EMERALD) < (result[item]?.get(Items.EMERALD) ?: Int.MAX_VALUE)) result[item] = fee
            }
            result
        }
    }

    /** 先在副本上按实际价格扣款并试放完整地图。保留目标物、改名物品和带磁石坐标的指南针。 */
    fun prepare(inventory: List<ItemStack>, reserve: Map<Item, Int>, offer: MerchantOffer,
                item: Item, quoted: Map<Item, Int>): List<ItemStack>? {
        val costs = price(offer, item) ?: return null
        if (quoted != costs) return null
        val available = CursorRecipes.available(inventory, reserve)
        val next = inventory.map { it.copy() }.toMutableList()
        for ((material, count) in costs) {
            var remaining = count
            for (i in next.indices) {
                if (next[i].item !== material || available[i] == 0) continue
                val amount = minOf(available[i], remaining)
                next[i].shrink(amount)
                remaining -= amount
                if (remaining == 0) break
            }
            if (remaining != 0) return null
        }
        return next.takeIf { CursorRecipes.insert(it, offer.assemble()) }
    }

    fun buy(p: ServerPlayer, v: Villager, board: CursorBoard, work: Work): Boolean {
        if (work.item !== work.goal || work.goal !in board.goals || !eligible(p, v)) return false
        return priced(p, v) {
            val offer = v.offers.firstOrNull {
                price(it, work.item) == work.fees && MapItem.getSavedData(it.result, p.level()) != null
            } ?: return@priced false
            val next = prepare(p.inventory.nonEquipmentItems, board.goals, offer, work.item, work.fees)
                ?: return@priced false
            v.setTradingPlayer(p)
            try {
                CursorCrew.commit(p, next)
                v.notifyTrade(offer)
                p.awardStat(Stats.TRADED_WITH_VILLAGER)
                v.overrideXp(v.villagerXp + offer.xp)
            } finally {
                v.setTradingPlayer(null)
            }
            true
        }
    }
}
