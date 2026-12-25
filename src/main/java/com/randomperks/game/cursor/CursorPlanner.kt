package com.randomperks.game.cursor

import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** 一次可执行动作。key 是实际方块坐标或实体 UUID，而非产物类型。 */
internal data class Supply(
    val item: Item, val key: Any, val cost: Int, val quantity: Int = 1,
    val spend: Map<Item, Int> = emptyMap(), val pickup: Boolean = false,
)
internal data class Work(
    val goal: Item, val item: Item, val supply: Supply? = null, val make: CursorRecipes.Formula? = null,
    val inputs: List<Item?> = emptyList(), val fees: Map<Item, Int> = emptyMap(),
    val spare: Boolean = false, val support: Item? = null,
) {
    val amount get() = make?.outputCount ?: supply?.quantity ?: 1
    val kind get() = when {
        supply?.pickup == true -> 0
        make != null && !make.cooking -> 1
        make == null -> 2
        else -> 3
    }
    val cost get() = supply?.cost ?: make?.duration ?: 0
}

/** 当轮共享的材料账。现货、在途产物和燃料分别记录，只有已备齐的步骤才能开始制作。 */
internal class CursorPlanner(private val recipes: CursorRecipes) {
    private class Stock(
        val hand: MutableMap<Item, Int>, var heat: Int,
        val future: MutableMap<Item, Int> = mutableMapOf(), var pendingHeat: Int = 0,
        val taken: MutableSet<Any> = mutableSetOf(), val jobs: MutableList<Work> = mutableListOf(),
    ) {
        fun fork() = Stock(hand.toMutableMap(), heat, future.toMutableMap(), pendingHeat, taken.toMutableSet(), jobs.toMutableList())
        fun consume(item: Item, n: Int = 1) {
            hand[item] = ((hand[item] ?: 0) - n).coerceAtLeast(0)
        }
        fun promise(item: Item, amount: Int) { future[item] = (future[item] ?: 0) + amount }
        fun book(work: Work) {
            work.supply?.let { taken.add(it.key) }
            for ((item, count) in work.fees) consume(item, count)
            work.make?.takeIf { it.cooking }?.let {
                if (heat < it.duration) {
                    val fuel = CursorRecipes.FUELS.firstOrNull { fuel -> (hand[fuel] ?: 0) > 0 }
                    if (fuel != null) { consume(fuel); heat += CursorRecipes.COAL_TICKS }
                }
                heat = (heat - it.duration).coerceAtLeast(0)
            }
            promise(work.item, work.amount)
        }
    }

