package com.randomperks.client.render

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** 只规划脚下的一小段。高度由客户端已加载的方块提供，未知地形不可穿过。 */
object NavigatorPath {
    const val LOOK_AHEAD = 24
    private const val MAX_VISITS = 320
    data class Step(val x: Int, val y: Double, val z: Int)
    private class Node(val at: Step, val cost: Double, val priority: Double, val parent: Node?)

    fun plan(start: Step, targetX: Int, targetZ: Int, floor: (Int, Int, Double) -> Double?): List<Step> {
        fun distance(p: Step): Double {
            val x = abs(p.x - targetX)
            val z = abs(p.z - targetZ)
            return max(x, z) + 0.41421356 * min(x, z)
        }
        val open = PriorityQueue<Node>(compareBy<Node> { it.priority }.thenByDescending { it.cost })
        var best = Node(start, 0.0, distance(start), null)
        open.add(best)
        val costs = hashMapOf(start to 0.0)
        val visited = hashSetOf<Step>()
        while (open.isNotEmpty() && visited.size < MAX_VISITS) {
            val current = open.remove()
            val p = current.at
            if (!visited.add(p)) continue
            if (distance(p) < distance(best.at)) best = current
            if (distance(p) == 0.0 || hypot((p.x - start.x).toDouble(), (p.z - start.z).toDouble()) >= LOOK_AHEAD) break

            fun neighbor(dx: Int, dz: Int): Step? {
                val y = floor(p.x + dx, p.z + dz, p.y) ?: return null
                if (y - p.y !in -2.0..1.125) return null
                return Step(p.x + dx, y, p.z + dz)
            }
            for (dx in -1..1) for (dz in -1..1) {
                if (dx == 0 && dz == 0) continue
                val next = neighbor(dx, dz) ?: continue
                if (next in visited) continue
                val diagonal = dx != 0 && dz != 0
                if (diagonal) {
                    // 不能沿对角穿过两堵墙，也不能切过悬崖缺口。
                    val a = neighbor(dx, 0) ?: continue
                    val b = neighbor(0, dz) ?: continue
                    if (max(a.y, b.y) > max(p.y, next.y) + 0.5) continue
                }
                val cost = current.cost + (if (diagonal) 1.41421356 else 1.0) + abs(next.y - p.y) * 0.45
                if (cost >= (costs[next] ?: Double.POSITIVE_INFINITY)) continue
                costs[next] = cost
                open.add(Node(next, cost, cost + distance(next) * 1.15, current))
            }
        }
        return generateSequence(best) { it.parent }.map { it.at }.toList().asReversed()
    }
}
