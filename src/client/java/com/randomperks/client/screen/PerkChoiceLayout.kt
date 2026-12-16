package com.randomperks.client.screen

import net.minecraft.client.StringSplitter
import net.minecraft.network.chat.Style
import kotlin.math.ceil

/** 在界面初始化和窗口缩放时按当前字体排版，绘制和点击共用同一组边界。 */
class PerkChoiceLayout(
    width: Int,
    height: Int,
    private val hasRefresh: Boolean,
    val cards: List<Card>,
    private val splitter: StringSplitter,
) {
    data class Card(val name: String, val description: String, val battery: Boolean)

    companion object {
        const val LINE_HEIGHT = 10
        private const val HEADER_SPACE = 36
        private const val BOTTOM_PADDING = 6
        private const val NAME_PADDING = 12
        private const val BASE_HEIGHT = 190
        private const val MAX_HEADER_SHIFT = 28
    }

    private val count = cards.size
    private val availableWidth = (width - 16).coerceAtLeast(1)
    // 长名称可稍微撑宽整组。窗口变窄时先缩间距，再等量缩小卡片。
    private val longestName = cards.maxOfOrNull { ceil(splitter.stringWidth(it.name)).toInt() } ?: 0
    private val preferredWidth = (longestName + NAME_PADDING).coerceIn(130, 150)
    private val gap = if (count <= 1) {
        0
    } else {
        ((availableWidth - count * preferredWidth) / (count - 1)).coerceIn(6, 14)
    }
    val cardWidth = ((availableWidth - gap * (count - 1)) / count.coerceAtLeast(1)).coerceIn(1, preferredWidth)
    private val startX = (width - count * cardWidth - (count - 1) * gap) / 2
    val textWidth = (cardWidth - if (cardWidth < 120) 12 else 20).coerceAtLeast(1)
    val tooltipWidth = (width / 2 - 20).coerceIn(1, 240)

    val refreshWidth = minOf(120, availableWidth)
    val refreshHeight = 20
    val refreshX = (width - refreshWidth) / 2
    private val footerSpace = BOTTOM_PADDING + if (hasRefresh) refreshHeight + 8 else 0
    private val maxHeight = (height - HEADER_SPACE - footerSpace).coerceAtLeast(1)

    private fun descriptionTop(battery: Boolean) = if (battery) 135 else 128

    private val wrapped = cards.map { card ->
        splitter.splitLines(card.description, textWidth, Style.EMPTY).map { it.string }
    }
    private val requiredHeight = cards.indices.maxOfOrNull { i ->
        descriptionTop(cards[i].battery) + wrapped[i].size * LINE_HEIGHT + BOTTOM_PADDING
    } ?: BASE_HEIGHT

    val cardHeight = maxOf(BASE_HEIGHT, requiredHeight).coerceAtMost(maxHeight)
    val cardY = HEADER_SPACE + (maxHeight - cardHeight) / 2
    val refreshY = cardY + cardHeight + 8

    // 高度不足时先收紧图标区，图标本身始终按原尺寸绘制。
    val headerShift = (requiredHeight - cardHeight).coerceIn(0, MAX_HEADER_SHIFT)
    val iconTop = 24 - headerShift * 12 / MAX_HEADER_SHIFT
    val iconSize = 64 - headerShift - iconTop
    fun descriptionY(battery: Boolean) = cardY + descriptionTop(battery) - headerShift

    val names = cards.map { card ->
        val limit = cardWidth - NAME_PADDING
        if (splitter.stringWidth(card.name) > limit) ellipsize(card.name, limit) else card.name
    }
    val lines = cards.indices.map { i ->
        val bottom = cardY + cardHeight - BOTTOM_PADDING
        val capacity = ((bottom - descriptionY(cards[i].battery)) / LINE_HEIGHT).coerceAtLeast(0)
        val full = wrapped[i]
        if (capacity >= full.size) {
            full
        } else {
            full.take(capacity).mapIndexed { row, line ->
                if (row == capacity - 1) ellipsize(line, textWidth) else line
            }
        }
    }

    fun needsTooltip(index: Int) = lines[index].size < wrapped[index].size || names[index] != cards[index].name

    private fun ellipsize(text: String, maxWidth: Int): String {
        val usable = (maxWidth - splitter.stringWidth("…")).toInt().coerceAtLeast(0)
        return splitter.plainHeadByWidth(text, usable, Style.EMPTY).trimEnd() + "…"
    }

    fun cardX(index: Int) = startX + index * (cardWidth + gap)

    fun cardAt(x: Double, y: Double): Int {
        if (y < cardY || y >= cardY + cardHeight) return -1
        for (index in 0 until count) {
            val left = cardX(index)
            if (x >= left && x < left + cardWidth) return index
        }
        return -1
    }

    fun overRefresh(x: Double, y: Double) = hasRefresh &&
        x >= refreshX && x < refreshX + refreshWidth && y >= refreshY && y < refreshY + refreshHeight
}
