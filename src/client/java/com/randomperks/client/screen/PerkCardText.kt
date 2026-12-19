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

internal fun listKey() = com.randomperks.client.Keybinds.openPerkList.translatedKeyMessage

internal fun perkDescription(id: String): Component {
    val key = "random-perks-bingo.perk.$id.desc"
    return if (id == "summon_resonance") Component.translatable(key, listKey()) else Component.translatable(key)
}

internal fun Font.fitLabel(text: String, maxWidth: Int): String =
    if (width(text) <= maxWidth) text else splitter.ellipsize(text, maxWidth)

fun catalogColumns(width: Int, longestName: Int): Int =
    when {
        width < 260 -> 1
        width + 6 < 3 * (longestName + 39).coerceIn(136, 162) -> 2
        else -> 3
    }

class CatalogEntry(val name: String, val description: String, private val id: String) {
    private val pinyin = com.randomperks.client.compat.PinyinTable.index(name, perkName = true)
    fun matches(query: String): Boolean {
        val term = query.trim().lowercase()
        return term.isEmpty() || name.contains(term, true) || description.contains(term, true) ||
            id.contains(term, true) || pinyin.matches(term)
    }
}

enum class CatalogFilter(val key: String) {
    ALL("any"), OWNED("owned"), MISSING("missing"), ACTIVE("active"), CLEANSE("cleanse");

    fun accepts(id: String, owned: Boolean, storable: Boolean): Boolean = when (this) {
        ALL -> true
        OWNED -> owned
        MISSING -> !owned
        ACTIVE -> storable || id == "summon_resonance"
        CLEANSE -> id in com.randomperks.game.PerkDownsideSuppression.ELIGIBLE
    }
}
