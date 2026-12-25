package com.randomperks.game.cursor

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.world.phys.Vec3

enum class CursorTask { MINE, FIGHT, MAKE, SMELT, GATHER, PICKUP, HUNT, USE, RECYCLE }

/** 固定五个外观槽。null 表示按 CursorPatrol 路线巡查，只有改派任务时才同步。 */
data class CursorFlight(
    val destination: Vec3,
    val entity: Int,
    val icon: Int,
    val start: Long,
    val travel: Int,
    val returning: Boolean,
    val task: CursorTask = CursorTask.GATHER,
    val product: Int = 0,
    val duration: Int = 0,
    val grid: List<Int> = emptyList(),
) {
    companion object {
        const val COUNT = 5
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, List<CursorFlight?>> = StreamCodec.of({ buf, flights ->
            require(flights.size == COUNT)
            for (flight in flights) {
                buf.writeBoolean(flight != null)
                if (flight == null) continue
                buf.writeDouble(flight.destination.x)
                buf.writeDouble(flight.destination.y)
                buf.writeDouble(flight.destination.z)
                buf.writeVarInt(flight.entity)
                buf.writeVarInt(flight.icon)
                buf.writeLong(flight.start)
                buf.writeVarInt(flight.travel)
                buf.writeBoolean(flight.returning)
                buf.writeVarInt(flight.task.ordinal)
                buf.writeVarInt(flight.product)
                buf.writeVarInt(flight.duration)
                require(flight.grid.size <= 9)
                buf.writeVarInt(flight.grid.size)
                flight.grid.forEach { buf.writeVarInt(it) }
            }
        }, { buf ->
            List(COUNT) {
                if (!buf.readBoolean()) null else CursorFlight(
                    Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readVarInt(), buf.readVarInt(), buf.readLong(),
                    buf.readVarInt().coerceIn(1, 60), buf.readBoolean(),
                    CursorTask.entries[buf.readVarInt()], buf.readVarInt(), buf.readVarInt(),
                    List(buf.readVarInt().also { require(it in 0..9) }) { buf.readVarInt() }
                )
            }
        })
    }
}
