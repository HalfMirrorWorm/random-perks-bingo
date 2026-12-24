package com.randomperks.client.screen

import com.randomperks.game.cursor.*
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import kotlin.math.abs

/** 只操作本人的鼠标，实际棋盘、模式、锁定和执行状态由服务端确认。 */
class CursorScreen(private val parent: Screen) : Screen(label("title")) {
    companion object {
        private const val white = 0xFFF4F6FD.toInt()
        private const val dim = 0xFFACB9D0.toInt()
        private const val mint = 0xFF7CE3C3.toInt()
        private val colors = intArrayOf(0x74EAFF, 0xFF94BB, 0xFFE175, 0x84F2B4, 0xC2ABFF)
        private fun label(key: String, vararg args: Any) = Component.translatable("random-perks-bingo.cursor.$key", *args)
    }

    private var locks = false
    private var page = 0
    private val actions = mutableListOf<Pair<IntArray, () -> Unit>>()
    override fun isPauseScreen() = false
    override fun onClose() { minecraft.gui.setScreen(parent) }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != 1) return super.mouseClicked(event, doubleClick)
        val hit = actions.firstOrNull { (r, _) ->
            event.x() >= r[0] && event.x() < r[0] + r[2] && event.y() >= r[1] && event.y() < r[1] + r[3]
        } ?: return super.mouseClicked(event, doubleClick)
        hit.second()
        return true
    }

    override fun extractRenderState(gui: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        actions.clear()
        val p = minecraft.player ?: return
        val panel = CursorService.panel(p)
        val x = width / 2 - 154
        val y = height / 2 - 109
        gui.fill(0, 0, width, height, 0x9A050918.toInt())
        gui.fill(x, y, x + 308, y + 218, 0xFA141C2C.toInt())
        gui.fill(x, y, x + 308, y + 2, mint)
        gui.text(font, title, x + 9, y + 10, white)
        fun hot(l: Int, t: Int, w: Int, h: Int) = mouseX in l until l + w && mouseY in t until t + h
        fun button(l: Int, t: Int, w: Int, text: Component, active: Boolean = false, action: () -> Unit) {
            val color = if (hot(l,t,w,17)) 0xFF405472 else if (active) 0xFF215D55 else 0xFF273449
            gui.fill(l, t, l + w, t + 17, color.toInt())
            gui.centeredText(font, font.fitLabel(text.string, w - 4), l + w / 2, t + 4, if (active) mint else white)
            actions.add(intArrayOf(l,t,w,17) to action)
        }
        button(x + 258, y + 6, 42, label("back")) { onClose() }
        if (panel == null || !ClientPlayNetworking.canSend(CursorOrder.ID)) {
            gui.centeredText(font, label("waiting"), width / 2, height / 2, dim)
            return
        }
        fun order(action: Int, value: Int = 0) {
            ClientPlayNetworking.send(CursorOrder(panel.card, action, value))
        }
        fun name(id: Int) = ItemStack(Item.byId(id)).hoverName
        button(x + 171, y + 6, 83, label(if (locks) "board" else "locks"), locks) { locks = !locks; page = 0 }
        if (locks) {
            val ids = (p.inventory.nonEquipmentItems.filterNot { it.isEmpty }.map { Item.getId(it.item) } + panel.locked).distinct()
            val pages = maxOf(1, (ids.size + 35) / 36)
            page = page.coerceIn(0, pages - 1)
            gui.centeredText(font, label("protect"), width / 2, y + 36, mint)
            for ((i, id) in ids.drop(36 * page).take(36).withIndex()) {
                val l = x + 29 + i % 9 * 28
                val t = y + 58 + i / 9 * 28
                val locked = id in panel.locked
                gui.fill(l, t, l + 26, t + 26, if (locked) 0xFF783F53.toInt() else 0xFF273449.toInt())
                gui.item(ItemStack(Item.byId(id)), l + 5, t + 5)
                if (locked) gui.fill(l, t + 23, l + 26, t + 26, 0xFFFF8296.toInt())
                if (hot(l,t,26,26)) gui.setTooltipForNextFrame(font, label(if (locked) "unlock" else "lock", name(id)), mouseX, mouseY)
                actions.add(intArrayOf(l,t,26,26) to { order(CursorOrder.LOCK, id) })
            }
            button(x + 93, y + 178, 36, Component.literal("<")) { page = maxOf(0, page - 1) }
            gui.centeredText(font, Component.literal((page + 1).toString() + "/" + pages), width / 2, y + 182, dim)
            button(x + 179, y + 178, 36, Component.literal(">")) { page = minOf(pages - 1, page + 1) }
            gui.centeredText(font, label("locknote"), width / 2, y + 201, dim)
            return
        }
        for (mode in CursorMode.entries) {
            button(x + 8 + mode.ordinal * 60, y + 28, 58, label(mode.name.lowercase()), panel.mode == mode) {
                order(CursorOrder.MODE, mode.ordinal)
            }
        }
        button(x + 248, y + 28, 52, label("recall"), panel.recalled) { order(CursorOrder.RECALL) }
        val heading = when {
            panel.recalled -> label("recalled")
            panel.mode == CursorMode.PAUSE -> label("paused")
            panel.focus > 0 -> label("focus", name(panel.focus))
            else -> label("jobs")
        }
        gui.text(font, font.fitLabel(heading.string, 171), x + 9, y + 53, mint)
        gui.text(font, label("choose"), x + 190, y + 53, dim)
        val flights = CursorService.view(p)
        val time = p.level().gameTime
        for (i in 0..4) {
            val t = y + 67 + 22 * i
            val f = flights?.getOrNull(i)
            val color = colors[i] or 0xFF000000.toInt()
            gui.fill(x + 8, t, x + 181, t + 20, 0xFF202C40.toInt())
            gui.fill(x + 8, t, x + 11, t + 20, color)
            val icon = f?.let { if (it.icon > 0) it.icon else it.product } ?: 0
            if (icon > 0) gui.item(ItemStack(Item.byId(icon)), x + 14, t + 2)
            val task = when {
                f == null -> "idle"
                f.returning -> "return"
                f.task == CursorTask.GATHER -> "forage"
                else -> f.task.name.lowercase()
            }
            val target = when {
                f == null -> label("role$i")
                f.returning -> if (icon > 0) name(icon) else Component.empty()
                f.entity != 0 && f.entity != p.id -> p.level().getEntity(f.entity)?.name ?: Component.empty()
                f.product > 0 -> name(f.product)
                else -> Component.empty()
            }
            gui.text(font, font.fitLabel(label(task).string, 54), x + 32, t + 5, color)
            gui.text(font, font.fitLabel(target.string, 89), x + 89, t + 5, white)
            if (f != null && !f.returning) {
                val fraction = ((time - f.start - f.travel).toFloat() / maxOf(1,f.duration)).coerceIn(0f,1f)
                gui.fill(x + 12, t + 18, x + 12 + (168 * fraction).toInt(), t + 20, color)
                val goal = panel.targets[i]
                if (goal > 0 && hot(x + 8, t, 173, 20))
                    gui.setTooltipForNextFrame(font, label("focus", name(goal)), mouseX, mouseY)
            }
        }
        for ((i, id) in panel.cells.withIndex()) {
            val l = x + 190 + i % 5 * 22
            val t = y + 67 + i / 5 * 22
            val color = when {
                id <= 0 -> 0xFF151C27
                id == panel.focus -> 0xFF298776
                panel.priority[i] > 0 -> 0xFF755924
                hot(l,t,20,20) -> 0xFF405472
                else -> 0xFF2B3A50
            }
            gui.fill(l,t,l+20,t+20,color.toInt())
            if (id != 0) gui.item(ItemStack(Item.byId(abs(id))),l+2,t+2)
            if (id < 0) gui.fill(l,t,l+20,t+20,0x99091020.toInt())
            if (id <= 0) continue
            if (hot(l,t,20,20)) gui.setTooltipForNextFrame(font, name(id), mouseX, mouseY)
            actions.add(intArrayOf(l,t,20,20) to { order(CursorOrder.FOCUS,i) })
        }
        gui.fill(x + 8, y + 181, x + 300, y + 182, 0xFF35465D.toInt())
        for ((i, number) in panel.stats.withIndex()) {
            val l = x + 36 + i * 59
            gui.centeredText(font, label("stat$i"), l, y + 187, dim)
            gui.centeredText(font, Component.literal(number.toString()), l, y + 201, if (i == 4) mint else white)
        }
    }
}
