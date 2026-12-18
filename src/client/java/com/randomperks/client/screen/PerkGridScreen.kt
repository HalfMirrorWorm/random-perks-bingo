package com.randomperks.client.screen

import com.randomperks.network.PerkOptionData
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence

/** 共享网格只负责展示和选中，具体操作由各选择器按原始词条 ID 提交。 */
abstract class PerkGridScreen(
    titleKey: String,
    private val hintKey: String,
    private val options: List<PerkOptionData>,
    private val onPick: (String) -> Unit,
) : Screen(Component.translatable(titleKey)) {
    private data class CardText(
        val name: String,
        val lines: List<String>,
        val tooltip: List<FormattedCharSequence>,
    )

    private lateinit var layout: PerkGridLayout
    private lateinit var hint: List<FormattedCharSequence>
    private lateinit var cards: List<CardText>

    override fun init() {
        val anchor = if (::layout.isInitialized) layout.firstVisibleIndex else 0
        hint = font.split(Component.translatable(hintKey, listKey()), (width - 32).coerceAtLeast(1))
        layout = PerkGridLayout(width, height, options.size, hint.size, anchor)
        cards = options.map { option ->
            val key = "random-perks-bingo.perk.${option.id}"
            val name = Component.translatable("$key.name").string
            val description = perkDescription(option.id)
            val limit = layout.textWidth
            val label = if (font.width(name) > limit) font.splitter.ellipsize(name, limit) else name
            val full = font.splitIgnoringLanguage(description, limit).map { it.string }
            val lines = font.splitter.visibleLines(full, limit, layout.maxLines)
            val tooltip = if (label != name || lines.size < full.size) {
                font.perkTooltip(name, description.string, width)
            } else {
                emptyList()
            }
            CardText(label, lines, tooltip)
        }
    }

    override fun extractRenderState(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        context.fill(0, 0, width, height, 0x90000000.toInt())
        context.centeredText(font, title, width / 2, 16, ScreenStyle.TEXT_NAME)
        hint.forEachIndexed { index, line ->
            val y = PerkGridLayout.HINT_Y + index * PerkGridLayout.LINE_HEIGHT
            context.centeredText(font, line, width / 2, y, ScreenStyle.TEXT_DIM)
        }

        val hovered = layout.cardAt(mouseX.toDouble(), mouseY.toDouble())
        context.enableScissor(layout.left, layout.top, layout.right, layout.bottom)
        for (index in layout.firstVisibleIndex until options.size) {
            if (layout.cardY(index) >= layout.bottom) break
            drawCard(context, index, index == hovered)
        }
        context.disableScissor()

        if (layout.maxScroll > 0) {
            val x = layout.barX
            val y = layout.thumbTop
            val color = if (layout.dragging) ScreenStyle.BORDER_HOVER else 0xA0FFFFFF.toInt()
            context.fill(x, layout.top, x + 2, layout.bottom, ScreenStyle.DIVIDER)
            context.fill(x - 1, y, x + 3, y + layout.thumbHeight, color)
        }
        if (hovered >= 0 && cards[hovered].tooltip.isNotEmpty()) {
            context.setTooltipForNextFrame(font, cards[hovered].tooltip, mouseX, mouseY)
        }
        super.extractRenderState(context, mouseX, mouseY, delta)
    }

    private fun drawCard(context: GuiGraphicsExtractor, index: Int, hovered: Boolean) {
        val option = options[index]
        val text = cards[index]
        val x = layout.cardX(index)
        val y = layout.cardY(index)
        val right = x + layout.cardWidth
        val bottom = y + layout.cardHeight
        val border = if (hovered) ScreenStyle.BORDER_HOVER else ScreenStyle.rarityDisplayColor(option.rarityOrdinal)
        context.fill(x, y, right, bottom, if (hovered) ScreenStyle.CARD_BG_HOVER else ScreenStyle.CARD_BG)
        context.fill(x, y, right, y + 2, border)
        context.fill(x, bottom - 2, right, bottom, border)
        context.fill(x, y, x + 2, bottom, border)
        context.fill(right - 2, y, right, bottom, border)

        val centerX = x + layout.cardWidth / 2
        context.item(option.icon, centerX - 8, y + 7)
        context.centeredText(font, text.name, centerX, y + 27, ScreenStyle.TEXT_NAME)
        var lineY = y + PerkGridLayout.DESCRIPTION_Y
        for (line in text.lines) {
            context.centeredText(font, line, centerX, lineY, ScreenStyle.TEXT_DESC)
            lineY += PerkGridLayout.LINE_HEIGHT
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 1) {
            if (layout.beginDrag(event.x(), event.y())) return true
            val index = layout.cardAt(event.x(), event.y())
            if (index in options.indices) {
                onPick(options[index].id)
                onClose()
                return true
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (!layout.dragging) return super.mouseDragged(event, dragX, dragY)
        layout.dragTo(event.y())
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (!layout.dragging) return super.mouseReleased(event)
        layout.endDrag()
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        return layout.scroll(verticalAmount) || super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun isPauseScreen(): Boolean = false
}
