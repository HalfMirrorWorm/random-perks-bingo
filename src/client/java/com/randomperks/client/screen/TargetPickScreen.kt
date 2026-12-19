package com.randomperks.client.screen

import net.minecraft.client.input.MouseButtonEvent
import com.randomperks.network.PlayerTargetEntry
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.util.UUID

/**
 * 通用的**玩家目标选择器**: 列出一批玩家, 点一名就回调 onPick。
 *
 * 目前用于「顺手牵羊」(选偷谁) 与「引雷术」(选劈谁)。全程无需按键 ——
 * 由服务端在获得词条时主动下发候选列表并弹出。
 */
class TargetPickScreen(
    titleKey: String,
    private val hintKey: String,
    private val targets: List<PlayerTargetEntry>,
    /**
     * 选中后是否自动关闭。
     *
     * "易位"要连选两次, 第二次弹窗必须由调用方在 onPick 里直接 setScreen 换过去 ——
     * 所以那边设成 false, 否则这里的 onClose() 会把刚换上去的屏幕一起清掉。
     */
    private val closeOnPick: Boolean = true,
    private val onPick: (UUID) -> Unit,
) : Screen(Component.translatable(titleKey)) {

    private companion object {
        const val DIM_BACKGROUND = 0x90000000.toInt()
        const val ROW_H = 18
        const val ROW_BG = 0xC0202020.toInt()
        const val ROW_BG_HOVER = 0xE0454545.toInt()
        const val ROW_WIDTH = 180
        const val MAX_ROWS = 10
    }

    private var listLeft = 0
    private var listTop = 0
    private var scroll = 0
    private var grab: Int? = null
    private val barX get() = listLeft + ROW_WIDTH + 4
    private val track get() = visibleRows * ROW_H - 2
    private val thumb get() = (track * visibleRows / targets.size.coerceAtLeast(1)).coerceAtLeast(12)
    private val maxOffset get() = targets.size - visibleRows
    private val thumbY get() = listTop + scroll * (track - thumb) / maxOffset.coerceAtLeast(1)

    /** 一次可见的行数 (候选比屏幕还多时可以滚轮翻) */
    private val visibleRows: Int get() = minOf(MAX_ROWS, targets.size)

    override fun init() {
        listLeft = (width - ROW_WIDTH) / 2
        listTop = (height - visibleRows * ROW_H) / 2 + 6
    }

    override fun extractRenderState(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        context.fill(0, 0, width, height, DIM_BACKGROUND)

        context.centeredText(font, title, width / 2, listTop - 30, ScreenStyle.TEXT_NAME)
        context.centeredText(
            font,
            Component.translatable(hintKey),
            width / 2, listTop - 17, ScreenStyle.TEXT_DIM,
        )

        for (row in 0 until visibleRows) {
            val index = scroll + row
            if (index >= targets.size) break
            val y = listTop + row * ROW_H

            val isHovered = mouseX in listLeft until (listLeft + ROW_WIDTH) && mouseY in y until (y + ROW_H - 2)

            context.fill(
                listLeft, y, listLeft + ROW_WIDTH, y + ROW_H - 2,
                if (isHovered) ROW_BG_HOVER else ROW_BG,
            )
            PlayerHeadRenderer.draw(context, targets[index].uuid, listLeft + 5, y + 5)
            context.text(
                font,
                targets[index].name,
                listLeft + 17, y + 4,
                TeamColorUtil.forPlayer(targets[index].uuid),
            )
        }

        if (maxOffset > 0) {
            context.fill(barX, listTop, barX + 3, listTop + track, ScreenStyle.DIVIDER)
            context.fill(barX - 1, thumbY, barX + 4, thumbY + thumb, ScreenStyle.TEXT_NAME)
        }
        context.centeredText(font, Component.literal("${scroll + 1}–${scroll + visibleRows} / ${targets.size}"),
            width / 2, listTop + track + 6, ScreenStyle.TEXT_DESC)
        super.extractRenderState(context, mouseX, mouseY, delta)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mouseX = event.x()
        val mouseY = event.y()
        val button = event.button()
        if (button == 1 && maxOffset > 0 && mouseX >= barX - 3 && mouseX < barX + 7 &&
            mouseY >= listTop && mouseY < listTop + track) {
            grab = if (mouseY >= thumbY && mouseY < thumbY + thumb) mouseY.toInt() - thumbY else thumb / 2
            dragTo(mouseY)
            return true
        }
        val row = if (mouseX >= listLeft && mouseX < listLeft + ROW_WIDTH) {
            slotAt(0.0, mouseY, 0, listTop, 1, ROW_H, visibleRows, 2)
        } else -1
        if (button == 1 && row >= 0) {
            onPick(targets[scroll + row].uuid)
            if (closeOnPick) onClose()
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    private fun dragTo(y: Double) {
        val offset = (y - listTop - (grab ?: return)) / (track - thumb).coerceAtLeast(1)
        scroll = kotlin.math.round(offset.coerceIn(0.0, 1.0) * maxOffset).toInt()
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (grab == null) return super.mouseDragged(event, dragX, dragY)
        dragTo(event.y())
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (grab == null) return super.mouseReleased(event)
        grab = null
        return true
    }

    private val wheel = WheelSteps()

    override fun mouseScrolled(
        mouseX: Double,
        mouseY: Double,
        horizontalAmount: Double,
        verticalAmount: Double,
    ): Boolean {
        val maxScroll = (targets.size - visibleRows).coerceAtLeast(0)
        if (maxScroll == 0) return false
        scroll = (scroll - wheel.take(verticalAmount)).coerceIn(0, maxScroll)
        return true
    }

    override fun isPauseScreen(): Boolean = false
}
