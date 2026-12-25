package com.randomperks.client.screen

import com.randomperks.client.net.ClientPerkNetworking
import com.randomperks.network.PerkOptionData
import com.randomperks.perk.PerkRarity
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence

/**
 * 三选一词条界面: 横向三张品质色卡牌, 点击选择, Esc 放弃 (不消耗机会)。
 */
class PerkChoiceScreen(
    private val options: List<PerkOptionData>,
    private val refreshCharges: Int,
    private val token: java.util.UUID,
) : Screen(Component.translatable("random-perks-bingo.screen.choose_perk")) {

    private companion object {
        const val DIM_BACKGROUND = 0x90000000.toInt()
    }

    private lateinit var layout: PerkChoiceLayout
    private var tooltips = emptyList<List<FormattedCharSequence>>()

    override fun init() {
        val cards = options.map { option ->
            val key = "random-perks-bingo.perk.${option.id}"
            PerkChoiceLayout.Card(
                Component.translatable("$key.name").string,
                perkDescription(option.id).string + if (option.id == "hunter_vampirism") {
                    val level = net.minecraft.client.Minecraft.getInstance().level
                    if (level == null) "" else {
                        val time = level.overworldClockTime.mod(24000L)
                        val key = when {
                            level.dimensionType().hasFixedTime() -> "fixed"
                            time in 13000L..22999L -> "until_day"
                            else -> "until_night"
                        }
                        val ticks = if (time in 13000L..22999L) 23000 - time else (13000 - time).mod(24000L)
                        val seconds = (ticks + 19) / 20
                        " " + Component.translatable("random-perks-bingo.balance.$key",
                            (seconds / 60).toString() + ":" + (seconds % 60).toString().padStart(2, '0')).string
                    }
                } else "",
                option.storable && ScreenStyle.rarity(option.rarityOrdinal) != PerkRarity.MYTHIC,
            )
        }
        layout = PerkChoiceLayout(width, height, refreshCharges > 0, cards, font.splitter)
        tooltips = cards.mapIndexed { index, card ->
            if (layout.needsTooltip(index)) {
                font.perkTooltip(card.name, card.description, width)
            } else {
                emptyList()
            }
        }
    }

    override fun extractRenderState(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        // 注意: 1.21.6+ 的渲染管线会自动模糊屏幕背景,
        // 这里不能再调 renderBackground() (会造成二次 blur 崩溃), 用自绘遮罩代替
        context.fill(0, 0, width, height, DIM_BACKGROUND)

        context.centeredText(font, title, width / 2, layout.cardY - 30, ScreenStyle.TEXT_NAME)
        context.centeredText(
            font,
            font.fitLabel(Component.translatable("random-perks-bingo.screen.choose_perk.hint", listKey()).string, width - 8),
            width / 2, layout.cardY - 18, ScreenStyle.TEXT_DIM,
        )

        val hovered = layout.cardAt(mouseX.toDouble(), mouseY.toDouble())
        for (index in options.indices) {
            drawCard(context, index, hovered == index)
        }

        if (refreshCharges > 0) {
            val hover = layout.overRefresh(mouseX.toDouble(), mouseY.toDouble())
            val refreshButtonX = layout.refreshX
            val refreshButtonY = layout.refreshY
            val refreshButtonWidth = layout.refreshWidth
            val refreshButtonHeight = layout.refreshHeight
            context.fill(
                refreshButtonX, refreshButtonY,
                refreshButtonX + refreshButtonWidth, refreshButtonY + refreshButtonHeight,
                if (hover) ScreenStyle.CARD_BG_HOVER else ScreenStyle.CARD_BG,
            )
            val border = if (hover) ScreenStyle.BORDER_HOVER else ScreenStyle.TEXT_DIM
            context.fill(refreshButtonX, refreshButtonY, refreshButtonX + refreshButtonWidth, refreshButtonY + 1, border)
            context.fill(refreshButtonX, refreshButtonY + refreshButtonHeight - 1, refreshButtonX + refreshButtonWidth, refreshButtonY + refreshButtonHeight, border)
            context.fill(refreshButtonX, refreshButtonY, refreshButtonX + 1, refreshButtonY + refreshButtonHeight, border)
            context.fill(refreshButtonX + refreshButtonWidth - 1, refreshButtonY, refreshButtonX + refreshButtonWidth, refreshButtonY + refreshButtonHeight, border)
            context.centeredText(
                font,
                Component.translatable("random-perks-bingo.screen.refresh", refreshCharges),
                refreshButtonX + refreshButtonWidth / 2, refreshButtonY + 6,
                if (hover) ScreenStyle.TEXT_NAME else ScreenStyle.TEXT_DESC,
            )
        }

        if (hovered >= 0 && tooltips[hovered].isNotEmpty()) {
            context.setTooltipForNextFrame(font, tooltips[hovered], mouseX, mouseY)
        }
        super.extractRenderState(context, mouseX, mouseY, delta)
    }

    private fun drawCard(context: GuiGraphicsExtractor, index: Int, isHovered: Boolean) {
        val option = options[index]
        val x = layout.cardX(index)
        val y = layout.cardY
        val cardWidth = layout.cardWidth
        val cardHeight = layout.cardHeight
        val rarity = ScreenStyle.rarity(option.rarityOrdinal)
        val archetype = ScreenStyle.archetype(option.archetypeOrdinal)
        val displayColor = ScreenStyle.rarityDisplayColor(option.rarityOrdinal)

        // 卡片主体
        context.fill(x, y, x + cardWidth, y + cardHeight, if (isHovered) ScreenStyle.CARD_BG_HOVER else ScreenStyle.CARD_BG)

        // 品质色边框 (悬停时白色)
        val border = if (isHovered) ScreenStyle.BORDER_HOVER else displayColor
        context.fill(x, y, x + cardWidth, y + 2, border)
        context.fill(x, y + cardHeight - 2, x + cardWidth, y + cardHeight, border)
        context.fill(x, y, x + 2, y + cardHeight, border)
        context.fill(x + cardWidth - 2, y, x + cardWidth, y + cardHeight, border)

        // 顶部品质条带
        context.fill(x + 2, y + 2, x + cardWidth - 2, y + 9, displayColor)

        // 图标区
        val centerX = x + cardWidth / 2
        val iconX = centerX - layout.iconSize / 2
        val iconY = y + layout.iconTop
        context.fill(iconX, iconY, iconX + layout.iconSize, iconY + layout.iconSize, ScreenStyle.SLOT_BG)
        context.item(option.icon, centerX - 8, iconY + layout.iconSize / 2 - 8)

        // 名称
        context.centeredText(font, layout.names[index], centerX, layout.nameY, ScreenStyle.TEXT_NAME)

        // 品质 · 流派 (+ 贮藏标记)
        val rarityLabel = Component.translatable("random-perks-bingo.rarity.${rarity.name.lowercase()}")
        val archetypeLabel = Component.translatable("random-perks-bingo.archetype.${archetype.id}")
        context.centeredText(font, rarityLabel, centerX, layout.rarityY, displayColor)
        context.centeredText(font, archetypeLabel, centerX, layout.archetypeY, ScreenStyle.TEXT_DIM)

        // 分隔线
        context.fill(x + 12, layout.dividerY, x + cardWidth - 12, layout.dividerY + 1, ScreenStyle.DIVIDER)

        // 贮藏电池: 候选阶段画满格, 每格代表一次使用机会 (神话词条不允许贮藏)
        val showStorable = layout.cards[index].battery
        if (showStorable) {
            val batteryWidth = PerkBatteryRenderer.width(option.maxUses)
            PerkBatteryRenderer.draw(
                context,
                centerX - batteryWidth / 2,
                layout.batteryY,
                option.maxUses,
                option.remainingUses,
            )
        }

        var lineY = layout.descriptionY(showStorable)
        for (line in layout.lines[index]) {
            context.centeredText(font, line, centerX, lineY, ScreenStyle.TEXT_DESC)
            lineY += PerkChoiceLayout.LINE_HEIGHT
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mouseX = event.x()
        val mouseY = event.y()
        val button = event.button()

        if (button == 1 && layout.overRefresh(mouseX, mouseY)) {
            ClientPerkNetworking.refreshOffer(token)
            // 立刻关掉旧界面, 等服务端的新候选重新打开; 避免旧卡牌在新候选到达前被点击
            onClose()
            return true
        }

        val index = layout.cardAt(mouseX, mouseY)
        if (button == 1 && index in options.indices) {
            ClientPerkNetworking.pick(token, options[index].id)
            onClose()
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun isPauseScreen(): Boolean = false

    override fun onClose() {
        // 未选择就关闭时, 清掉客户端缓存 (机会不会消耗)
        ClientPerkNetworking.clearOptions()
        super.onClose()
    }
}
