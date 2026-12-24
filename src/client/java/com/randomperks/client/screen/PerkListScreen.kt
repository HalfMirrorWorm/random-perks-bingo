package com.randomperks.client.screen

import net.minecraft.client.input.MouseButtonEvent
import com.randomperks.client.net.ClientPerkNetworking
import com.randomperks.network.PerkOptionData
import com.randomperks.network.PlayerPerkList
import com.randomperks.network.PerkListS2C
import com.randomperks.network.LivePerk
import com.randomperks.network.PerkStatusS2C
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component

/**
 * 词条列表 (按键 V 打开)。
 *
 * 顶部是 tab 栏 —— **每个在线玩家一个 tab**, 打开时默认选中自己;
 * 下面复用原来的两列卡片网格, 显示当前选中玩家的词条。
 */
class PerkListScreen(
    private var players: List<PlayerPerkList>,
) : Screen(Component.translatable("random-perks-bingo.screen.my_perks")) {

    private companion object {
        const val DIM_BACKGROUND = 0x90000000.toInt()
        const val COLUMNS = 2
        const val COL_GAP = 8
        const val CARD_HEIGHT = 38
        const val ROW_GAP = 4
        const val LIST_BOTTOM_MARGIN = 12
        const val MAX_WIDTH = 460

        const val TAB_TOP = 44
        const val TAB_HEIGHT = 14
        const val TAB_GAP = 4
        const val TAB_PAD = 6
        const val TAB_LINE_GAP = 3
    }

    private data class TabBox(val index: Int, val x: Int, val y: Int, val width: Int)
    private data class TeamTab(val groupIndex: Int, val x: Int, val y: Int, val width: Int)
    private data class TeamGroup(
        val id: String,
        val name: Component,
        val color: Int,
        val players: List<Int>,
    )

    private var selected = -1
    private var selectedTeam = 0
    private var groups: List<TeamGroup> = emptyList()
    private var scrollOffset = 0
    private var maxScroll = 0
    private var hovered = -1
    private var live: PerkStatusS2C? = null
    private var ticks = 0
    private var readyOnly = false
    private val names = mutableMapOf<String, String>()
    private var sorted: List<PerkOptionData>? = null
    private var filtered: List<PerkOptionData>? = null
    private fun nameOf(id: String) = names.getOrPut(id) {
        Component.translatable("random-perks-bingo.perk.$id.name").string
    }

    private fun visiblePerks(current: PlayerPerkList?): List<PerkOptionData> {
        if (current == null) return emptyList()
        val all = sorted ?: sortState.sort(current.perks, ::nameOf).also { sorted = it }
        if (!readyOnly || current.uuid != selfUuid()) return all
        return filtered ?: all.filter { available(current, it.id) }.also { filtered = it }
    }

    private fun invalidateCards() {
        sorted = null
        filtered = null
        hovered = -1
        maxScroll = 0
        draggingScrollBar = false
    }

    private data class Arrow(val x: Int, val y: Int, val target: Int, val team: Boolean, val label: String) {
        fun hit(mx: Double, my: Double) = mx >= x && mx < x + 15 && my >= y && my < y + TAB_HEIGHT
    }
    private val arrows = mutableListOf<Arrow>()
    private fun filterLeft() = listLeft + listWidth - 86
    private fun overFilter(x: Double, y: Double) =
        x >= filterLeft() && x < listLeft + listWidth && y >= 24 && y < 39


    fun updateStatus(status: PerkStatusS2C) {
        live = live?.mergedWith(status) ?: status
        filtered = null
    }

    fun updatePlayers(packet: PerkListS2C) {
        val previous = players.getOrNull(selected)?.uuid
        players = packet.merge(players)
        selected = players.indexOfFirst { it.uuid == previous }
        if (selected < 0) scrollOffset = 0
        if (packet.players.any { it.uuid == selfUuid() }) live = null
        hovered = -1
        draggingScrollBar = false
        init()
    }

    override fun tick() {
        super.tick()
        if (++ticks % 10 == 0 && minecraft.player != null) {
            ClientPerkNetworking.requestPerkList(updateOnly = true)
        }
    }

    private fun available(current: PlayerPerkList, id: String): Boolean =
        (id == com.randomperks.game.cursor.CursorService.ID && current.uuid == selfUuid()) ||
            (live?.let { it.entries[id]?.available == true } ?: (id in current.pendingPerkIds))

    private val sortState = PerkSortState()
    private var sortBoxes: List<Pair<PerkSortMode, IntArray>> = emptyList()

    private var listLeft = 0
    private var listWidth = 0
    private var cardWidth = 0
    private var listTop = TAB_TOP

    // 滚动条拖动状态 (左键按住滑块/轨道上下拖动)
    private var draggingScrollBar = false
    private var dragGrabOffset = 0
    private var scrollBarX = 0
    private var scrollBarTop = 0
    private var scrollBarBottom = 0
    private var scrollThumbHeight = 0

    private val tabs = mutableListOf<TabBox>()
    private val teamTabs = mutableListOf<TeamTab>()

    private fun selfUuid() = Minecraft.getInstance().player?.getUUID()

    override fun init() {
        invalidateCards()
        names.clear()
        listWidth = (width - 60).coerceAtMost(MAX_WIDTH)
        listLeft = (width - listWidth) / 2
        cardWidth = (listWidth - COL_GAP) / COLUMNS

        // 只有第一次打开 (或选择失效) 时才定位到自己; 窗口 resize 保留当前选择
        if (selected !in players.indices) {
            val self = selfUuid()
            selected = players.indexOfFirst { it.uuid == self }.coerceAtLeast(0)
        }

        buildGroups()
        val groupOfSelected = groups.indexOfFirst { selected in it.players }
        if (selectedTeam !in groups.indices ||
            (groupOfSelected >= 0 && selectedTeam != groupOfSelected)
        ) {
            selectedTeam = groupOfSelected.coerceAtLeast(0)
        }

        buildTabs()
    }

    /** 按队伍把玩家分组; 无队伍单独一组 */
    private fun buildGroups() {
        val order = LinkedHashMap<String, MutableList<Int>>()
        for ((index, player) in players.withIndex()) {
            order.getOrPut(player.teamId) { mutableListOf() }.add(index)
        }

        groups = order.map { (id, members) ->
            val first = players[members.first()]
            val name = when {
                id.isEmpty() -> Component.translatable("random-perks-bingo.list.no_team")
                // 服务端传来的队伍名是已按服务端语言解析后的文本 (通常是英文),
                // 这里优先用翻译 key 在客户端按当前语言重新解析。
                first.teamNameKey.isNotEmpty() ->
                    localizedTeamName(first.teamNameKey, first.teamNameArg, first.teamName)
                first.teamName.isNotEmpty() -> Component.literal(first.teamName)
                else -> Component.literal(id)
            }
            val color = if (id.isEmpty()) {
                0xFFAAAAAA.toInt()
            } else {
                0xFF000000.toInt() or (first.teamColor and 0xFFFFFF)
            }
            TeamGroup(id, name, color, members)
        }
    }

    /** 用翻译 key 按客户端语言重新解析队伍名; 没有对应翻译时退回服务端给的文本 */
    private fun localizedTeamName(key: String, arg: String, fallback: String): Component {
        if (!Language.getInstance().has(key)) return Component.literal(fallback.ifEmpty { key })
        return if (arg.isNotEmpty()) Component.translatable(key, arg) else Component.translatable(key)
    }

    /** 上行队伍父 tab; 下行只显示当前队伍成员的名字 tab */
    private fun buildTabs() {
        arrows.clear()
        teamTabs.clear()
        tabs.clear()
        if (players.isEmpty() || groups.isEmpty()) {
            listTop = TAB_TOP
            return
        }
        if (selectedTeam !in groups.indices) selectedTeam = 0

        fun row(widths: List<Int>, index: Int, y: Int, team: Boolean, add: (Int, Int, Int) -> Unit) {
            val page = TabPage.fit(widths, listWidth, TAB_GAP, index)
            page.previous?.let { arrows.add(Arrow(listLeft, y, it, team, "<")) }
            page.next?.let { arrows.add(Arrow(listLeft + listWidth - 15, y, it, team, ">")) }
            var x = listLeft + page.inset
            for (i in page.items) {
                val w = widths[i].coerceAtMost(listWidth - 2 * page.inset)
                add(i, x, w)
                x += w + TAB_GAP
            }
        }
        row(groups.map { font.width(it.name) + TAB_PAD * 2 }, selectedTeam, TAB_TOP, true) { i, x, w ->
            teamTabs.add(TeamTab(i, x, TAB_TOP, w))
        }
        val y = TAB_TOP + TAB_HEIGHT + TAB_LINE_GAP
        val members = groups[selectedTeam].players
        row(members.map { font.width(players[it].name) + 18 }, members.indexOf(selected), y, false) { i, x, w ->
            tabs.add(TabBox(members[i], x, y, w))
        }
        listTop = y + TAB_HEIGHT + 8
    }

    private fun select(team: Int, player: Int? = null) {
        selectedTeam = team
        val members = groups[team].players
        selected = player ?: members.firstOrNull { players[it].uuid == selfUuid() } ?: members.first()
        invalidateCards()
        scrollOffset = 0
        buildTabs()
    }

    private fun listBottom() = height - LIST_BOTTOM_MARGIN

    override fun extractRenderState(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        // 同 PerkChoiceScreen: 不调 renderBackground, 避免 1.21.6+ 的二次 blur 崩溃
        context.fill(0, 0, width, height, DIM_BACKGROUND)

        val current = players.getOrNull(selected)
        val self = selfUuid()

        // 右上角的排序切换 (默认 / 名称↑↓ / 等级↑↓)
        sortBoxes = drawPerkSortButtons(context, font, width - 8, 6, sortState, mouseX, mouseY)

        // 标题: 看自己 → "我的词条"; 看别人 → "XXX 的词条"
        val viewingOther = current != null && current.uuid != self
        val title = if (viewingOther) {
            Component.translatable("random-perks-bingo.screen.player_perks", current.name)
        } else {
            Component.translatable("random-perks-bingo.screen.my_perks")
        }
        val limit = (sortBoxes.last().second[0] - listLeft - 8).coerceAtLeast(24)
        context.text(font, font.fitLabel(title.string, limit), listLeft, 8,
            if (viewingOther) TeamColorUtil.forPlayer(current.uuid) else ScreenStyle.TEXT_NAME)
        if (!viewingOther) {
            val summary = Component.translatable("random-perks-bingo.list.pending", ClientPerkNetworking.pendingChoices)
            live?.resonance?.let { summary.append("   ·   ").append(it) }
            val label = font.fitLabel(summary.string, filterLeft() - listLeft - 5)
            context.text(font, label, listLeft, 28, ScreenStyle.TEXT_HIGHLIGHT)
            val hover = overFilter(mouseX.toDouble(), mouseY.toDouble())
            if (!hover && mouseY in 24..38 && label != summary.string) {
                context.setTooltipForNextFrame(font, summary, mouseX, mouseY)
            }
            context.fill(filterLeft(), 24, listLeft + listWidth, 39,
                if (hover || readyOnly) ScreenStyle.CARD_BG_HOVER else ScreenStyle.CARD_BG)
            val key = if (readyOnly) "ready_only" else "show_all"
            context.centeredText(font, Component.translatable("random-perks-bingo.list.$key"),
                filterLeft() + 43, 27, if (readyOnly) ScreenStyle.TEXT_HIGHLIGHT else ScreenStyle.TEXT_DESC)
        }

        for (a in arrows) {
            val hover = a.hit(mouseX.toDouble(), mouseY.toDouble())
            context.fill(a.x, a.y, a.x + 15, a.y + TAB_HEIGHT, if (hover) ScreenStyle.CARD_BG_HOVER else ScreenStyle.CARD_BG)
            context.centeredText(font, a.label, a.x + 7, a.y + 3, ScreenStyle.TEXT_NAME)
        }

        for (tab in teamTabs) {
            val group = groups[tab.groupIndex]
            val active = tab.groupIndex == selectedTeam
            val hover = mouseX in tab.x..(tab.x + tab.width) && mouseY in tab.y..(tab.y + TAB_HEIGHT)
            val background = when {
                active -> ScreenStyle.CARD_BG_HOVER
                hover -> ScreenStyle.CARD_BG
                else -> 0x40000000
            }
            context.fill(tab.x, tab.y, tab.x + tab.width, tab.y + TAB_HEIGHT, background)
            if (active) {
                context.fill(
                    tab.x, tab.y + TAB_HEIGHT - 2,
                    tab.x + tab.width, tab.y + TAB_HEIGHT,
                    group.color,
                )
            }
            context.centeredText(
                font,
                font.fitLabel(group.name.string, tab.width - 6),
                tab.x + tab.width / 2,
                tab.y + 3,
                group.color,
            )
        }

        // 玩家子 tab (名称同样使用队伍颜色)
        val teamColor = groups.getOrNull(selectedTeam)?.color ?: ScreenStyle.TEXT_NAME
        for (tab in tabs) {
            val active = tab.index == selected
            val hover = mouseX in tab.x..(tab.x + tab.width) && mouseY in tab.y..(tab.y + TAB_HEIGHT)
            val background = when {
                active -> ScreenStyle.CARD_BG_HOVER
                hover -> ScreenStyle.CARD_BG
                else -> 0x40000000
            }
            context.fill(tab.x, tab.y, tab.x + tab.width, tab.y + TAB_HEIGHT, background)
            if (active) {
                context.fill(
                    tab.x, tab.y + TAB_HEIGHT - 2,
                    tab.x + tab.width, tab.y + TAB_HEIGHT,
                    teamColor,
                )
            }
            PlayerHeadRenderer.draw(context, players[tab.index].uuid, tab.x + 4, tab.y + 3)
            context.text(
                font,
                font.fitLabel(players[tab.index].name, tab.width - 18),
                tab.x + 14,
                tab.y + 3,
                teamColor,
            )
        }

        val perks = visiblePerks(current)
        if (perks.isEmpty()) {
            maxScroll = 0
            draggingScrollBar = false
            context.centeredText(
                font,
                Component.translatable(if (!viewingOther && readyOnly) "random-perks-bingo.list.none_ready" else "random-perks-bingo.list.empty"),
                width / 2, listTop + 12, ScreenStyle.TEXT_DIM,
            )
            super.extractRenderState(context, mouseX, mouseY, delta)
            return
        }

        // 计算滚动范围
        val bottom = listBottom()
        val listHeight = (bottom - listTop).coerceAtLeast(1)
        val rows = (perks.size + COLUMNS - 1) / COLUMNS
        val rowHeight = CARD_HEIGHT + ROW_GAP
        val contentHeight = rows * rowHeight
        maxScroll = (contentHeight - listHeight + ROW_GAP).coerceAtLeast(0)
        scrollOffset = scrollOffset.coerceIn(0, maxScroll)

        hovered = -1

        // 列表区域 (裁剪, 防止滚动时卡片画出界)
        context.enableScissor(listLeft - 4, listTop, listLeft + listWidth + 4, bottom)

        val owner = current?.takeIf { it.uuid == self }
        for ((index, perk) in perks.withIndex()) {
            val row = index / COLUMNS
            val col = index % COLUMNS
            val x = listLeft + col * (cardWidth + COL_GAP)
            val y = listTop + row * rowHeight - scrollOffset

            if (y + CARD_HEIGHT <= listTop || y >= bottom) continue
            val isHovered = mouseY in listTop until bottom && mouseX in x until (x + cardWidth) && mouseY in y until (y + CARD_HEIGHT)
            if (isHovered) hovered = index
            drawRow(context, perk, x, y, isHovered, owner != null && available(owner, perk.id),
                if (owner != null) live?.entries?.get(perk.id) else null)
        }

        context.disableScissor()

        // 滚动指示条
        if (maxScroll > 0) {
            val barX = listLeft + listWidth + 8
            val barHeight = (listHeight * listHeight / contentHeight).coerceAtLeast(12)
            val barY = listTop + (listHeight - barHeight) * scrollOffset / maxScroll
            scrollBarX = barX
            scrollBarTop = listTop
            scrollBarBottom = bottom
            scrollThumbHeight = barHeight
            context.fill(barX, listTop, barX + 2, bottom, ScreenStyle.DIVIDER)
            context.fill(barX - 1, barY, barX + 3, barY + barHeight, 0x90FFFFFF.toInt())
        } else {
            draggingScrollBar = false
        }

        // 悬停时显示完整状态和描述
        if (hovered in perks.indices) {
            val perk = perks[hovered]
            val name = nameOf(perk.id)
            val status = if (viewingOther) null else live?.entries?.get(perk.id)?.label?.string
            val desc = perkDescription(perk.id).string
            val detail = if (status == null) desc else "$status\n$desc"
            context.setTooltipForNextFrame(font, font.perkTooltip(name, detail, width), mouseX, mouseY)
        }

        super.extractRenderState(context, mouseX, mouseY, delta)
    }

    private fun drawRow(
        context: GuiGraphicsExtractor,
        perk: PerkOptionData,
        x: Int,
        y: Int,
        isHovered: Boolean,
        pending: Boolean,
        info: LivePerk?,
    ) {
        val displayColor = ScreenStyle.rarityDisplayColor(perk.rarityOrdinal)
        val archetype = ScreenStyle.archetype(perk.archetypeOrdinal)

        // 卡片背景 + 左侧品质条
        context.fill(x, y, x + cardWidth, y + CARD_HEIGHT, if (isHovered) ScreenStyle.CARD_BG_HOVER else ScreenStyle.CARD_BG)
        context.fill(x, y, x + 3, y + CARD_HEIGHT, displayColor)
        if (isHovered) {
            context.fill(x + 3, y, x + cardWidth, y + 1, ScreenStyle.BORDER_HOVER)
            context.fill(x + 3, y + CARD_HEIGHT - 1, x + cardWidth, y + CARD_HEIGHT, ScreenStyle.BORDER_HOVER)
            context.fill(x + cardWidth - 1, y, x + cardWidth, y + CARD_HEIGHT, ScreenStyle.BORDER_HOVER)
        }

        // 可点击的词条闪烁绿边，包括未连接的共鸣。
        if (pending && (System.currentTimeMillis() / 500L) % 2L == 0L) {
            val glow = ScreenStyle.TEXT_HIGHLIGHT
            context.fill(x, y, x + cardWidth, y + 1, glow)
            context.fill(x, y + CARD_HEIGHT - 1, x + cardWidth, y + CARD_HEIGHT, glow)
            context.fill(x, y, x + 1, y + CARD_HEIGHT, glow)
            context.fill(x + cardWidth - 1, y, x + cardWidth, y + CARD_HEIGHT, glow)
        }
        // 流派名称 + 贮藏电池 (每格 = 一次机会, 亮格 = 剩余次数)
        val archetypeLabel = Component.translatable("random-perks-bingo.archetype.${archetype.id}")
        val batteryX = x + 30 + font.width(archetypeLabel) + 4
        val batteryWidth = if (perk.storable) PerkBatteryRenderer.width(perk.maxUses) else 0

        if (pending) {
            val hint = Component.translatable(if (perk.id == com.randomperks.game.cursor.CursorService.ID)
                "random-perks-bingo.cursor.manage" else "random-perks-bingo.list.click_to_use")
            val hintX = x + cardWidth - 6 - font.width(hint)
            // 提示会与流派名或电池重叠时只保留闪烁绿边。
            if (hintX > batteryX + batteryWidth + 4) {
                context.text(font, hint, hintX, y + 15, ScreenStyle.TEXT_HIGHLIGHT)
            }
        }

        // 图标 (16x16, 垂直居中)
        context.item(perk.icon, x + 8, y + 10)

        // 名称 (品质色) + 流派 (灰色)
        context.text(
            font,
            font.fitLabel(nameOf(perk.id), cardWidth - 35),
            x + 30, y + 5, displayColor,
        )
        context.text(font, archetypeLabel, x + 30, y + 15, ScreenStyle.TEXT_DIM)
        if (perk.storable) {
            PerkBatteryRenderer.draw(context, batteryX, y + 15, perk.maxUses, info?.remaining ?: perk.remainingUses)
        }
        val detail = info?.label ?: Component.translatable("random-perks-bingo.rarity.${ScreenStyle.rarity(perk.rarityOrdinal).name.lowercase()}")
        context.text(font, font.fitLabel(detail.string, cardWidth - 35), x + 30, y + 26,
            if (pending) ScreenStyle.TEXT_HIGHLIGHT else ScreenStyle.TEXT_DESC)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mouseX = event.x()
        val mouseY = event.y()
        val button = event.button()
        if (button != 1) return super.mouseClicked(event, doubleClick)
        // 排序切换
        for ((mode, box) in sortBoxes) {
            if (mouseX in box[0].toDouble()..(box[0] + box[2]).toDouble() &&
                mouseY in box[1].toDouble()..(box[1] + box[3]).toDouble()
            ) {
                if (sortState.click(mode)) { invalidateCards(); scrollOffset = 0 }
                return true
            }
        }

        // 左键点住滚动条/轨道开始拖动
        if (isOverScrollBar(mouseX, mouseY)) {
            beginScrollDrag(mouseY)
            return true
        }

        if (players.getOrNull(selected)?.uuid == selfUuid() && overFilter(mouseX, mouseY)) {
            readyOnly = !readyOnly
            scrollOffset = 0
            invalidateCards()
            return true
        }
        arrows.firstOrNull { it.hit(mouseX, mouseY) }?.let {
            if (it.team) select(it.target) else select(selectedTeam, groups[selectedTeam].players[it.target])
            return true
        }
        for (tab in teamTabs) {
            if (mouseX >= tab.x && mouseX < tab.x + tab.width && mouseY >= tab.y && mouseY < tab.y + TAB_HEIGHT) {
                if (selectedTeam != tab.groupIndex) select(tab.groupIndex)
                return true
            }
        }
        for (tab in tabs) {
            if (mouseX >= tab.x && mouseX < tab.x + tab.width && mouseY >= tab.y && mouseY < tab.y + TAB_HEIGHT) {
                if (tab.index != selected) select(selectedTeam, tab.index)
                return true
            }
        }

        // 只允许点击自己当前可用的词条。
        val current = players.getOrNull(selected)
        if (current != null && current.uuid == selfUuid() &&
            mouseX >= listLeft && mouseX <= listLeft + listWidth &&
            mouseY >= listTop && mouseY <= listBottom()
        ) {
            val perks = visiblePerks(current)
            val x = mouseX - listLeft
            val y = mouseY - listTop + scrollOffset
            val col = (x / (cardWidth + COL_GAP)).toInt()
            val row = (y / (CARD_HEIGHT + ROW_GAP)).toInt()
            if (col < COLUMNS && x % (cardWidth + COL_GAP) < cardWidth &&
                y % (CARD_HEIGHT + ROW_GAP) < CARD_HEIGHT && mouseY < listBottom()) {
                val perk = perks.getOrNull(row * COLUMNS + col)
                if (perk != null && available(current, perk.id)) {
                    if (perk.id == com.randomperks.game.cursor.CursorService.ID) minecraft.gui.setScreen(CursorScreen(this))
                    else ClientPerkNetworking.activatePerk(perk.id)
                    return true
                }
            }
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
