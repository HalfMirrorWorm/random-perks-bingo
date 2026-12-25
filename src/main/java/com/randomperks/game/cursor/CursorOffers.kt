package com.randomperks.game.cursor

import com.randomperks.game.DismantlingTableService
import com.randomperks.game.PerkBoostQuery
import com.randomperks.game.EquivalentTools
import com.randomperks.game.cursor.CursorSurvey.Use
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.state.PerkStateManager
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** 每条来源都关联实际目标。不同原木是不同来源，同一头牛的牛奶和皮革共用一个目标。 */
internal class CursorOffers(
    private val player: ServerPlayer, private val board: CursorBoard, tools: List<ItemStack>,
    survey: CursorSurvey, ignored: Set<Any>, engaged: Set<Int>, mobs: List<Mob>, drops: List<ItemEntity>,
) {
    val missingTools = mutableMapOf<Item, Item>()
    val targets = linkedMapOf<Supply, Target>()
    private val inventory = player.inventory.nonEquipmentItems

    init {
        val state = checkNotNull(PerkStateManager.get(player.uuid))
        val growth = state.hasPerk(HarvestPerks.BoneGrowth.id)
        val weapon = CursorActions.weapon(tools)
        val room = inventory.any { it.isEmpty }
        fun space(item: Item) = room || inventory.any { it.item === item && it.count < it.maxStackSize }
        fun add(item: Item, key: Any, target: Target, extra: Int = 0, quantity: Int = 1, spend: Map<Item, Int> = emptyMap()) {
            if (key in ignored || item === Items.AIR || !space(item) && spend.isEmpty()) return
            val distance = target.location(player).distanceTo(player.position()).toInt()
            val cost = target.duration + distance + extra
            targets[Supply(item, key, cost, quantity, spend, target.task == CursorTask.PICKUP)] = target
        }
        for (drop in drops) {
            if (drop.id in engaged) continue
            add(drop.item.item, drop.uuid, Target(CursorTask.PICKUP, drop.item.item, 1, entity = drop), -64, drop.item.count)
        }
        survey.candidates(player, ignored, tools, missingTools) { item, site ->
            val task = when (site.use) {
                Use.MINE, Use.SILK, Use.SMELT, Use.SLICE ->
                    if (site.state.requiresCorrectToolForDrops() || PerkBoostQuery.isOreBlock(site.state))
                        CursorTask.MINE else CursorTask.GATHER
                else -> CursorTask.USE
            }
            val spend = when (site.use) {
                Use.WATER, Use.LAVA, Use.POWDER, Use.BOTTLE, Use.GROW, Use.PLANT -> mapOf(site.tool to 1)
                else -> emptyMap()
            }
            val target = Target(task, site.tool, site.ticks, site)
            if (site.use == Use.BRUSH) {
                for (goal in board.goals.keys) if (BuiltInRegistries.ITEM.getKey(goal).path.endsWith("_pottery_sherd"))
                    add(goal, site.pos, target)
            } else add(item, site.pos, target, if (site.use == Use.TILL || site.use == Use.PLANT) 100 else 0, spend = spend)
        }
        // 只在配方确实需要燧石时重试。每位玩家的鼠标共用一个筛砾任务，先用已有沙砾。
        if (inventory.any { it.item === Items.GRAVEL } || targets.keys.any { it.item === Items.GRAVEL }) {
            add(Items.FLINT, player.uuid, Target(CursorTask.RECYCLE, Items.GRAVEL, CursorGravel.DURATION, recycled = Items.GRAVEL),
                extra = -CursorGravel.DURATION - CursorGravel.INTERVAL, spend = mapOf(Items.GRAVEL to 1))
        }
        // 一次只借用一个已加载的水源。没有水源或可用工具时，不预先消耗砂砾、沙子和染料。
        val waterSite = targets.values.mapNotNull { it.site }.filter { it.use == Use.WATER }
            .minByOrNull { it.pos.distToCenterSqr(player.position()) }
        if (waterSite != null && board.goals.isNotEmpty()) {
            val stateForTool = net.minecraft.world.level.block.Blocks.CONCRETE.white().defaultBlockState()
            val pick = CursorSurvey.tool(tools, stateForTool, stateForTool.block.asItem(), EquivalentTools.enabled(player))
            if (pick != null && !pick.isEmpty) for ((product, powder) in CursorConcrete.colors) {
                val site = waterSite.copy(tool = pick.item, ticks = 16, use = Use.HARDEN)
                add(product, site.pos, Target(CursorTask.USE, pick.item, site.ticks, site), spend = mapOf(powder to 1))
            }
        }
        val seekMap = board.goals.keys.any { it in CursorCartography.maps } &&
            inventory.any { it.item === Items.EMERALD && it.componentsPatch.isEmpty }
        for (mob in mobs) {
            if (mob.id in engaged || !CursorActions.reachable(player, mob) || !player.hasLineOfSight(mob)) continue
            if (seekMap && mob is net.minecraft.world.entity.npc.villager.Villager) {
                for ((map, fee) in CursorCartography.offers(player, mob, board))
                    add(map, mob.uuid, Target(CursorTask.USE, Items.EMERALD, 12, entity = mob),
                        100 + fee.getValue(Items.EMERALD) * 32, spend = fee)
                continue
            }
            for ((item, using) in CursorActions.products(mob, tools, growth)) {
                if (using === Items.AIR) {
                    if (!mob.isBaby) add(item, mob.uuid, Target(CursorTask.HUNT, weapon.item, 6, entity = mob), 80)
                } else {
                    val spend = if (using == Items.SHEARS) emptyMap() else mapOf(using to 1)
                    add(item, mob.uuid, Target(CursorTask.USE, using, 8, entity = mob), spend = spend)
                }
            }
        }
        // 袋装鱼需要水桶。只有实际缺水桶且存在相应鱼类时，才允许先去打水。
        val bucketFish = targets.keys.filter { it.item in board.goals && Items.WATER_BUCKET in it.spend }
        if (bucketFish.isNotEmpty() && tools.none { it.`is`(Items.WATER_BUCKET) }) {
            val water = targets.entries.firstOrNull { it.value.site?.use == Use.WATER }
            if (water != null) for (fish in bucketFish)
                add(fish.item, water.key.key, water.value, spend = water.key.spend)
        }
        if (board.goals.keys.any { it in CursorStatues.stages }) {
            val available = CursorRecipes.available(inventory, board.goals, allowPose = true)
            val axe = tools.firstOrNull { it.`is`(net.minecraft.tags.ItemTags.AXES) }
            for (i in inventory.indices) {
                val from = inventory[i].item
                if (available[i] == 0 || from !in CursorStatues.stages) continue
                for (goal in board.goals.keys) {
                    if (CursorStatues.next(from, goal) == null) continue
                    val steps = CursorStatues.stages.indexOf(from) - CursorStatues.stages.indexOf(goal)
                    if (axe == null) missingTools[goal] = Items.WOODEN_AXE
                    else add(goal, from, Target(CursorTask.RECYCLE, axe.item, 20, recycled = from),
                        20 * steps, spend = mapOf(from to 1))
                }
            }
        }
        if (state.hasPerk(ArtisanPerks.DismantlingTable.id)) {
            for (stack in tools.distinctBy { it.item }) {
                if (stack.item !in recyclable || stack.item in board.goals || !stack.componentsPatch.isEmpty) continue
                val plan = DismantlingTableService.find(player, stack) ?: continue
                if (plan.remaining(stack) == null) continue
                for ((item, count) in plan.grid.filterNot { it.isEmpty }.groupingBy { it.item }.eachCount()) {
                    if (item in board.goals)
                        add(item, stack.item, Target(CursorTask.RECYCLE, stack.item, 20, recycled = stack.item),
                            50, count, mapOf(stack.item to plan.result.count))
                }
            }
        }
    }

    companion object {
        fun drops(player: ServerPlayer, ignored: Set<Any>): List<ItemEntity> {
            val room = player.inventory.nonEquipmentItems.any { it.isEmpty }
            return player.level().getEntitiesOfClass(ItemEntity::class.java, player.boundingBox.inflate(32.0)) {
                it.isAlive && !it.hasPickUpDelay() && it.distanceToSqr(player) <= CursorSurvey.RANGE_SQR &&
                    (it.owner == null || it.owner === player) && it.uuid !in ignored &&
                    (room || player.inventory.getSlotWithRemainingSpace(it.item) >= 0)
            }
        }

        private val recyclable by lazy { setOf(Items.STICK, Items.LADDER, Items.CHEST, Items.CRAFTING_TABLE, Items.BOWL,
            Items.IRON_BARS, Items.RAIL, Items.TORCH, Items.CAULDRON) }

        fun recycle(p: ServerPlayer, item: Item, wanted: Item, reserve: Map<Item, Int>): Boolean {
            if (item !in recyclable || item in reserve ||
                PerkStateManager.get(p.uuid)?.hasPerk(ArtisanPerks.DismantlingTable.id) != true) return false
            val stacks = p.inventory.nonEquipmentItems.map { it.copy() }.toMutableList()
            val i = stacks.indexOfFirst { it.item === item && it.componentsPatch.isEmpty }
            if (i < 0) return false
            val plan = DismantlingTableService.find(p, stacks[i]) ?: return false
            if (plan.grid.none { it.item === wanted }) return false
            stacks[i] = plan.remaining(stacks[i]) ?: return false
            for (s in plan.grid) if (!CursorRecipes.insert(stacks, s.copy())) return false
            CursorCrew.commit(p, stacks)
            return true
        }
    }
}
