package com.randomperks.client.screen

import kotlin.math.roundToInt

/** 特质、净化和升华的网格。滚动只改变卡片位置，选项索引始终对应服务端原列表。 */
class PerkGridLayout(
    width: Int,
    height: Int,
    private val count: Int,
    hintLines: Int,
    anchorIndex: Int = 0,
) {
    companion object {
        const val HINT_Y = 30
        const val DESCRIPTION_Y = 39
        const val LINE_HEIGHT = 10
        private const val GAP = 8
        private const val MIN_WIDTH = 100
        private const val MIN_HEIGHT = 78
    }

    private val availableWidth = (width - 40).coerceAtLeast(1)
    val columns = ((availableWidth + GAP) / (MIN_WIDTH + GAP)).coerceIn(1, count.coerceIn(1, 5))
    val cardWidth = ((availableWidth + GAP) / columns - GAP).coerceAtMost(154)
    private val rows = (count + columns - 1) / columns
    private val gridWidth = columns * (cardWidth + GAP) - GAP
    val left = (width - gridWidth) / 2
    val right = left + gridWidth
    val top = HINT_Y + hintLines * LINE_HEIGHT + 6
    val bottom = (height - 10).coerceAtLeast(top + 1)
    private val viewport = bottom - top
    private val rowsInView = ((viewport + GAP) / (MIN_HEIGHT + GAP)).coerceIn(1, rows.coerceAtLeast(1))
    val cardHeight = ((viewport + GAP) / rowsInView - GAP).coerceIn(MIN_HEIGHT, 106)
    val textWidth = (cardWidth - 12).coerceAtLeast(1)
    val maxLines = (cardHeight - DESCRIPTION_Y - 4) / LINE_HEIGHT

    private val stride = cardHeight + GAP
    private val contentHeight = (rows * stride - GAP).coerceAtLeast(0)
    val maxScroll = (contentHeight - viewport).coerceAtLeast(0)
    private var offset = (anchorIndex / columns * stride).coerceIn(0, maxScroll).toDouble()
    val scrollOffset get() = offset.roundToInt()
    val firstVisibleIndex get() = ((scrollOffset + GAP) / stride) * columns

    val barX = right + 8
    val thumbHeight = if (maxScroll == 0) {
        viewport
    } else {
        (viewport * viewport / contentHeight).coerceAtLeast(12).coerceAtMost(viewport - 1)
    }
    private val travel = (viewport - thumbHeight).coerceAtLeast(1)
    val thumbTop get() = if (maxScroll == 0) top else top + (offset / maxScroll * travel).roundToInt()
    private var grabOffset: Double? = null
    val dragging get() = grabOffset != null

    fun cardX(index: Int) = left + index % columns * (cardWidth + GAP)
    fun cardY(index: Int) = top + index / columns * stride - scrollOffset

    fun cardAt(x: Double, y: Double): Int {
        if (dragging || x < left || x >= right || y < top || y >= bottom) return -1
        val column = (x - left).toInt() / (cardWidth + GAP)
        val row = (y - top + scrollOffset).toInt() / stride
        val index = row * columns + column
        if (index >= count || x >= cardX(index) + cardWidth || y >= cardY(index) + cardHeight) return -1
        return index
    }

    fun scroll(amount: Double): Boolean {
        if (maxScroll == 0 || amount == 0.0 || dragging) return false
        offset = (offset - amount * stride).coerceIn(0.0, maxScroll.toDouble())
        return true
    }

    fun beginDrag(x: Double, y: Double): Boolean {
        if (maxScroll == 0 || x < barX - 4 || x >= barX + 6 || y < top || y >= bottom) return false
        if (y >= thumbTop && y < thumbTop + thumbHeight) {
            grabOffset = y - thumbTop
        } else {
            grabOffset = thumbHeight / 2.0
            dragTo(y)
        }
        return true
    }

    fun dragTo(y: Double) {
        val grab = grabOffset ?: return
        offset = ((y - grab - top) / travel).coerceIn(0.0, 1.0) * maxScroll
    }

    fun endDrag() {
        grabOffset = null
    }
}
