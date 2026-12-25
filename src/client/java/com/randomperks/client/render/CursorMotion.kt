package com.randomperks.client.render

import com.randomperks.game.cursor.CursorFlight
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 每只指针只保存客户端最近的轨迹，按游戏刻而不是帧数插值。 */
class CursorMotion {
    private class Sample(val time: Double, val point: Vec3)
    private val samples = ArrayDeque<Sample>(16)
    private var last: Sample? = null
    private var lastOwner = Vec3.ZERO
    private var previous: CursorFlight? = null
    private var origin: Vec3? = null
    private var began = 0.0
    private var firstPerson = false

    var travelProgress = 0.0
        private set

    @JvmOverloads
    fun step(time: Double, flight: CursorFlight?, center: Vec3, patrol: Vec3, home: Vec3, target: Vec3,
             attackOffset: Vec3, angle: Double, first: Boolean, camera: Vec3, forward: Vec3, bend: Vec3 = Vec3.ZERO): Vec3 {
        val prior = last
        val reset = prior == null || time - prior.time !in 0.0..3.0 || first != firstPerson ||
            center.distanceToSqr(lastOwner) > 16.0 * 16.0
        if (reset) samples.clear()
        // 同一次飞行的目标可随实体或镜头移动，坐标变化不能重置起飞时刻。
        val old = previous
        val changed = old?.start != flight?.start || old?.entity != flight?.entity ||
            old?.task != flight?.task || old?.returning != flight?.returning || old?.product != flight?.product
        if (reset || changed) {
            // 改派时截取真实起点。连续攻击包沿用原目标，不重播巡查到敌人的飞行。
            val ongoing = flight != null && flight.entity != 0 && flight.entity == old?.entity &&
                flight.travel == 1 && !flight.returning
            origin = if (reset || ongoing) null else prior.point
            began = if (origin == null) flight?.start?.toDouble() ?: time else time
            previous = flight
        }
        val from = origin
        val point = if (flight == null) {
            travelProgress = 0.0
            if (from == null) patrol else from.lerp(patrol, CursorVisuals.ease((time - began) / 2.0))
        } else {
            val carrying = flight.returning && flight.icon > 0
            val making = CursorVisuals.making(flight)
            val arrival = flight.start + flight.travel
            val u = ((time - began) / (arrival - began).coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
            travelProgress = u
            val start = from ?: if (flight.returning) target else patrol
            val finish = if (!flight.returning) target else if (carrying) home else patrol
            val f = CursorVisuals.ease(if (carrying) u / 0.62 else u)
            val t = if (first && (making || carrying)) {
                // 以屏幕中的距离缓动，消除世界远点飞往近镜头时最后一帧的骤然加速。
                perspective(f, start.subtract(camera).dot(forward), finish.subtract(camera).dot(forward))
            } else f
            val arc = if (first && (making || carrying)) 0.0 else 4.0 * t * (1.0 - t)
            val reach = if (attackOffset != Vec3.ZERO && !flight.returning) {
                val phase = ((time - arrival) / flight.duration.coerceAtLeast(1)).coerceIn(0.0, 1.0)
                sin(PI * phase * phase) * 0.81
            } else 0.0
            // 按屏幕进度计算返程弧线。偏移随深度缩放，抵达时回到原来的停靠点。
            val base = start.lerp(finish, t)
            val route = if (first && carrying && !making && f > 0.0 && f < 1.0)
                base.add(bend.scale(4 * f * (1 - f) * base.subtract(camera).dot(forward).coerceAtLeast(0.0)))
            else base
            val at = route.subtract(attackOffset.scale(reach))
                .add(arc * cos(angle) * 0.6, arc * 0.8, arc * sin(angle) * 0.6)
            if (carrying && u > 0.72) {
                val leave = CursorVisuals.ease((u - 0.72) / 0.28)
                val exit = if (first) perspective(leave, home.subtract(camera).dot(forward),
                    patrol.subtract(camera).dot(forward)) else leave
                home.lerp(patrol, exit)
            } else at
        }
        if (!reset && time > prior.time) {
            if (point.distanceToSqr(prior.point) > 12.0 * 12.0) samples.clear()
            else if (samples.isEmpty() || prior.time - samples.last().time >= 0.125)
                samples.addLast(prior)
        }
        while (samples.isNotEmpty() && time - samples.first().time > 2.0) samples.removeFirst()
        last = Sample(time, point)
        lastOwner = center
        firstPerson = first
        return point
    }

    /** 在相邻的两次实际采样间插值，帧率变化不会改变尾迹的持续时间。 */
    fun past(age: Double): Vec3? {
        var newer = last ?: return null
        val t = newer.time - age
        for (i in samples.indices.reversed()) {
            val older = samples[i]
            if (older.time <= t) return older.point.lerp(newer.point, (t - older.time) / (newer.time - older.time))
            newer = older
        }
        return null
    }

    companion object {
        fun perspective(f: Double, z0: Double, z1: Double): Double {
            if (z0 < 0.12 || z1 < 0.12) return f
            return f * z0 / ((1.0 - f) * z1 + f * z0)
        }
    }
}
