package com.randomperks.game.cursor

import com.randomperks.game.*
import com.randomperks.game.cursor.CursorSurvey.Use
import com.randomperks.recap.RecapService
import com.randomperks.perk.content.DelverPerks
import com.randomperks.state.PerkStateManager
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.enchantment.EnchantmentHelper
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.ceil

/** 不预扣实物。工作时预留材料，完成时重新核验当前背包、目标和权限。 */
internal class CursorCrew(val level: ServerLevel, val cardId: UUID, recipes: CursorRecipes, val options: CursorSettings) {
    private val planner = CursorPlanner(recipes)
    private val survey = CursorSurvey()
    private val slots = arrayOfNulls<Job>(CursorFlight.COUNT)
    private val denied = mutableMapOf<Any, Long>()
    private var heat = 0
    private var nextDispatch = 0L
    private var recallUntil = 0L
    private var idle = false
    private var lastOrder = -1L

    private data class Job(val flight: CursorFlight, val end: Long, val target: Target? = null, val work: Work? = null)
    fun claims(): List<Any> = slots.mapNotNull { it?.work?.supply?.key ?: it?.target?.site?.pos }
    fun panel(board: CursorBoard) = options.panel(board, level.gameTime < recallUntil,
        slots.map { Item.getId(it?.work?.goal ?: Items.AIR) })
    fun order(p: ServerPlayer, board: CursorBoard, packet: CursorOrder) {
        if (lastOrder == level.gameTime || !options.change(p, board, packet)) return
        lastOrder = level.gameTime
        recallUntil = when (packet.action) {
            CursorOrder.RECALL -> if (options.mode == CursorMode.PAUSE) 0 else lastOrder + 100
            CursorOrder.LOCK -> recallUntil
            else -> 0
        }
        cancel(p)
    }

    private fun travel(player: ServerPlayer, pos: Vec3) =
        ceil(player.position().distanceTo(pos) / 1.6).toInt().coerceIn(4, 22)

    private fun returning(p: ServerPlayer, target: Target, icon: Item = Items.AIR): Job {
        val at = target.location(p)
        val time = travel(p, at)
        return Job(CursorFlight(at, 0, Item.getId(icon), level.gameTime, time, true, target.task), level.gameTime + time)
    }

    private fun cracks(p: ServerPlayer, i: Int, job: Job, clear: Boolean) {
        val t = job.target ?: return
        val site = t.site ?: return
        if (t.task != CursorTask.MINE && t.task != CursorTask.GATHER) return
        val elapsed = level.gameTime - job.flight.start - job.flight.travel
        if (!clear && elapsed < 0) return
        val progress = if (clear) -1 else (elapsed * 10 / t.duration).toInt().coerceIn(0, 9)
        level.destroyBlockProgress(-1000 - p.id * CursorFlight.COUNT - i, site.pos, progress)
        if (!clear && elapsed % 10 == 0L) {
            val sound = site.state.soundType
            level.playSound(null, site.pos, sound.hitSound, net.minecraft.sounds.SoundSource.BLOCKS, 0.28f, 1.1f)
        }
    }

    fun cancel(p: ServerPlayer) {
        for (i in slots.indices) {
            val job = slots[i] ?: continue
            cracks(p, i, job, true)
            if (job.target != null) slots[i] = returning(p, job.target)
        }
        nextDispatch = 0
    }

    private fun inventory(p: ServerPlayer) = p.inventory.nonEquipmentItems
    private fun count(p: ServerPlayer, item: Item) = inventory(p).sumOf { if (it.item === item) it.count else 0 }
    private fun reserved(board: CursorBoard): Map<Item, Int> = board.goals.toMutableMap().apply {
        for (item in options.locked) put(item, Int.MAX_VALUE)
    }

