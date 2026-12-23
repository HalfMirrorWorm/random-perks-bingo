package com.randomperks.game

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.max

/** 两个连续方块共用的 1×2 门面。up 在墙上朝上，在水平面沿玩家放置时的朝向。 */
data class PortalFace(val base: BlockPos, val normal: Direction, val up: Direction, val orange: Boolean) {
    init { require(normal.axis != up.axis) }
    private fun axis(dir: Direction) = Vec3(dir.stepX.toDouble(), dir.stepY.toDouble(), dir.stepZ.toDouble())
    val out = axis(normal)
    val vertical = axis(up)
    val across = vertical.cross(out)
    val center = Vec3.atCenterOf(base).add(vertical.scale(0.5)).add(out.scale(0.5))
    val top = base.relative(up)
    val bounds = AABB(base.relative(normal)).minmax(AABB(top.relative(normal))).inflate(0.15)
    fun overlaps(other: PortalFace) = normal == other.normal &&
        (base == other.base || top == other.base || base == other.top || top == other.top)

    /** 在门的局部坐标系内绕竖轴转半圈，保留切向速度和速度模长。 */
    fun turn(vector: Vec3, exit: PortalFace): Vec3 =
        exit.across.scale(-vector.dot(across)).add(exit.vertical.scale(vector.dot(vertical)))
            .add(exit.out.scale(-vector.dot(out)))

    fun contains(point: Vec3): Boolean {
        val d = point.subtract(center)
        return abs(d.dot(across)) <= 0.5 && abs(d.dot(vertical)) <= 1.0
    }

    fun distance(point: Vec3) = point.subtract(center).dot(out)

    private fun extent(dir: Vec3, width: Double, height: Double) =
        (if (dir.y == 0.0) width else height) / 2

    fun touching(point: Vec3, width: Double, height: Double): Boolean {
        val gap = distance(point)
        return gap >= 0 && gap <= extent(out, width, height) + 0.105 && contains(point)
    }

    /** 按出口朝向给碰撞箱留出净空，脚底坐标不能直接当成中心。 */
    fun landing(point: Vec3, exit: PortalFace, width: Double, height: Double): Vec3 {
        val local = point.subtract(center)
        val x = max(0.0, 0.5 - extent(exit.across, width, height))
        val y = max(0.0, 1.0 - extent(exit.vertical, width, height))
        return exit.center.add(exit.across.scale((-local.dot(across)).coerceIn(-x, x)))
            .add(exit.vertical.scale(local.dot(vertical).coerceIn(-y, y)))
            .add(exit.out.scale(extent(exit.out, width, height) + 0.12))
            .add(0.0, -height / 2, 0.0)
    }
}
