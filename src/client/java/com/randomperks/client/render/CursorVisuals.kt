package com.randomperks.client.render

import com.randomperks.game.cursor.CursorFlight
import com.randomperks.game.cursor.CursorTask
import kotlin.math.abs
import kotlin.math.hypot

/** 尺寸、避让距离都以视口高度为单位，不受 GUI 缩放影响。 */
object CursorVisuals {
    const val HEIGHT = 20f
    const val DOCK_DEPTH = 0.38
    const val DOCK_X = 0.84
    val colors = intArrayOf(0x4EDFFF, 0xFF729F, 0xFFD04F, 0x57EA9C, 0xB397FF)

    enum class Panel { NONE, RECIPE, PROCESS, FURNACE }
    fun making(flight: CursorFlight?) = flight?.task == CursorTask.MAKE ||
        flight?.task == CursorTask.SMELT || flight?.task == CursorTask.RECYCLE

    fun panel(flight: CursorFlight?, own: Boolean): Panel {
        if (!own || flight == null || flight.returning) return Panel.NONE
        return when (flight.task) {
            CursorTask.SMELT -> Panel.FURNACE
            CursorTask.MAKE -> if (flight.grid.count { it > 0 } > 1) Panel.RECIPE else Panel.PROCESS
            CursorTask.RECYCLE -> Panel.PROCESS
            else -> Panel.NONE
        }
    }

    /** 不依赖总加工时长，长时间烧炼也会在开头几刻显示原料。 */
    fun ingredientEntry(elapsed: Double, slot: Int) = ease((elapsed - 0.25 * slot) / 2.5).toFloat()

    fun delivery(u: Double): Float {
        val pulse = 1.0 - abs(u - 0.64) / 0.27
        return ease(pulse).toFloat()
    }

    /** 同一视线方向的工作点向各自的扇区让开；到两个指针高度之外恢复原位。 */
    fun separation(distance: Double) = 0.068 * (1 - ease((distance - 0.018) / 0.13))

    const val CARGO_X = 19f
    const val TOOL_X = 16f

    /** 长任务先展示完整工序，再用八刻收起原料。短合成保持原样。 */
    fun detail(elapsed: Double, duration: Int): Float =
        if (duration < 60) 1f else (1.0 - ease((elapsed - 20) / 8)).toFloat()

    fun outputX(panel: Panel, detail: Float): Float =
        CARGO_X + ((if (panel == Panel.RECIPE) 46f else 38f) - CARGO_X) * detail

    /** 原料先淡出，防止移动中的成品与原料重叠。 */
    fun inputScale(detail: Float) = ease((detail - 0.60) / 0.40).toFloat()

    /** 位置和边界统一按半个视口高度计。只调整可见度，不改变交互位置。 */
    class Bounds(
        val index: Int, val left: Double, val right: Double, val bottom: Double, val top: Double,
        val rank: Int, val opacity: Double
    ) {
        fun cover(others: List<Bounds>): Double {
            var factor = 1.0
            for (other in others) {
                if (other.rank < rank || other.rank == rank && other.index >= index) continue
                val gapX = maxOf(other.left - right, left - other.right)
                val gapY = maxOf(other.bottom - top, bottom - other.top)
                val gap = maxOf(gapX, gapY)
                if (gap >= 0.034) continue
                val weight = (1.0 - ease((gap + 0.025) / 0.059)) * other.opacity
                // 两只都已到达目标时仍要看见各自的动作，经过的指针才完全让开。
                val floor = if (rank >= 3 && rank == other.rank) 0.68 else 0.0
                factor = minOf(factor, 1.0 - weight * (1.0 - floor))
            }
            return factor
        }
    }

    fun bounds(index: Int, x: Double, y: Double, height: Double, opacity: Double, panel: Panel,
               detail: Float, flight: CursorFlight?, arrived: Boolean, delivering: Boolean): Bounds {
        val carrying = flight?.returning == true && flight.icon > 0
        val rank = when {
            panel != Panel.NONE -> 5
            delivering -> 4
            flight == null -> 0
            flight.returning -> if (carrying) 2 else 0
            arrived -> 3
            else -> 1
        }
        val unit = 2 * height / HEIGHT
        val extent = when {
            panel != Panel.NONE -> outputX(panel, detail) + 9f
            carrying -> CARGO_X + 8f
            flight != null && flight.icon > 0 -> TOOL_X + 7f
            else -> 8f
        } * unit
        val edge = 8 * unit
        val half = (if (panel == Panel.RECIPE) 8 + 4 * detail else 8f) * unit
        return Bounds(index, x - if (side(index) > 0) edge else extent,
            x + if (side(index) > 0) extent else edge, y - maxOf(14 * unit, half + 4 * unit),
            y + maxOf(10 * unit, half), rank, opacity)
    }

    fun side(index: Int) = if (index % 2 == 0) 1 else -1
    fun row(index: Int) = (2 - index) * 0.145
    fun ease(t: Double): Double {
        val u = t.coerceIn(0.0, 1.0)
        return u * u * (3.0 - 2.0 * u)
    }

    /** 外围仍保留距离感。靠近相机时限高，远处保持可辨认的轮廓。 */
    fun height(depth: Double, own: Boolean, patrol: Boolean, docked: Boolean): Double {
        if (docked) return 0.048
        val base = 0.019 + 0.026 / (1.0 + depth * 0.14)
        return base * (if (own) 1.0 else 0.72) * (if (patrol) 0.78 else 1.0)
    }

    /** 模型向镜头移动时，沿原投影射线缩小位移和尺寸，避免边缘格子里的物品向外偏移。 */
    fun depthRatio(unit: Double, lift: Double) = 1.0 - unit * lift

    fun align(offset: Double, axisOverDepth: Double, lift: Double, ratio: Double) =
        offset * ratio - axisOverDepth * lift

    /** 传入镜头局部坐标（朝前为负 Z）。在准星周围和镜头近裁面前连续淡出。 */
    fun visibility(x: Double, y: Double, depth: Double, fx: Double, fy: Double, firstPerson: Boolean): Double {
        if (depth <= 0.12 || depth >= 64.0) return 0.0
        if (abs(x * fx) > 1.25 * depth || abs(y * fy) > 1.25 * depth) return 0.0
        val center = if (firstPerson) ease((hypot(x, y) * fy / depth - 0.095) / 0.135) else 1.0
        return center * ease((depth - 0.12) / 0.24) * ease((64.0 - depth) / 10.0)
    }
}
