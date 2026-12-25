package com.randomperks.client

import com.randomperks.game.*
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Items

/** 只显示正在操作的短提示，避免占用原版动作栏或引入额外按键。 */
object ActionFeedback {
    internal var preview: com.randomperks.network.WorkPreviewS2C? = null
    private var lastAxeTick = 0
    private var bhopHint = false
    private var lastSpeed = 0.0
    private fun tick(client: Minecraft) {
        val p = client.player
        if (p == null) {
            lastAxeTick = 0
            bhopHint = false
            lastSpeed = 0.0
            return
        }
        val axe = if (p.isUsingItem && p.useItem.`is`(ItemTags.AXES) && ClientPerkFlags.has("hunter_flying_axe"))
            p.ticksUsingItem else 0
        if (axe == 10 || axe == 20) {
            if (axe != lastAxeTick) p.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.32f, if (axe == 10) 0.85f else 1.45f)
        }
        lastAxeTick = axe
        if (!BhopRules.active(p)) { lastSpeed = 0.0; return }
        val speed = p.deltaMovement.horizontalDistance()
        if (client.gui.screen() == null && client.options.keyJump.isDown && !p.onGround()) {
            if (!bhopHint) {
                bhopHint = true
                p.sendOverlayMessage(Component.translatable("random-perks-bingo.balance.bhop"))
            }
            if (speed > 0.38 && speed > lastSpeed + 0.005 && p.tickCount % 8 == 0)
                p.playSound(SoundEvents.PLAYER_ATTACK_SWEEP, (speed * 0.12).coerceAtMost(0.16).toFloat(), 1.55f)
        }
        lastSpeed = speed
    }

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register(::tick)
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register { mc, screen, _, _ ->
            if (screen is net.minecraft.client.gui.screens.inventory.CraftingScreen ||
                screen is net.minecraft.client.gui.screens.inventory.GrindstoneScreen) {
                net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.afterExtract(screen).register { _, gui, _, _, _ ->
                    val menu = mc.player?.containerMenu
                    val tip = preview?.takeIf { it.menuId == menu?.containerId }?.text
                    if (tip != null && (menu !is net.minecraft.world.inventory.CraftingMenu || !menu.carried.isEmpty)) {
                        val lines = mc.font.split(tip, gui.guiWidth() - 24)
                        val x = gui.guiWidth() / 2
                        for ((i, line) in lines.withIndex()) {
                            val half = mc.font.width(line) / 2 + 5
                            val y = 5 + i * 11
                            gui.fill(x - half, y - 2, x + half, y + 9, 0xDF121A24.toInt())
                            gui.centeredText(mc.font, line, x, y, 0xFFA8F7DB.toInt())
                        }
                    }
                }
            }
        }
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("random-perks-bingo", "action_feedback")) { gui, _ ->
            val mc = Minecraft.getInstance()
            val p = mc.player ?: return@addLast
            if (mc.gui.screen() != null || p.isSpectator || !p.isAlive) return@addLast
            val x = gui.guiWidth() / 2
            val y = gui.guiHeight() / 2 + 17
            fun bar(at: Int, progress: Float, color: Int) {
                gui.fill(x - 21, at, x + 21, at + 3, 0x990B1220.toInt())
                gui.fill(x - 20, at + 1, x - 20 + (progress.coerceIn(0f, 1f) * 40).toInt(), at + 2, color)
            }
            val stun = CombatSkills.stunTicks(p)
            val taps = CrawlInput.progress()
            val count = FieldInput.lineCount()
            when {
                stun > 0 -> {
                    val tenths = (stun + 1) / 2
                    gui.centeredText(mc.font, Component.translatable("random-perks-bingo.balance.stun",
                        "${tenths / 10}.${tenths % 10}"), x, y, 0xFFFFD37E.toInt())
                    bar(y + 10, stun / CombatSkills.STUN.toFloat(), 0xFFFFB64B.toInt())
                }
                !PerkControls.allowed(p) -> return@addLast
                count != null -> gui.centeredText(mc.font, Component.translatable("random-perks-bingo.balance.line",
                    count), x, y, 0xFF88FCE0.toInt())
                taps >= 2 -> for (i in 0..3) gui.fill(x - 15 + 8 * i, y, x - 9 + 8 * i, y + 3,
                    if (i < taps) 0xFF87F9DB.toInt() else 0x9941505A.toInt())
                lastAxeTick > 0 -> bar(y, lastAxeTick / 20f,
                    if (lastAxeTick < 10) 0xFFE0AD64.toInt() else 0xFF85F9D4.toInt())
                p.isUsingItem && p.usedItemHand == InteractionHand.MAIN_HAND &&
                    MultitaskService.enabled(p) && MultitaskService.canStartOffhand(p) -> {
                    val ticks = p.ticksUsingItem
                    fun duration(stack: net.minecraft.world.item.ItemStack) = when {
                        stack.`is`(Items.BOW) -> 20
                        stack.`is`(Items.TRIDENT) -> 10
                        stack.`is`(Items.SHIELD) -> 5
                        stack.`is`(Items.CROSSBOW) -> net.minecraft.world.item.CrossbowItem.getChargeDuration(stack, p)
                        else -> stack.getUseDuration(p).coerceAtLeast(1)
                    }
                    bar(y, ticks.toFloat() / duration(p.useItem), 0xFF8DCFFF.toInt())
                    bar(y + 4, ticks.toFloat() / duration(p.offhandItem), 0xFF83F1BA.toInt())
                }
            }
        }
    }
}
