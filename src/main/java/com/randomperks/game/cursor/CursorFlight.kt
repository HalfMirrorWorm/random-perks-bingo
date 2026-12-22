package com.randomperks.game.cursor

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.world.phys.Vec3

/** 固定五个外观槽。只有任务变更才同步，不发送背包、棋盘或每帧坐标。 */
data class CursorFlight(
    val destination: Vec3,
    val entity: Int,
    val icon: Int,
    val start: Long,
    val travel: Int,
    val returning: Boolean,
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
            }
        }, { buf ->
            List(COUNT) {
                if (!buf.readBoolean()) null else CursorFlight(
                    Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readVarInt(), buf.readVarInt(), buf.readLong(),
                    buf.readVarInt().coerceIn(1, 60), buf.readBoolean()
                )
            }
        })
    }
}