    lateinit var currentBoard: CursorBoard
        private set
    fun tick(p: ServerPlayer, readBoard: () -> CursorBoard, occupied: Set<Any>): List<CursorFlight?>? {
        val now = level.gameTime
        if (!::currentBoard.isInitialized || now >= nextDispatch || slots.any { it != null && it.end <= now })
            currentBoard = readBoard()
        val board = currentBoard
        var changed = false
        if (options.focus != null && options.focus !in board.goals) {
            options.finishFocus()
            cancel(p)
        }
        val working = options.mode != CursorMode.PAUSE && now >= recallUntil
        if (working && board.goals.isNotEmpty() && !p.isCreative) {
            survey.scan(p, idle)
            if (PerkStateManager.get(p.uuid)?.hasPerk(DelverPerks.XrayVision.id) == true)
                survey.scan(p, false)
        }
        for (i in slots.indices) {
            val job = slots[i] ?: continue
            val target = job.target
            if (target == null) {
                if (now >= job.end) { slots[i] = null; changed = true }
                continue
            }
            val work = job.work
            val valid = working && (work == null || count(p, work.goal) < (board.goals[work.goal] ?: 0)) &&
                target.entity?.let { it.isAlive && it.level() === level && it.distanceToSqr(p) <= CursorSurvey.RANGE_SQR } != false &&
                target.site?.let { CursorSurvey.accessible(p, it.pos) && it.matches(level.getBlockState(it.pos)) } != false
            val elapsed = now - job.flight.start - job.flight.travel
            val brushing = target.site?.use == Use.BRUSH
            if (valid && now < job.end) {
                if (elapsed >= 0 && elapsed % 2 == 0L) cracks(p, i, job, false)
                if (!brushing || elapsed < 0 || elapsed % 10 != 0L) continue
            }
            val icon = if (valid && (!brushing || now < job.end)) perform(p, board, job) else null
            if (valid && brushing && icon == null && now < job.end) continue
            cracks(p, i, job, true)
            if (icon == null) work?.supply?.let { denied[it.key] = now + 60 }
            else {
                options.record(target.task)
                if (work != null && count(p, work.goal) >= board.goals.getValue(work.goal)) {
                    options.delivered()
                    RecapService.recordTrigger(p, CursorService.ID)
                }
            }
            slots[i] = returning(p, target, icon ?: Items.AIR)
            changed = true
        }
        if (now >= nextDispatch) {
            nextDispatch = now + if (idle) 15 else 10
            denied.entries.removeIf { it.value <= now }
            if (working) assign(p, board, occupied)
            idle = slots.none { it?.target != null }
            changed = true
        }
        return if (changed) slots.map { it?.flight } else null
    }

    private fun tools(p: ServerPlayer) = inventory(p).filter { !it.isEmpty && it.item !in options.locked &&
        it.customName == null && !it.nextDamageWillBreak() && it !== p.useItem }

    private fun assign(p: ServerPlayer, board: CursorBoard, occupied: Set<Any>) {
        val now = level.gameTime
        val tools = tools(p)
        val area = p.boundingBox.inflate(32.0)
        val mobs = level.getEntitiesOfClass(Mob::class.java, area) { it.isAlive && it.distanceToSqr(p) <= 1024 }
        val engaged = slots.mapNotNull { it?.target?.entity?.id }.toMutableSet()
        val enemies = mobs.filter { CursorActions.hostile(p, it) }.sortedBy {
            it.distanceToSqr(p) - (if (it.target === p) 1200 else 0) -
                (if (it is Creeper && it.distanceToSqr(p) <= 36) 1600 else if (it.type == EntityTypes.SKELETON) 80 else 0)
        }
        fun send(target: Target, work: Work? = null, delay: Int = 0) {
            val i = preferred(target.task, slots.indices.filter { slots[it] == null }) ?: return
            val at = target.location(p)
            val travel = travel(p, at)
            val width = work?.make?.width ?: 3
            val grid = if (work?.make == null) emptyList() else List(9) { k ->
                val j = k / 3 * width + k % 3
                Item.getId(if (k % 3 >= width) Items.AIR else work.inputs.getOrNull(j) ?: Items.AIR)
            }
            val flight = CursorFlight(at, target.entity?.id ?: 0, Item.getId(target.icon), now, travel, false,
                target.task, Item.getId(work?.item ?: Items.AIR),
                target.duration + delay, grid)
            slots[i] = Job(flight, now + travel + target.duration + delay, target, work)
            target.entity?.let { engaged.add(it.id) }
        }
        fun defend(mob: Mob, delay: Int = 0) =
            send(Target(CursorTask.FIGHT, CursorActions.weapon(tools).item, 5, entity = mob), delay = delay)
        val danger = enemies.filter { it.target === p || it is Creeper && it.distanceToSqr(p) < 36 }
        val urgent = danger.firstOrNull { it.id !in engaged }
        if (urgent != null && slots.none { it == null || it.target?.task == CursorTask.FIGHT }) {
            val i = slots.indices.maxBy { slots[it]!!.end }
            val old = slots[i]!!
            if (old.end > now + 10) { cracks(p, i, old, true); slots[i] = null }
        }
        if (urgent != null) defend(urgent)
        if (options.mode == CursorMode.COMBAT) {
            enemies.filter { it.id !in engaged }.take(3).forEach { defend(it) }
        }
        if (slots.none { it == null }) return
        if (!p.isCreative && board.goals.isNotEmpty()) {
            val jobs = slots.mapNotNull { it?.work }
            val offers = CursorOffers(p, board, tools, survey, occupied + denied.keys + claims(), engaged, mobs)
            val work = planner.assign(inventory(p), heat, board.goals, offers.targets.keys.toList(),
                jobs, slots.count { it == null }, board.priority, options.locked, options.focus)
            for (task in work) {
                val target = task.supply?.let { offers.targets[it] } ?: task.make?.let {
                    if (it.cooking) Target(CursorTask.SMELT, Items.FURNACE, it.duration)
                    else Target(CursorTask.MAKE, Items.CRAFTING_TABLE, it.duration)
                } ?: continue
                if (target.entity?.id in engaged) continue
                if (task.make != null && inventory(p).none { it.isEmpty } &&
                    task.make.prepare(inventory(p), heat, reserved(board), level, task.inputs) == null) continue
                send(target, task)
            }
            if (slots.all { it == null } && options.focus == null) offers.stockpile(options.locked)?.let { send(it) }
        }
        val patrol = when (options.mode) {
            CursorMode.COMBAT -> enemies
            CursorMode.AUTO -> enemies.filter { it in danger || it.distanceToSqr(p) < 100 }
            else -> danger
        }
        for (mob in patrol) if (mob.id !in engaged && slots.any { it == null }) defend(mob)
        // 强敌可由多个鼠标轮流攻击，避开原版受伤无敌帧。
        val strong = patrol.firstOrNull { it.health >= 16f } ?: return
        val assigned = slots.count { it?.target?.entity === strong }
        if (assigned in 1..2 && slots.any { it == null }) defend(strong, assigned * 10)
    }

