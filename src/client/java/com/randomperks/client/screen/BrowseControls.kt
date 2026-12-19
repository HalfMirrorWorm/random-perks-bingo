package com.randomperks.client.screen

/** 每行独立分页，左右箭头只在放不下时占宽。选中项始终在当前页。 */
data class TabPage(val items: IntRange, val previous: Int?, val next: Int?, val inset: Int) {
    companion object {
        const val ARROW = 18
        fun fit(widths: List<Int>, width: Int, gap: Int, selected: Int): TabPage {
            if (widths.sum() + gap * (widths.size - 1) <= width)
                return TabPage(widths.indices, null, null, 0)
            val capacity = (width - 2 * ARROW).coerceAtLeast(1)
            val starts = mutableListOf(0)
            var used = 0
            for ((i, size) in widths.withIndex()) {
                if (used > 0 && used + size > capacity) {
                    starts.add(i)
                    used = 0
                }
                used += size.coerceAtMost(capacity) + gap
            }
            val page = starts.indexOfLast { it <= selected }.coerceAtLeast(0)
            val next = starts.getOrNull(page + 1)
            return TabPage(starts[page] until (next ?: widths.size), starts.getOrNull(page - 1), next, ARROW)
        }
    }
}

/** 累积触控板不足一行或一个像素的滚动量，换向时丢弃旧余量。 */
class WheelSteps {
    private var remainder = 0.0
    fun take(amount: Double): Int {
        if (amount * remainder < 0) remainder = 0.0
        remainder += amount
        return remainder.toInt().also { remainder -= it }
    }
}
