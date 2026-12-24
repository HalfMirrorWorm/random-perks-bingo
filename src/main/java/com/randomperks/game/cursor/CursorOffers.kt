package com.randomperks.game.cursor

import com.randomperks.game.DismantlingTableService
import com.randomperks.game.PerkBoostQuery
import com.randomperks.game.cursor.CursorSurvey.Use
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.state.PerkStateManager
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** 每条来源都关联实际目标。不同原木是不同来源，同一头牛的牛奶和皮革共用一个目标。 */
internal class CursorOffers(
    private val player: ServerPlayer, private val board: CursorBoard, tools: List<ItemStack>,
    survey: CursorSurvey, ignored: Set<Any>, engaged: Set<Int>, mobs: List<Mob>,
) {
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
        val area = player.boundingBox.inflate(32.0)
        for (drop in player.level().getEntitiesOfClass(ItemEntity::class.java, area) {
            it.isAlive && !it.hasPickUpDelay() && it.distanceToSqr(player) <= 1024 &&
                (it.owner == null || it.owner === player)
        }) {
            if (drop.id in engaged || !room && player.inventory.getSlotWithRemainingSpace(drop.item) < 0) continue
            add(drop.item.item, drop.uuid, Target(CursorTask.PICKUP, drop.item.item, 1, entity = drop), -64, drop.item.count)
        }
        survey.candidates(player, ignored, tools) { item, site ->
            val task = when (site.use) {
                Use.MINE, Use.SILK, Use.SMELT, Use.SLICE ->
                    if (site.state.requiresCorrectToolForDrops() || PerkBoostQuery.isOreBlock(site.state))
                        CursorTask.MINE else CursorTask.GATHER
                else -> CursorTask.USE
            }
            val spend = when (site.use) {
                Use.WATER, Use.LAVA, Use.BOTTLE, Use.GROW, Use.PLANT -> mapOf(site.tool to 1)
                else -> emptyMap()
            }
            val target = Target(task, site.tool, site.ticks, site)
            if (site.use == Use.BRUSH) {
                for (goal in board.goals.keys) if (BuiltInRegistries.ITEM.getKey(goal).path.endsWith("_pottery_sherd"))
                    add(goal, site.pos, target)
            } else add(item, site.pos, target, if (site.use == Use.TILL || site.use == Use.PLANT) 100 else 0, spend = spend)
        }
        for (mob in mobs) {
            if (mob.id in engaged || !CursorActions.reachable(player, mob) || !player.hasLineOfSight(mob)) continue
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
            val water = targets.entries.firstOrNull { it.key.item === Items.WATER_BUCKET }
            if (water != null) for (fish in bucketFish)
                add(fish.item, water.key.key, water.value, spend = water.key.spend)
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

    /** 仅在缺少木材类目标时备一根原木，不无条件拆地形。 */
    fun stockpile(locked: Set<Item>): Target? {
        if (!needsWood(board, inventory)) return null
        return targets.entries.filter { it.key.item !in locked && it.value.site?.let { site ->
            site.use == Use.MINE && site.state.`is`(BlockTags.LOGS)
        } == true }.minByOrNull { it.key.cost }?.value
    }

    companion object {
        private val woodGoals by lazy { setOf(Items.STICK, Items.LADDER, Items.CHEST, Items.CRAFTING_TABLE, Items.COMPOSTER,
            Items.BARREL, Items.PAINTING, Items.ITEM_FRAME, Items.TORCH) }
        fun needsWood(board: CursorBoard, inventory: List<ItemStack>) = board.goals.any { (item, need) ->
            item in woodGoals && inventory.sumOf { if (it.item === item) it.count else 0 } < need
        } && inventory.none { it.`is`(net.minecraft.tags.ItemTags.LOGS) || it.`is`(net.minecraft.tags.ItemTags.PLANKS) }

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
