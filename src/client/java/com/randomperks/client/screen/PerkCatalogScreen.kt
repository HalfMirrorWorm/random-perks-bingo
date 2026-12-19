package com.randomperks.client.screen

import net.minecraft.client.input.MouseButtonEvent
import com.randomperks.network.PerkOptionData
import com.randomperks.perk.PerkArchetype
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.client.gui.components.EditBox

/**
 * 词条百科 (按键 K 打开)。
 *
 * 展示全部词条 (含未获得), 支持按流派筛选; 未获得的词条显示为暗色。
 */
class PerkCatalogScreen(
    private val ownedIds: Set<String>,
    private val allPerks: List<PerkOptionData>,
) : Screen(Component.translatable("random-perks-bingo.screen.catalog")) {

    private companion object {
        const val DIM_BACKGROUND = 0x90000000.toInt()
        const val SEARCH_Y = 28
        const val COL_GAP = 6
        const val CARD_HEIGHT = 26
        const val ROW_GAP = 4
        const val FILTER_TOP = 52
        const val TABS_TOP = 70
        const val TAB_HEIGHT = 14
        const val LIST_BOTTOM_MARGIN = 12
        const val MAX_WIDTH = 480

        const val TAB_BG_SELECTED = 0xE0505050.toInt()
        const val TAB_BG_HOVER = 0xC0303030.toInt()
        const val TAB_BG = 0xA0101010.toInt()
        const val LOCKED_NAME = 0xFF666666.toInt()
        const val LOCKED_SUB = 0xFF4A4A4A.toInt()
        const val LOCKED_OVERLAY = 0x99000000.toInt()
    }

    /** null = 全部 */
    private var selectedArchetype: PerkArchetype? = null

    private val sortState = PerkSortState()
    private var sortBoxes: List<Pair<PerkSortMode, IntArray>> = emptyList()

    private var scrollOffset = 0
    private var maxScroll = 0
    private var columns = 3
    private var filter = CatalogFilter.ALL
    private var query = ""
    private var results = emptyList<PerkOptionData>()
    private var tabColumns = 1
    private var listTop = 0
    private lateinit var search: EditBox
    private val labels = mutableMapOf<String, CatalogEntry>()

    private var listLeft = 0
    private var listWidth = 0
    private var cardWidth = 0

    // 滚动条拖动状态 (左键按住滑块/轨道上下拖动)
    private var draggingScrollBar = false
    private var dragGrabOffset = 0
    private var scrollBarX = 0
    private var scrollBarTop = 0
    private var scrollBarBottom = 0
    private var scrollThumbHeight = 0

    private val tabs: List<PerkArchetype?> = listOf(null) + PerkArchetype.entries

    override fun init() {
        listWidth = (width - 40).coerceAtMost(MAX_WIDTH)
        listLeft = (width - listWidth) / 2
        labels.clear()
        for (perk in allPerks) {
            val name = Component.translatable("random-perks-bingo.perk.${perk.id}.name").string
            labels[perk.id] = CatalogEntry(name, perkDescription(perk.id).string, perk.id)
        }
        columns = catalogColumns(listWidth, labels.values.maxOfOrNull { font.width(it.name) } ?: 0)
        cardWidth = (listWidth - COL_GAP * (columns - 1)) / columns
        val wanted = tabs.maxOf { font.width(tabName(it)) } + 10
        val capacity = (listWidth / wanted).coerceAtLeast(1)
        val rows = (tabs.size + capacity - 1) / capacity
        tabColumns = (tabs.size + rows - 1) / rows
        listTop = TABS_TOP + rows * (TAB_HEIGHT + 2) + 4

        val label = Component.translatable("random-perks-bingo.catalog.search")
        search = EditBox(font, listLeft, SEARCH_Y, (listWidth - 115).coerceAtLeast(60), 18, label)
        search.setMaxLength(64)
        search.setHint(label)
        search.value = query
        search.setResponder {
            query = it
            refreshResults()
        }
        addRenderableWidget(search)
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal("×")) {
            search.value = ""
            setFocused(search)
        }.bounds(listLeft + listWidth - 112, SEARCH_Y, 18, 18)
            .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("random-perks-bingo.catalog.clear")))
            .build())
        refreshResults()
    }

    private fun refreshResults() {
        results = sortState.sort(allPerks.filter {
            (selectedArchetype == null || ScreenStyle.archetype(it.archetypeOrdinal) == selectedArchetype) &&
                filter.accepts(it.id, it.id in ownedIds, it.storable) &&
                labels.getValue(it.id).matches(query)
        }) { labels.getValue(it).name }
        scrollOffset = 0
        maxScroll = 0
        draggingScrollBar = false
    }

    private fun tabName(archetype: PerkArchetype?) = Component.translatable(
        if (archetype == null) "random-perks-bingo.catalog.all" else "random-perks-bingo.archetype.${archetype.id}",
    )

    private fun filterWidth() = (listWidth / CatalogFilter.entries.size).coerceAtLeast(1)

    private fun filterAt(x: Double, y: Double) = if (y >= FILTER_TOP + TAB_HEIGHT) -1 else
        slotAt(x, y, listLeft, FILTER_TOP, CatalogFilter.entries.size, filterWidth(), CatalogFilter.entries.size, 2)

    private fun tabWidth() = (listWidth / tabColumns).coerceAtLeast(1)
    private fun tabAt(mouseX: Double, mouseY: Double): Int {
        val dx = mouseX - listLeft
        val dy = mouseY - TABS_TOP
        if (dx < 0 || dy < 0 || dx >= tabColumns * tabWidth() || dx % tabWidth() >= tabWidth() - 2 ||
            dy % (TAB_HEIGHT + 2) >= TAB_HEIGHT) return -1
        return dy.toInt() / (TAB_HEIGHT + 2) * tabColumns + dx.toInt() / tabWidth()
    }

    private fun listBottom() = height - LIST_BOTTOM_MARGIN

    override fun extractRenderState(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        // 不调 renderBackground, 避免 1.21.6+ 的二次 blur 崩溃
        context.fill(0, 0, width, height, DIM_BACKGROUND)

        // 右上角的排序切换 (默认 / 名称↑↓ / 等级↑↓)
        sortBoxes = drawPerkSortButtons(context, font, width - 8, 6, sortState, mouseX, mouseY)

        // 标题 + 收集进度
        context.text(font, font.fitLabel(title.string, (sortBoxes.last().second[0] - listLeft - 6).coerceAtLeast(1)),
            listLeft, 8, ScreenStyle.TEXT_NAME)
        val progress = if (query.isBlank() && selectedArchetype == null && filter == CatalogFilter.ALL) {
            Component.translatable("random-perks-bingo.catalog.progress", ownedIds.size, allPerks.size)
        } else {
            Component.literal("${results.count { it.id in ownedIds }} / ${results.size}")
        }
        val progressText = if (font.width(progress) <= 88) progress.string else "${ownedIds.size} / ${allPerks.size}"
        context.text(font, progressText, listLeft + listWidth - font.width(progressText), SEARCH_Y + 5, ScreenStyle.TEXT_HIGHLIGHT)

        val filterWidth = filterWidth()
        for (item in CatalogFilter.entries) {
            val x = listLeft + item.ordinal * filterWidth
            val selected = item == filter
            val hovered = filterAt(mouseX.toDouble(), mouseY.toDouble()) == item.ordinal
            val label = Component.translatable("random-perks-bingo.catalog.filter.${item.key}")
            context.fill(x, FILTER_TOP, x + filterWidth - 2, FILTER_TOP + TAB_HEIGHT,
                if (selected) TAB_BG_SELECTED else if (hovered) TAB_BG_HOVER else TAB_BG)
            context.centeredText(font, font.fitLabel(label.string, filterWidth - 4), x + (filterWidth - 2) / 2,
                FILTER_TOP + 3, if (selected) ScreenStyle.TEXT_HIGHLIGHT else ScreenStyle.TEXT_DESC)
        }

        val tabW = tabWidth()
        for ((i, archetype) in tabs.withIndex()) {
            val x = listLeft + i % tabColumns * tabW
            val y = TABS_TOP + i / tabColumns * (TAB_HEIGHT + 2)
            val w = tabW - 2
            val isHovered = tabAt(mouseX.toDouble(), mouseY.toDouble()) == i
            val isSelected = selectedArchetype == archetype

            context.fill(x, y, x + w, y + TAB_HEIGHT, when {
                isSelected -> TAB_BG_SELECTED
                isHovered -> TAB_BG_HOVER
                else -> TAB_BG
            })
            val label = tabName(archetype)
            context.centeredText(
                font, label, x + w / 2, y + 3,
                if (isSelected) ScreenStyle.TEXT_NAME else ScreenStyle.TEXT_DESC,
            )
        }

        val perks = results
        if (perks.isEmpty()) {
            context.centeredText(font, Component.translatable("random-perks-bingo.catalog.no_match"),
                width / 2, listTop + 14, ScreenStyle.TEXT_DIM)
            super.extractRenderState(context, mouseX, mouseY, delta)
            return
        }

        // 网格布局
        val listHeight = (listBottom() - listTop).coerceAtLeast(1)
        val rows = (perks.size + columns - 1) / columns
        val rowHeight = CARD_HEIGHT + ROW_GAP
        val contentHeight = rows * rowHeight
        maxScroll = (contentHeight - listHeight + ROW_GAP).coerceAtLeast(0)
        scrollOffset = scrollOffset.coerceIn(0, maxScroll)

        var hovered = -1
        context.enableScissor(listLeft - 4, listTop, listLeft + listWidth + 4, listBottom())

        for ((index, perk) in perks.withIndex()) {
            val row = index / columns
            val col = index % columns
            val x = listLeft + col * (cardWidth + COL_GAP)
            val y = listTop + row * rowHeight - scrollOffset

            if (y + CARD_HEIGHT <= listTop || y >= listBottom()) continue
            val isHovered = mouseY in listTop until listBottom() && mouseX in x until (x + cardWidth) && mouseY in y until (y + CARD_HEIGHT)
            if (isHovered) hovered = index

            drawCard(context, perk, x, y, isHovered)
        }

        context.disableScissor()

        // 滚动条
        if (maxScroll > 0) {
            val barX = listLeft + listWidth + 8
            val barHeight = (listHeight * listHeight / contentHeight).coerceAtLeast(12)
            val barY = listTop + (listHeight - barHeight) * scrollOffset / maxScroll
            scrollBarX = barX
            scrollBarTop = listTop
            scrollBarBottom = listBottom()
            scrollThumbHeight = barHeight
            context.fill(barX, listTop, barX + 2, listBottom(), ScreenStyle.DIVIDER)
            context.fill(barX - 1, barY, barX + 3, barY + barHeight, 0x90FFFFFF.toInt())
        } else {
            draggingScrollBar = false
        }

        // 悬停时显示完整名称和描述
        if (hovered in perks.indices) {
            val perk = perks[hovered]
            val label = labels.getValue(perk.id)
            context.setTooltipForNextFrame(font, font.perkTooltip(label.name, label.description, width), mouseX, mouseY)
        }

        super.extractRenderState(context, mouseX, mouseY, delta)
    }

    private fun drawCard(context: GuiGraphicsExtractor, perk: PerkOptionData, x: Int, y: Int, isHovered: Boolean) {
        val owned = perk.id in ownedIds
        val displayColor = ScreenStyle.rarityDisplayColor(perk.rarityOrdinal)
        val archetype = ScreenStyle.archetype(perk.archetypeOrdinal)

        context.fill(x, y, x + cardWidth, y + CARD_HEIGHT, if (isHovered) ScreenStyle.CARD_BG_HOVER else ScreenStyle.CARD_BG)
        // 左侧品质条 (未获得的减淡)
        context.fill(x, y, x + 3, y + CARD_HEIGHT, if (owned) displayColor else dim(displayColor))
        if (isHovered) {
            context.fill(x + 3, y, x + cardWidth, y + 1, ScreenStyle.BORDER_HOVER)
            context.fill(x + 3, y + CARD_HEIGHT - 1, x + cardWidth, y + CARD_HEIGHT, ScreenStyle.BORDER_HOVER)
            context.fill(x + cardWidth - 1, y, x + cardWidth, y + CARD_HEIGHT, ScreenStyle.BORDER_HOVER)
        }

        // 图标 (未获得盖半透明黑)
        context.item(perk.icon, x + 7, y + 5)
        if (!owned) context.fill(x + 7, y + 5, x + 23, y + 21, LOCKED_OVERLAY)

        // 名称 + 流派
        context.text(
            font,
            font.fitLabel(labels.getValue(perk.id).name, cardWidth - 32),
            x + 27, y + 5,
            if (owned) displayColor else LOCKED_NAME,
        )
        val archetypeLabel = Component.translatable("random-perks-bingo.archetype.${archetype.id}")
        context.text(
            font, archetypeLabel, x + 27, y + 15,
            if (owned) ScreenStyle.TEXT_DIM else LOCKED_SUB,
        )
        if (perk.storable) {
            PerkBatteryRenderer.draw(
                context,
                x + 27 + font.width(archetypeLabel) + 4,
                y + 15,
                perk.maxUses,
                perk.remainingUses,
                dimmed = !owned,
            )
        }
    }

    /** 颜色减淡到约 50% 亮度 (保留 alpha) */
    private fun dim(color: Int): Int =
        (color and 0xFF000000.toInt()) or ((color and 0x00FEFEFE) shr 1)

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mouseX = event.x()
        val mouseY = event.y()
        val button = event.button()
        if (search.isMouseOver(mouseX, mouseY)) return super.mouseClicked(event, doubleClick)
        clearFocus()
        // 排序切换
        for ((mode, box) in sortBoxes) {
            if (mouseX in box[0].toDouble()..(box[0] + box[2]).toDouble() &&
                mouseY in box[1].toDouble()..(box[1] + box[3]).toDouble()
            ) {
                if (button == 1 && sortState.click(mode)) refreshResults()
                return true
            }
        }

        // 左键点住滚动条/轨道开始拖动
        if (button == 1 && isOverScrollBar(mouseX, mouseY)) {
            beginScrollDrag(mouseY)
            return true
        }

        val clicked = CatalogFilter.entries.getOrNull(filterAt(mouseX, mouseY))
        if (button == 1 && clicked != null) {
            filter = clicked
            refreshResults()
            return true
        }

        val tab = tabAt(mouseX, mouseY)
        if (button == 1 && tab in tabs.indices) {
            selectedArchetype = tabs[tab]
            refreshResults()
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (draggingScrollBar) {
            updateScrollFromDrag(event.y())
            return true
        }
        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (draggingScrollBar) {
            draggingScrollBar = false
            return true
        }
        return super.mouseReleased(event)
    }

    private val wheel = WheelSteps()

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        if (maxScroll > 0) {
            scrollOffset = (scrollOffset - wheel.take(verticalAmount * 16)).coerceIn(0, maxScroll)
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    /** 滚动条命中区域: 轨道 2px + 滑块 4px, 左右各放宽一点方便点击 */
    private fun isOverScrollBar(mouseX: Double, mouseY: Double): Boolean =
        maxScroll > 0 &&
            mouseY >= scrollBarTop && mouseY <= scrollBarBottom &&
            mouseX >= scrollBarX - 4 && mouseX <= scrollBarX + 6

    private fun scrollThumbTop(): Int =
        scrollBarTop + (scrollBarBottom - scrollBarTop - scrollThumbHeight) * scrollOffset / maxScroll

    private fun beginScrollDrag(mouseY: Double) {
        val thumbTop = scrollThumbTop()
        // 点中滑块就按点中的位置拖; 点轨道则把滑块中心跳到鼠标位置
        dragGrabOffset = if (mouseY >= thumbTop && mouseY <= thumbTop + scrollThumbHeight) {
            (mouseY - thumbTop).toInt()
        } else {
            scrollThumbHeight / 2
        }
        draggingScrollBar = true
        updateScrollFromDrag(mouseY)
    }

    private fun updateScrollFromDrag(mouseY: Double) {
        val trackRange = (scrollBarBottom - scrollBarTop - scrollThumbHeight).coerceAtLeast(1)
        val top = (mouseY - dragGrabOffset - scrollBarTop).coerceIn(0.0, trackRange.toDouble())
        scrollOffset = (top / trackRange * maxScroll).toInt().coerceIn(0, maxScroll)
    }

    override fun isPauseScreen(): Boolean = false
}
