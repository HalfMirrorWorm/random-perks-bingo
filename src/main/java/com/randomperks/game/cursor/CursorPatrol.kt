package com.randomperks.game.cursor

import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 没有指定目的地时，服务端和客户端按同一时钟计算五条巡查路线，不用逐帧发包。 */
object CursorPatrol {
    fun offset(index: Int, time: Double): Vec3 {
        val phase = index * 2 * PI / CursorFlight.COUNT
        val angle = time * 0.030 + phase
        val sweep = 0.5 - 0.5 * cos(time * 0.063 + 2 * phase)
        val radius = when (index) {
            1 -> 3.0 + 4.0 * sweep // 护卫贴近玩家
            4 -> 4.0 + 9.0 * sweep // 运输沿地面寻找掉落物
            else -> 5.0 + 13.0 * sweep
        }
        val height = when (index) {
            0 -> 1.8 - 13 * sweep // 采矿向下勘探
            2 -> 2.0 + 5 * sweep
            3 -> 1.0 + 2 * sweep
            4 -> 0.6
            else -> 1.3
        }
        return Vec3(radius * cos(angle), height + 0.32 * sin(2 * angle), radius * sin(angle))
    }
}