    private fun perform(p: ServerPlayer, board: CursorBoard, job: Job): Item? {
        val target = job.target ?: return null
        val work = job.work
        if (p.isCreative && work != null) return null
        val tool = if (target.icon === Items.AIR) ItemStack.EMPTY else tools(p).firstOrNull {
            if (it.item !== target.icon) return@firstOrNull false
            val site = target.site ?: return@firstOrNull true
            when (site.use) {
                Use.SILK -> MiningProducts.silk(it) ||
                    PerkStateManager.get(p.uuid)?.hasPerk(DelverPerks.FineTouch.id) == true
                Use.MINE, Use.SMELT -> site.state.block.asItem() === work?.item || !MiningProducts.silk(it)
                else -> true
            }
        }
        if (target.task == CursorTask.FIGHT || target.task == CursorTask.HUNT) {
            val mob = target.entity as? Mob ?: return null
            if (target.task == CursorTask.FIGHT && !CursorActions.hostile(p, mob) ||
                !CursorActions.reachable(p, mob) || target.task == CursorTask.HUNT &&
                (mob.isBaby || !p.hasLineOfSight(mob) || mob is net.minecraft.world.entity.animal.sheep.Sheep &&
                    tools(p).any { it.`is`(Items.SHEARS) })) return null
            val weapon = tool ?: return null
            val source = p.damageSources().playerAttack(p)
            val damage = EnchantmentHelper.modifyDamage(level, weapon, mob, source, CursorActions.damage(weapon).toFloat())
            if (!mob.hurtServer(level, source, damage)) return null
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, mob.x, mob.y + mob.bbHeight * 0.55, mob.z, 1, 0.0, 0.0, 0.0, 0.0)
            level.playSound(null, mob.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.45f, 1.3f)
            if (!weapon.isEmpty && weapon.hurtEnemy(mob, p)) weapon.postHurtEnemy(mob, p)
            return Items.AIR
        }
        if (work == null) {
            val site = target.site ?: return null
            if (tool == null || !CursorOffers.needsWood(board, inventory(p))) return null
            return CursorActions.collectNew(p, target.location(p)) {
                CursorActions.block(p, site, site.state.block.asItem(), tool, survey)
            }
        }
        val reserve = reserved(board)
        if (work.make != null) {
            val change = work.make.prepare(inventory(p), heat, reserve, level, work.inputs) ?: return null
            commit(p, change.stacks)
            heat = change.heat
            return work.item
        }
        if (work.fees.any { (item, n) -> count(p, item) < n + (board.goals[item] ?: 0) || item in options.locked }) return null
        when (val e = target.entity) {
            is ItemEntity -> return if (e.item.item === work.item && CursorActions.pickup(p, e)) work.item else null
            is Mob -> {
                val before = count(p, work.item)
                return CursorActions.collectNew(p, e.position()) {
                    tool != null && CursorActions.animal(p, e, tool)
                }?.let { if (count(p, work.item) > before) work.item else it }
            }
        }
        target.recycled?.let { item ->
            if (!CursorOffers.recycle(p, item, work.item, reserve)) return null
            return work.item
        }
        val site = target.site ?: return null
        val before = count(p, work.item)
        return CursorActions.collectNew(p, target.location(p)) {
            tool != null && CursorActions.block(p, site, work.item, tool, survey)
        }?.let { if (count(p, work.item) > before) work.item else it }
    }

    companion object {
        internal fun preferred(task: CursorTask, free: List<Int>): Int? {
            val index = when (task) {
                CursorTask.MINE -> 0
                CursorTask.FIGHT, CursorTask.HUNT -> 1
                CursorTask.SMELT, CursorTask.MAKE, CursorTask.RECYCLE -> 2
                CursorTask.GATHER, CursorTask.USE -> 3
                CursorTask.PICKUP -> 4
            }
            return if (index in free) index else free.firstOrNull()
        }

        internal fun commit(p: ServerPlayer, stacks: List<ItemStack>) {
            for ((i, stack) in stacks.withIndex()) {
                if (!ItemStack.matches(p.inventory.getItem(i), stack)) p.inventory.setItem(i, stack)
            }
            p.inventory.setChanged()
        }
    }
}
