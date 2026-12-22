package com.randomperks.game.cursor

import com.randomperks.recap.RecapService
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.ItemTags
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.ceil

/** 工作中不扣留任何实物，换维度、死亡、换卡或断线可以直接撤单。 */
internal class CursorCrew(val level: ServerLevel, val cardId: UUID, private val recipes: CursorRecipes) {
    private val survey = CursorSurvey()
    private val slots = arrayOfNulls<Job>(CursorFlight.COUNT)
    private val denied = mutableMapOf<BlockPos, Long>()
    private var heat = 0
    private var nextDispatch = 0L

    private sealed interface Action {
        data class Fight(val mob: Mob) : Action
        data class Collect(val drop: ItemEntity) : Action
        data class Mine(val site: CursorSurvey.Site) : Action
        data class Make(val formula: CursorRecipes.Formula) : Action
    }

    private data class Job(
        val flight: CursorFlight,
        val end: Long,
        val action: Action?,
        val goal: Item? = null,
        val item: Item? = null,
    )

    fun tick(player: ServerPlayer, goals: () -> Map<Item, Int>): List<CursorFlight?>? {
        val now = level.gameTime
        val dispatch = now >= nextDispatch
        survey.scan(player)
        if (!dispatch && slots.none { it != null && now >= it.end }) return null
        val wanted = goals()
        for (i in slots.indices) {
            val job = slots[i] ?: continue
            if (job.action == null) {
                if (now >= job.end) slots[i] = null
                continue
            }
            val valid = job.goal == null || needs(player, job.goal, wanted)
            if (valid && now < job.end) continue
            val success = valid && perform(player, job, wanted)
            if (success) RecapService.recordTrigger(player, CursorService.ID)
            val at = when (val action = job.action) {
                is Action.Fight -> action.mob.position().add(0.0, action.mob.bbHeight * 0.6, 0.0)
                is Action.Collect -> action.drop.position()
                is Action.Make -> player.position().add(0.0, 2.4, 0.0)
                else -> job.flight.destination
            }
            val icon = if (success && job.action !is Action.Mine) job.item else null
            val duration = travel(player, at)
            slots[i] = Job(CursorFlight(at, 0, Item.getId(icon ?: Items.AIR), now, duration, true), now + duration, null)
        }
        if (dispatch) {
            nextDispatch = now + 10
            denied.entries.removeIf { it.value <= now }
            assign(player, wanted, now)
        }
        return slots.map { it?.flight }
    }

    private fun needs(player: ServerPlayer, goal: Item, wanted: Map<Item, Int>): Boolean {
        val count = wanted[goal] ?: return false
        return player.inventory.nonEquipmentItems.sumOf { if (it.item === goal) it.count else 0 } < count
    }

    private fun travel(player: ServerPlayer, pos: Vec3) =
        ceil(player.position().distanceTo(pos) / 1.6).toInt().coerceIn(4, 22)