    private class Search(
        val recipes: CursorRecipes, val goal: Item, val supplies: Map<Item, List<Supply>>,
    ) {
        var budget = 128
        private val path = mutableSetOf<Item>()
        private val copperGoal = goal in CursorCopper.outputs
        private fun source(item: Item, stock: Stock) = supplies[item]?.firstOrNull { option ->
            option.key !in stock.taken && option.spend.all { (i, n) -> (stock.hand[i] ?: 0) >= n && i !in path }
        }

        /** 为当前格再取得一件材料。一次配方的剩余产量可分给后续依赖。 */
        fun request(item: Item, stock: Stock): Stock? {
            if (item in path || --budget < 0) return null
            if ((stock.future[item] ?: 0) > 0) {
                stock.promise(item, -1)
                return stock
            }
            val src = source(item, stock)?.takeIf {
                item === goal || item !in CursorCartography.maps && item !in CursorStatues.stages
            }
            if (src != null) {
                val work = Work(goal, item, src, fees = src.spend)
                stock.book(work)
                stock.promise(item, -1)
                stock.jobs.add(work)
                return stock
            }
            // 先取得工序真正需要的材料，再根据下一轮的库存与现场条件决定后续动作。
            val prerequisite = when {
                item === Items.FLINT -> Items.GRAVEL
                item === goal && item in CursorCartography.maps && supplies[item]?.any {
                    it.key !in stock.taken && (it.spend[Items.EMERALD] ?: Int.MAX_VALUE) <= (stock.hand[Items.EMERALD] ?: 0)
                } == true -> Items.COMPASS
                item === goal && item !== Items.BUCKET && supplies[item]?.any {
                    it.spend[Items.BUCKET] == 1
                } == true -> Items.BUCKET
                else -> CursorConcrete.colors[item]
            }
            if (prerequisite != null && supplies[item]?.any {
                    it.key !in stock.taken && it.spend[prerequisite] == 1
                } == true && path.size < 5) {
                path.add(item)
                try {
                    return request(prerequisite, stock)
                } finally { path.remove(item) }
            }
            // 已派出去取的矿石或正在加工的这一批耗尽后，下轮按真实产量再派。
            // 氧化最多三级，不挤占原有的五层合成深度。
            if (path.size >= 5 && (!copperGoal || path.size >= 8 ||
                    path.count { it !in CursorCopper.outputs } >= 5)) return null
            val formulas = recipes.byOutput[item] ?: return null
            path.add(item)
            try {
                val candidates = mutableListOf<Triple<List<List<Item>>, Stock, Int>>()
                for (formula in formulas) {
                    if (formula.oxidation && !copperGoal) continue
                    if (--budget < 0) break
                    val next = stock.fork()
                    val inputs = MutableList<Item?>(formula.slots.size) { null }
                    val missing = mutableListOf<List<Item>>()
                    var invalid = false
                    for (slot in formula.order) {
                        if (formula.slots[slot] == null) continue
                        val choices = formula.choices[slot]
                        val selected = choices.firstOrNull { it !in path && (next.hand[it] ?: 0) > 0 }
                        if (selected != null) {
                            inputs[slot] = selected
                            next.consume(selected)
                        } else if (choices.none { it !in path }) {
                            invalid = true
                            break
                        } else missing.add(choices)
                    }
                    if (invalid) continue
                    var waitForFuel = false
                    if (formula.cooking) {
                        if (next.heat < formula.duration) {
                            val fuel = CursorRecipes.FUELS.firstOrNull { (next.hand[it] ?: 0) > 0 && it !in path }
                            if (fuel != null) {
                                next.consume(fuel)
                                next.heat += CursorRecipes.COAL_TICKS
                            } else {
                                waitForFuel = true
                                if (next.pendingHeat < formula.duration) {
                                    missing.add(CursorRecipes.FUELS)
                                    next.pendingHeat += CursorRecipes.COAL_TICKS
                                }
                                next.pendingHeat -= formula.duration
                            }
                        }
                        if (!waitForFuel) next.heat -= formula.duration
                    }
                    if (missing.isEmpty() && !waitForFuel) {
                        next.jobs.add(Work(goal, item, make = formula, inputs = inputs,
                            fees = inputs.filterNotNull().groupingBy { it }.eachCount()))
                        next.promise(item, formula.outputCount - 1)
                        return next
                    }
                    // 现有原料足够时直接合成或切石。否则优先沿同一制品逐级加工。
                    val candidate = Triple(missing, next, formula.outputCount)
                    if (formula.oxidation) candidates.add(0, candidate) else candidates.add(candidate)
                }
                for ((missing, start, outputCount) in candidates.sortedBy { (groups, _) ->
                    groups.distinct().count { choices -> choices.none { it in supplies || (stock.future[it] ?: 0) > 0 } }
                }) {
                    var current = start
                    var possible = true
                    for (choices in missing) {
                        if (current.jobs.size >= CursorFlight.COUNT && choices.any { it in current.future }) continue
                        val preferred = choices.firstOrNull { it !in path && (current.future[it] ?: 0) > 0 }
                            ?: choices.filterNot { it in path }.minByOrNull { source(it, current)?.cost ?: Int.MAX_VALUE }
                                ?.takeIf { source(it, current) != null }
                        val sub = preferred?.let { request(it, current) }
                            ?: choices.firstNotNullOfOrNull { request(it, current) }
                        if (sub == null) {
                            // 同类材料只能先完成一部分时，保留可执行的这批任务。
                            if (choices.any { it in current.future }) continue
                            possible = false
                            break
                        }
                        current = sub
                    }
                    if (possible) {
                        current.promise(item, outputCount - 1)
                        return current
                    }
                }
                return null
            } finally { path.remove(item) }
        }
    }

