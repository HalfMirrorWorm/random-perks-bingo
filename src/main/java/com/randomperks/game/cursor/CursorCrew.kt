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
internal class CursorCrew(val level: ServerLevel, val cardId: UUID, recipes: CursorRecipes) {
    private val planner = CursorPlanner(recipes)
    private val survey = CursorSurvey()
    private val guide = CursorLootGuide()
    private val slots = arrayOfNulls<Job>(CursorFlight.COUNT)
    private val denied = mutableMapOf<Any, Long>()
    private var heat = 0
    private var planted = false
    private var nextDispatch = 0L
    private var nextGuard = 0L

    private data class Job(val flight: CursorFlight, val end: Long, val target: Target? = null, val work: Work? = null)
    fun claims(): List<Any> = slots.mapNotNull { it?.work?.supply?.key ?: it?.target?.site?.pos }
    private fun travel(player: ServerPlayer, pos: Vec3) =
        ceil(player.position().distanceTo(pos) / 1.6).toInt().coerceIn(4, 22)

    private fun returning(p: ServerPlayer, target: Target, icon: Item = Items.AIR): Job {
        val at = target.location(p)
        val time = travel(p, at).coerceAtLeast(if (icon === Items.AIR) 4 else 8)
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

    private fun canReplenish(p: ServerPlayer, board: CursorBoard, target: Target): Boolean {
        // 保留棋盘需要的矿石原方块，避免等待精准采集时被补给任务挖成原料。
        val block = target.site?.state?.block?.asItem()
        if (block != null && block in board.goals && board.needed(block) { count(p, it) }) return false
        return CursorReserves.safe(p, target)
    }

    private fun spareSeed(p: ServerPlayer, board: CursorBoard): ItemStack? {
        val stacks = inventory(p)
        val available = CursorRecipes.available(stacks, board.goals)
        for (item in plantingSeeds) {
            val pending = slots.sumOf { it?.work?.fees?.get(item) ?: 0 }
            val free = stacks.indices.filter { i -> stacks[i].item === item && stacks[i] !== p.useItem && available[i] > 0 }
            if (free.sumOf { available[it] } > pending) return stacks[free.first()]
        }
        return null
    }

    private fun preparePlanting(p: ServerPlayer, board: CursorBoard): CursorBoard {
        if (p.isCreative || !board.plantSeed || planted || survey.farmland(p) == null || spareSeed(p, board) != null)
            return board
        // 只筹备一份未被其他格子占用的种子。
        val options = plantingSeeds - board.goals.keys
        return if (options.isEmpty()) board else board.copy(goals = board.goals + options.associateWith { 1 },
            alternatives = board.alternatives + listOf(options), seedSupplies = options)
    }

    private lateinit var currentBoard: CursorBoard
    fun tick(p: ServerPlayer, readBoard: () -> CursorBoard, occupied: Set<Any>): List<CursorFlight?>? {
        val now = level.gameTime
        // 平时只检查身边的直接威胁，不为守卫提高整张棋盘和配方的计算频率。
        if (now < nextDispatch && now >= nextGuard) {
            nextGuard = now + 4
            if (level.getEntitiesOfClass(Mob::class.java, p.boundingBox.inflate(12.0)) { mob ->
                    (mob.target === p || mob is Creeper && mob.distanceToSqr(p) < 36) &&
                        slots.none { it?.target?.entity === mob } && CursorActions.hostile(p, mob)
                }.isNotEmpty()) nextDispatch = now
        }
        if (!::currentBoard.isInitialized || now >= nextDispatch || slots.any { it != null && it.end <= now })
            currentBoard = preparePlanting(p, readBoard())
        val board = currentBoard
        var changed = false
        if (!p.isCreative) {
            guide.tick(p, board)
            survey.scan(p)
            val scout = Math.floorMod(now, CursorFlight.COUNT)
            if (slots[scout] == null) survey.patrol(p, scout)
            if (PerkStateManager.get(p.uuid)?.hasPerk(DelverPerks.XrayVision.id) == true)
                survey.scan(p)
        }
        for (i in slots.indices) {
            val job = slots[i] ?: continue
            val target = job.target
            if (target == null) {
                if (now >= job.end) {
                    slots[i] = null
                    nextDispatch = now
                    changed = true
                }
                continue
            }
            val work = job.work
            val needed = when {
                work == null -> target.site?.use != Use.PLANT || board.plantSeed && !planted
                work.spare -> CursorReserves.needed(inventory(p), work.item)
                else -> board.needed(work.goal) { count(p, it) } &&
                    (work.support == null || count(p, work.support) == 0)
            }
            val valid = needed &&
                target.entity?.let { it.isAlive && it.level() === level && it.distanceToSqr(p) <= CursorSurvey.RANGE_SQR } != false &&
                target.site?.let { CursorSurvey.accessible(p, it.pos) && it.matches(level.getBlockState(it.pos)) } != false
            val elapsed = now - job.flight.start - job.flight.travel
            val brushing = target.site?.use == Use.BRUSH
            val sifting = target.recycled === Items.GRAVEL
            if (valid && now < job.end) {
                if (elapsed >= 0 && elapsed % 2 == 0L) cracks(p, i, job, false)
                val brushTick = brushing && elapsed >= 0 && elapsed % 10 == 0L
                val siftTick = sifting && elapsed > 0 && elapsed % CursorGravel.INTERVAL == 0L
                if (!brushTick && !siftTick) continue
            }
            val icon = if (valid && (!brushing || now < job.end)) perform(p, board, job) else null
            if (valid && now < job.end && (brushing && icon == null || sifting && icon === Items.GRAVEL)) continue
            cracks(p, i, job, true)
            if (icon == null) work?.supply?.let { denied[it.key] = now + 60 }
            else if (work != null && !work.spare && work.goal !in board.seedSupplies &&
                count(p, work.goal) >= board.goals.getValue(work.goal)) {
                RecapService.recordTrigger(p, CursorService.ID)
                com.randomperks.RandomPerksMod.logger.info("[RandomPerks] Cursor delivered {} for {} via {}",
                    work.goal, p.scoreboardName, target.task)
            }
            // 命中后留在敌人身边继续攻击，不在每次挥击之间飞回主人身边。
            val mob = target.entity as? Mob
            if (icon != null && mob != null && mob.isAlive &&
                (target.task == CursorTask.FIGHT || target.task == CursorTask.HUNT) &&
                slots.none { it !== job && it?.target?.entity === mob && it.end <= now + 10 }) {
                slots[i] = job.copy(flight = job.flight.copy(destination = mob.position(),
                    start = now - 1, travel = 1, duration = 10), end = now + 10)
                changed = true
                continue
            }
            slots[i] = returning(p, target, icon ?: Items.AIR)
            changed = true
        }
        if (now >= nextDispatch) {
            nextGuard = now + 4
            nextDispatch = now + if (slots.any { it == null }) 6 else 8
            denied.entries.removeIf { it.value <= now }
            assign(p, board, occupied)
            changed = true
        }
        return if (changed) slots.map { it?.flight } else null
    }

    private fun tools(p: ServerPlayer) = inventory(p).filter { !it.isEmpty &&
        it.customName == null && !it.nextDamageWillBreak() && it !== p.useItem }

    private fun assign(p: ServerPlayer, board: CursorBoard, occupied: Set<Any>) {
        val now = level.gameTime
        val tools = tools(p)
        val area = p.boundingBox.inflate(32.0)
        val mobs = level.getEntitiesOfClass(Mob::class.java, area) { it.isAlive && it.distanceToSqr(p) <= 1024 }
        val ignored = occupied + denied.keys + claims()
        val drops = if (p.isCreative) emptyList() else CursorOffers.drops(p, ignored)
        if (drops.isNotEmpty()) {
            val loose = drops.filter { it.item.componentsPatch.isEmpty }.groupingBy { it.item.item }
                .fold(0) { n, e -> n + e.item.count }.toMutableMap()
            // 只有可拾取的掉落物才能顶替工作。目标已足量时同时撤回它的各原料任务。
            for (i in slots.indices) {
                val job = slots[i] ?: continue
                val work = job.work ?: continue
                if (work.spare || work.supply?.pickup == true || job.target?.site?.use == Use.BRUSH) continue
                val goalDrops = loose[work.goal] ?: 0
                val enough = goalDrops > 0 && count(p, work.goal) + goalDrops >= board.goals.getValue(work.goal)
                if (!enough) {
                    val n = loose[work.item] ?: continue
                    if (n < work.amount) continue
                    loose[work.item] = n - work.amount
                }
                cracks(p, i, job, true)
                slots[i] = null
            }
        }
        val engaged = slots.mapNotNull { it?.target?.entity?.id }.toMutableSet()
        val enemies = mobs.filter { CursorActions.hostile(p, it) }.sortedBy {
            it.distanceToSqr(p) - (if (it.target === p) 1200 else 0) -
                (if (it is Creeper && it.distanceToSqr(p) <= 36) 1600 else if (it.type == EntityTypes.SKELETON) 80 else 0)
        }
        fun available(i: Int) = slots[i] == null || slots[i]?.work?.spare == true
        fun send(target: Target, work: Work? = null, delay: Int = 0) {
            val i = preferred(target.task, slots.indices.filter { slots[it] == null },
                slots.indices.filter { slots[it]?.work?.spare == true }, work?.spare == true) ?: return
            slots[i]?.let { cracks(p, i, it, true) }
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
        if (urgent != null && slots.indices.none { available(it) || slots[it]?.target?.task == CursorTask.FIGHT }) {
            val i = slots.indices.maxBy { slots[it]!!.end }
            val old = slots[i]!!
            if (old.end > now + 10) { cracks(p, i, old, true); slots[i] = null }
        }
        if (urgent != null) defend(urgent)
        // 击杀统计按目标实体类型匹配。每种只追一只，进度仍由原版击杀和 Bingo 统计结算。
        if (!p.isCreative && (board.hunts.isNotEmpty() || board.killHostile)) {
            val pursuing = enemies.filter { it.id in engaged }.mapTo(hashSetOf()) { it.type }
            for (mob in enemies.sortedByDescending { board.hunts[it.type] ?: -1 }) {
                if (slots.indices.none(::available)) break
                if (mob.id in engaged || mob.isBaby || !p.hasLineOfSight(mob)) continue
                if (mob.type !in board.hunts && !(board.killHostile && pursuing.isEmpty())) continue
                if (pursuing.add(mob.type)) defend(mob)
            }
        }
        if (slots.indices.none(::available)) return
        val offers = if (p.isCreative) null else
            CursorOffers(p, board, tools, survey, ignored, engaged, mobs, drops)
        if (offers != null && board.goals.isNotEmpty()) {
            val jobs = slots.mapNotNull { it?.work }
            val work = planner.assign(inventory(p), heat, board.goals, offers.targets.keys.toList(),
                jobs, slots.indices.count(::available), board.priority, board, offers.missingTools)
            for (task in work) {
                val target = task.supply?.let { offers.targets[it] } ?: task.make?.let {
                    if (it.oxidation) Target(CursorTask.MAKE, it.output, it.duration)
                    else if (it.cooking) Target(CursorTask.SMELT, Items.FURNACE, it.duration)
                    else if (it.recipe is net.minecraft.world.item.crafting.StonecutterRecipe)
                        Target(CursorTask.MAKE, Items.STONECUTTER, it.duration)
                    else Target(CursorTask.MAKE, Items.CRAFTING_TABLE, it.duration)
                } ?: continue
                if (target.entity?.id in engaged) continue
                if (task.make != null && inventory(p).none { it.isEmpty } &&
                    task.make.prepare(inventory(p), heat, board.goals, level, task.inputs) == null) continue
                send(target, task)
            }
        }
        if (board.plantSeed && !planted && !p.isCreative && slots.indices.any(::available) &&
            slots.none { it?.target?.site?.use == Use.PLANT }) {
            val seed = spareSeed(p, board)
            val pos = if (seed != null) survey.farmland(p, ignored + claims()) else null
            if (seed != null && pos != null) {
                val site = CursorSurvey.Site(pos, level.getBlockState(pos), seed.item, 8, Use.PLANT)
                send(Target(CursorTask.USE, seed.item, site.ticks, site))
            }
        }
        val patrol = enemies.filter { it in danger || it.distanceToSqr(p) < 100 }
        for (mob in patrol) if (mob.id !in engaged && slots.indices.any(::available)) defend(mob)
        // 强敌可由多个鼠标轮流攻击，避开原版受伤无敌帧。
        val strong = patrol.firstOrNull { it.health >= 16f }
        if (strong != null) {
            val assigned = slots.count { it?.target?.entity === strong }
            if (assigned in 1..2 && slots.indices.any(::available)) defend(strong, assigned * 10)
        }
        if (offers == null || slots.none { it == null }) return
        val spare = CursorReserves.plan(inventory(p), slots.mapNotNull { it?.work }, slots.count { it == null },
            offers.targets.keys) { canReplenish(p, board, offers.targets.getValue(it)) }
        for (task in spare) send(offers.targets.getValue(checkNotNull(task.supply)), task)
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
                    work?.item !== Items.MUTTON && tools(p).any { it.`is`(Items.SHEARS) })) return null
            val weapon = tool ?: return null
            val source = p.damageSources().playerAttack(p)
            val damage = EnchantmentHelper.modifyDamage(level, weapon, mob, source, CursorActions.damage(weapon).toFloat())
            val loot = CursorActions.collectNew(p, mob.position(), { item ->
                item === work?.item || board.needed(item) { count(p, it) }
            }) { mob.hurtServer(level, source, damage) } ?: return null
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, mob.x, mob.y + mob.bbHeight * 0.55, mob.z, 1, 0.0, 0.0, 0.0, 0.0)
            level.playSound(null, mob.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.45f, 1.3f)
            if (!weapon.isEmpty && weapon.hurtEnemy(mob, p)) weapon.postHurtEnemy(mob, p)
            return loot
        }
        if (work == null && target.site?.use == Use.PLANT && !p.isCreative) {
            val seed = spareSeed(p, board)?.takeIf { it.item === target.icon } ?: return null
            if (!CursorActions.block(p, target.site, Items.AIR, seed, survey)) return null
            planted = true
            RecapService.recordTrigger(p, CursorService.ID)
            com.randomperks.RandomPerksMod.logger.info("[RandomPerks] Cursor planted {} for {}", target.icon, p.scoreboardName)
            return Items.AIR
        }
        if (work == null || work.spare && !canReplenish(p, board, target)) return null
        val reserve = board.goals
        if (work.make != null) {
            val change = work.make.prepare(inventory(p), heat, reserve, level, work.inputs) ?: return null
            commit(p, change.stacks)
            heat = change.heat
            return work.item
        }
        if (work.fees.any { (item, n) -> count(p, item) < n + (board.goals[item] ?: 0) }) return null
        when (val e = target.entity) {
            is ItemEntity -> return if (e.item.item === work.item && CursorActions.pickup(p, e)) work.item else null
            is net.minecraft.world.entity.npc.villager.Villager ->
                return if (CursorCartography.buy(p, e, board, work)) work.item else null
            is Mob -> {
                val before = count(p, work.item)
                return CursorActions.collectNew(p, e.position()) {
                    tool != null && CursorActions.animal(p, e, tool)
                }?.let { if (count(p, work.item) > before) work.item else it }
            }
        }
        target.recycled?.let { item ->
            if (item in CursorStatues.stages) {
                if (work.goal !== work.item || tool == null || !tool.`is`(net.minecraft.tags.ItemTags.AXES)) return null
                val next = CursorStatues.prepare(inventory(p), reserve, item, work.goal) ?: return null
                commit(p, next)
                tool.hurtAndBreak(1, p, net.minecraft.world.entity.EquipmentSlot.MAINHAND)
                return CursorStatues.next(item, work.goal)
            }
            if (item === Items.GRAVEL && work.item === Items.FLINT) return CursorGravel.sift(p, reserve)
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
        private val plantingSeeds by lazy {
            setOf(Items.WHEAT_SEEDS, Items.BEETROOT_SEEDS, Items.PUMPKIN_SEEDS, Items.MELON_SEEDS)
        }

        internal fun preferred(task: CursorTask, free: List<Int>, gathering: List<Int> = emptyList(),
                               spare: Boolean = false): Int? {
            // 优先召回巡查中的鼠标。只有正式任务和战斗可以打断补给。
            val candidates = if (free.isEmpty() && !spare) gathering else free
            val index = when (task) {
                CursorTask.MINE -> 0
                CursorTask.FIGHT, CursorTask.HUNT -> 1
                CursorTask.SMELT, CursorTask.MAKE, CursorTask.RECYCLE -> 2
                CursorTask.GATHER, CursorTask.USE -> 3
                CursorTask.PICKUP -> 4
            }
            return if (index in candidates) index else candidates.firstOrNull()
        }

        internal fun commit(p: ServerPlayer, stacks: List<ItemStack>) {
            for ((i, stack) in stacks.withIndex()) {
                if (!ItemStack.matches(p.inventory.getItem(i), stack)) p.inventory.setItem(i, stack)
            }
            p.inventory.setChanged()
        }
    }
}
