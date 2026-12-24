package com.randomperks.game.cursor

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import java.util.UUID

enum class CursorTask { MINE, FIGHT, MAKE, SMELT, GATHER, PICKUP, HUNT, USE, RECYCLE }
enum class CursorMode { AUTO, GATHER, COMBAT, PAUSE }

/** 只向持有者同步可见棋盘、锁定项和本局成果，不广播背包或隐藏格。 */
data class CursorPanel(
    val card: UUID, val cells: List<Int>, val priority: List<Int>, val locked: List<Int>,
    val mode: CursorMode, val focus: Int, val stats: List<Int>, val recalled: Boolean, val targets: List<Int>,
) {
    companion object {
        const val MAX_LOCKS = 64
        val CODEC = StreamCodec.of<RegistryFriendlyByteBuf, CursorPanel>({ buf, data ->
            buf.writeUUID(data.card)
            require(data.cells.size == 25 && data.priority.size == 25 && data.stats.size == 5 && data.locked.size <= MAX_LOCKS)
            data.cells.forEach { buf.writeVarInt(it) }
            data.priority.forEach { buf.writeVarInt(it) }
            buf.writeVarInt(data.locked.size)
            data.locked.forEach { buf.writeVarInt(it) }
            buf.writeVarInt(data.mode.ordinal)
            buf.writeVarInt(data.focus)
            data.stats.forEach { buf.writeVarInt(it) }
            buf.writeBoolean(data.recalled)
            require(data.targets.size == CursorFlight.COUNT)
            data.targets.forEach { buf.writeVarInt(it) }
        }, { buf ->
            CursorPanel(buf.readUUID(), List(25) { buf.readVarInt() }, List(25) { buf.readVarInt() },
                List(buf.readVarInt().also { require(it in 0..MAX_LOCKS) }) { buf.readVarInt() },
                CursorMode.entries[buf.readVarInt()], buf.readVarInt(), List(5) { buf.readVarInt() }, buf.readBoolean(),
                List(CursorFlight.COUNT) { buf.readVarInt() })
        })
    }
}

data class CursorOrder(val card: UUID, val action: Int, val value: Int) : CustomPacketPayload {
    companion object {
        const val MODE = 0
        const val FOCUS = 1
        const val LOCK = 2
        const val RECALL = 3
        val ID = CustomPacketPayload.Type<CursorOrder>(Identifier.fromNamespaceAndPath("random-perks-bingo", "cursor_order"))
        val CODEC = StreamCodec.of<RegistryFriendlyByteBuf, CursorOrder>({ buf, order ->
            buf.writeUUID(order.card)
            buf.writeVarInt(order.action)
            buf.writeVarInt(order.value)
        }, { buf -> CursorOrder(buf.readUUID(), buf.readVarInt(), buf.readVarInt()) })
    }
    override fun type() = ID
}