    @JvmOverloads
    fun assign(
        inventory: List<ItemStack>, heat: Int, goals: Map<Item, Int>, sources: List<Supply>,
        active: List<Work>, capacity: Int, priority: Map<Item, Int> = emptyMap(),
        board: CursorBoard = CursorBoard(goals, priority), missingTools: Map<Item, Item> = emptyMap(),
    ): List<Work> {
        if (capacity <= 0 || goals.isEmpty()) return emptyList()
        val byItem = sources.sortedBy { it.cost }.groupBy { it.item }
        val counts = CursorRecipes.available(inventory, goals, allowPose = goals.keys.any { it in CursorStatues.stages })
        val stock = Stock(mutableMapOf(), heat)
        for (i in inventory.indices) {
            val item = inventory[i].item
            if (counts[i] > 0) stock.hand[item] = (stock.hand[item] ?: 0) + counts[i]
        }
        active.forEach(stock::book)
        val held = inventory.filterNot { it.isEmpty }.groupingBy { it.item }
            .fold(0) { sum, stack -> sum + stack.count }
        val chosen = active.filterNot { it.spare }.mapTo(hashSetOf()) { it.goal }
        fun eligible(goal: Item) = goal in board.direct || board.alternatives.none { group ->
            goal in group && group.any { it !== goal && it in chosen }
        }
        val weathering = active.filter { it.make?.oxidation == true }.groupingBy { it.goal }.eachCount()
        val remaining = goals.filterKeys { goal ->
            eligible(goal) && board.needed(goal) { held[it] ?: 0 }
        }.mapValues { (item, n) -> n - (held[item] ?: 0) - (weathering[item] ?: 0) }.filterValues { it > 0 }
        fun propose(goal: Item, limit: Int): List<Work> {
            val search = Search(recipes, goal, byItem)
            var sim = stock.fork()
            // 已在途的资源仅抵扣其所属目标的缺口。别的格子不能把同一份收获再算一次。
            sim.future.clear()
            for (job in active) if (job.goal === goal && job.make?.oxidation != true) sim.promise(job.item, job.amount)
            repeat(minOf(limit, remaining.getValue(goal))) {
                if (sim.jobs.size >= limit) return sim.jobs.take(limit)
                sim = search.request(goal, sim) ?: return sim.jobs.take(limit)
            }
            return sim.jobs.sortedBy { it.kind * 1000 + it.cost }.take(limit)
        }
        val ranked = remaining.keys.mapNotNull { goal ->
            val batch = propose(goal, capacity)
            val first = batch.firstOrNull() ?: return@mapNotNull null
            val score = (priority[goal] ?: 0) * 100000 - (if (first.item === goal) first.kind else 4) * 10000 -
                batch.sumOf { it.cost }.coerceAtMost(9999)
            goal to score
        }.sortedByDescending { it.second }
        return buildList {
            for ((goal, _) in ranked) {
                if (size == capacity) break
                if (!eligible(goal)) continue
                for (work in propose(goal, capacity - size)) {
                    stock.book(work)
                    chosen.add(goal)
                    add(work)
                }
            }
            if (size == capacity || missingTools.isEmpty() || active.any { it.support != null } ||
                inventory.count { it.isEmpty } < 3) return@buildList

            // 先确认工具能推进目标，再筹备材料。预演中的来源不会交给执行器。
            val simulated = byItem.toMutableMap()
            for (item in missingTools.keys) simulated.putIfAbsent(item, listOf(Supply(item, item, 1000)))
            for (goal in remaining.keys.sortedByDescending { priority[it] ?: 0 }) {
                if (!eligible(goal) || goal in chosen) continue
                val trial = Search(recipes, goal, simulated).request(goal, stock.fork().apply { future.clear() }) ?: continue
                val pick = trial.jobs.firstNotNullOfOrNull { step ->
                    if (step.supply?.key === step.item) missingTools[step.item] else null
                } ?: continue
                if (pick in held || pick in chosen || goal === pick) continue
                // 背包或附近已有石料时直接做石镐。否则先做木镐，再用它挖石头。
                fun prepare(tool: Item): List<Work>? {
                    if (tool in held || tool in chosen) return null
                    val plan = Search(recipes, goal, byItem).request(tool, stock.fork().apply { future.clear() })
                    return plan?.jobs?.takeIf { it.isNotEmpty() }?.map { it.copy(support = tool) }
                }
                val canMineStone = missingTools[Items.COBBLESTONE] == Items.WOODEN_PICKAXE ||
                    missingTools[Items.COBBLED_DEEPSLATE] == Items.WOODEN_PICKAXE
                fun stone() = prepare(Items.STONE_PICKAXE) ?: if (canMineStone) prepare(Items.WOODEN_PICKAXE) else null
                val batch = when (pick) {
                    Items.IRON_PICKAXE, Items.SHEARS -> prepare(pick) ?: when {
                        missingTools[Items.RAW_IRON] == Items.STONE_PICKAXE -> stone()
                        missingTools[Items.COAL] == Items.WOODEN_PICKAXE &&
                            (held[Items.RAW_IRON] ?: 0) > 0 -> prepare(Items.WOODEN_PICKAXE)
                        else -> null
                    }
                    Items.STONE_PICKAXE -> stone()
                    else -> prepare(pick)
                }
                if (batch != null) {
                    addAll(batch.take(capacity - size))
                    break
                }
            }
        }
    }
}
