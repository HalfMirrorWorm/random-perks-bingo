package com.randomperks.game.cursor

import com.randomperks.state.PlayerPerkState
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import java.util.UUID

internal class CursorSettings(private val state: PlayerPerkState, private val card: UUID) {
    private val memory get() = state.memory
    var mode = CursorMode.entries.firstOrNull { it.name == memory["cursor_mode"] } ?: CursorMode.AUTO
        private set
    private fun lookup(value: String?): Item? = value?.let { Identifier.tryParse(it) }
        ?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }
    val locked = memory["cursor_locks"].orEmpty().split(',').mapNotNull(::lookup).toMutableSet()
    var focus = lookup(memory["cursor_target_$card"])
        private set

    fun finishFocus() {
        focus = null
        memory.remove("cursor_target_$card")
    }

    fun change(player: ServerPlayer, board: CursorBoard, packet: CursorOrder): Boolean {
        if (packet.card != card) return false
        when (packet.action) {
            CursorOrder.MODE -> {
                mode = CursorMode.entries.getOrNull(packet.value) ?: return false
                memory["cursor_mode"] = mode.name
                if (mode != CursorMode.PAUSE) finishFocus()
            }
            CursorOrder.FOCUS -> {
                val id = board.cells.getOrNull(packet.value)?.takeIf { it > 0 } ?: return false
                val item = Item.byId(id)
                if (item !in board.goals) return false
                focus = item
                mode = CursorMode.AUTO
                memory["cursor_mode"] = mode.name
                memory["cursor_target_$card"] = BuiltInRegistries.ITEM.getKey(item).toString()
            }
            CursorOrder.LOCK -> {
                val item = locked.firstOrNull { Item.getId(it) == packet.value }
                    ?: player.inventory.nonEquipmentItems.firstOrNull { !it.isEmpty && Item.getId(it.item) == packet.value }?.item
                    ?: return false
                if (!locked.remove(item)) {
                    if (locked.size >= CursorPanel.MAX_LOCKS) return false
                    locked.add(item)
                }
                memory["cursor_locks"] = locked.joinToString(",") { BuiltInRegistries.ITEM.getKey(it).toString() }
            }
            CursorOrder.RECALL -> Unit
            else -> return false
        }
        return true
    }

    private fun stat(i: Int) = memory["cursor_stat_$i"]?.toIntOrNull() ?: 0
    private fun add(i: Int) { memory["cursor_stat_$i"] = (stat(i) + 1).toString() }
    fun delivered() = add(4)
    fun record(task: CursorTask) = add(when (task) {
        CursorTask.FIGHT, CursorTask.HUNT -> 0
        CursorTask.MINE, CursorTask.GATHER, CursorTask.USE -> 1
        CursorTask.PICKUP -> 2
        CursorTask.SMELT, CursorTask.MAKE, CursorTask.RECYCLE -> 3
    })

    fun panel(board: CursorBoard, recalled: Boolean, targets: List<Int>) = CursorPanel(card, board.cells,
        board.cells.map { if (it > 0) board.priority[Item.byId(it)] ?: 0 else 0 },
        locked.map { Item.getId(it) }, mode, Item.getId(focus ?: Items.AIR), List(5, ::stat), recalled, targets)
}
