package com.randomperks.client.screen

import net.minecraft.client.StringSplitter
import net.minecraft.client.gui.Font
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence

/** 按字体像素宽度截取，给省略号本身留出空间。 */
internal fun StringSplitter.ellipsize(text: String, maxWidth: Int): String {
    val usable = (maxWidth - stringWidth("…")).toInt().coerceAtLeast(0)
    return plainHeadByWidth(text, usable, Style.EMPTY).trimEnd() + "…"
}

fun StringSplitter.visibleLines(full: List<String>, width: Int, capacity: Int): List<String> {
    if (full.size <= capacity) return full
    return full.take(capacity).mapIndexed { row, line ->
        if (row == capacity - 1) ellipsize(line, width) else line
    }
}

internal fun Font.perkTooltip(name: String, description: String, screenWidth: Int): List<FormattedCharSequence> {
    // 原版提示会根据鼠标位置在左右两侧切换，预留指针和边框的宽度。
    val width = (screenWidth / 2 - 20).coerceIn(1, 240)
    return split(Component.literal(name), width) + split(Component.literal(description), width)
}