    private fun assign(player: ServerPlayer, goals: Map<Item, Int>, now: Long) {
        val area = player.boundingBox.inflate(CursorSurvey.RANGE.toDouble())
        val mobs = level.getEntitiesOfClass(Mob::class.java, area) { hostile(player, it) }
            .filter { mob -> slots.none { (it?.action as? Action.Fight)?.mob === mob } }
            .sortedWith(compareBy<Mob> { it.target !== player }.thenBy { it.distanceToSqr(player) }).iterator()
        // 五个都在长任务中时，可撤回一个去保护玩家。结算前从不预扣材料。
        if (mobs.hasNext() && slots.none { it == null || it.action is Action.Fight }) {
            val last = slots.indices.maxBy { slots[it]!!.end }
            if (slots[last]!!.end > now + 10) slots[last] = null
        }
        val free = slots.indices.filter { slots[it] == null }.iterator()
        if (!free.hasNext()) return
        val inventory = player.inventory.nonEquipmentItems
        fun send(action: Action, at: Vec3, icon: Item, ticks: Int, entity: Int = 0, goal: Item? = null, item: Item? = null) {
            val duration = travel(player, at)
            val flight = CursorFlight(at, entity, Item.getId(icon), now, duration, false)
            slots[free.next()] = Job(flight, now + duration + ticks, action, goal, item)
        }
        fun defend() {
            val mob = mobs.next()
            send(Action.Fight(mob), mob.position(), weapon(inventory).item, 4, mob.id)
        }

        // 优先保证一名护卫，其余先处理物品。没有可做的目标时，可同时对付多只怪物。
        if (mobs.hasNext() && slots.none { it?.action is Action.Fight }) defend()
        if (!free.hasNext()) return
        val drops = level.getEntitiesOfClass(ItemEntity::class.java, area) { canTake(player, it) }
            .sortedBy { it.distanceToSqr(player) }.distinctBy { it.item.item }.associateBy { it.item.item }
        val sites = survey.candidates(player, denied.keys)
        val nearby = drops.keys + sites.keys
        val active = slots.filterNotNull().mapNotNull { job ->
            job.goal?.let { it to checkNotNull(job.item) }
        }.toMap()
        val tasks = recipes.dispatch(inventory, heat, goals, nearby, active, slots.count { it == null })
        for ((goal, step) in tasks) {
            val item = step.item
            val drop = drops[item]
            val site = sites[item]
            when {
                step.make != null -> {
                    val station = if (step.make.cooking) Items.FURNACE else Items.CRAFTING_TABLE
                    send(Action.Make(step.make), player.position().add(0.0, 2.4, 0.0), station,
                        step.make.duration, player.id, goal, item)
                }
                drop != null -> if (!drop.hasPickUpDelay() && (player.inventory.freeSlot >= 0 ||
                        player.inventory.getSlotWithRemainingSpace(drop.item) >= 0))
                    send(Action.Collect(drop), drop.position(), item, 0, drop.id, goal, item)
                site != null && inventory.any { it.isEmpty || it.item === item && it.count < it.maxStackSize } ->
                    send(Action.Mine(site), Vec3.atCenterOf(site.pos), site.tool, site.ticks, goal = goal, item = item)
            }
        }
        while (free.hasNext() && mobs.hasNext()) defend()
    }

    private fun perform(player: ServerPlayer, job: Job, goals: Map<Item, Int>): Boolean {
        val inventory = player.inventory.nonEquipmentItems
        when (val action = job.action) {
            is Action.Fight -> {
                val mob = action.mob
                if (!hostile(player, mob)) return false
                val weapon = weapon(inventory)
                val damage = weapon.get(DataComponents.ATTRIBUTE_MODIFIERS)
                    ?.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND) ?: 1.0
                if (!mob.hurtServer(level, player.damageSources().playerAttack(player), damage.toFloat())) return false
                if (!weapon.isEmpty && weapon.hurtEnemy(mob, player)) weapon.postHurtEnemy(mob, player)
                return true
            }
            is Action.Collect -> {
                val drop = action.drop
                if (!canTake(player, drop) || drop.item.item !== job.item || drop.hasPickUpDelay()) return false
                val count = drop.item.count
                drop.playerTouch(player)
                return drop.isRemoved || drop.item.count < count
            }
            is Action.Mine -> {
                if (survey.mine(player, action.site, checkNotNull(job.item))) return true
                denied[action.site.pos] = level.gameTime + 100
                return false
            }
            is Action.Make -> {
                val change = action.formula.prepare(inventory, heat, goals, level) ?: return false
                for ((i, stack) in change.stacks.withIndex()) {
                    if (!ItemStack.matches(inventory[i], stack)) player.inventory.setItem(i, stack)
                }
                player.inventory.setChanged()
                heat = change.heat
                return true
            }
            null -> return false
        }
    }

    private fun hostile(player: ServerPlayer, mob: Mob): Boolean =
        mob is Enemy && !com.randomperks.game.NecromancerService.isFollower(mob) &&
            !com.randomperks.game.BeastService.controlled(mob) && mob.level() === level && mob.isAlive && !mob.isRemoved && !mob.isInvulnerable &&
            mob.isAttackable && !mob.isAlliedTo(player) && mob.distanceToSqr(player) <= CursorSurvey.RANGE_SQR &&
            (mob !is NeutralMob || mob.target === player) && (mob !is OwnableEntity || mob.ownerReference == null)

    private fun canTake(player: ServerPlayer, drop: ItemEntity) =
        drop.isAlive && drop.level() === level && (drop.owner == null || drop.owner === player) &&
            drop.distanceToSqr(player) <= CursorSurvey.RANGE_SQR

    companion object {
        internal fun weapon(stacks: List<ItemStack>): ItemStack = stacks
            .filter { it.`is`(ItemTags.SWORDS) || it.`is`(ItemTags.AXES) }
            .maxByOrNull { it.get(DataComponents.ATTRIBUTE_MODIFIERS)
                ?.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND) ?: 1.0 } ?: ItemStack.EMPTY
    }
}
