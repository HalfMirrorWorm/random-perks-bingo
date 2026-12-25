package com.randomperks.client

import com.mojang.blaze3d.platform.InputConstants
import com.randomperks.client.net.ClientPerkNetworking
import com.randomperks.game.ClientPerkFlags
import com.randomperks.game.CrawlService
import com.randomperks.network.CrawlToggleC2S
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft

/** 相邻两次按下最多间隔半秒。长按产生的重复事件不计数。 */
class SneakTaps {
    private var down = false
    private var presses = 0
    private var lastPress = 0L

    fun update(pressed: Boolean, nowMillis: Long): Boolean {
        if (pressed == down) return false
        down = pressed
        if (!pressed) return false
        if (nowMillis - lastPress !in 0L..500L) presses = 0
        lastPress = nowMillis
        if (++presses < 4) return false
        presses = 0
        return true
    }

    fun progress(nowMillis: Long) = if (nowMillis - lastPress in 0..500) presses else 0

    fun reset() {
        down = false
        presses = 0
    }
}

object CrawlInput {
    private val taps = SneakTaps()
    internal fun progress() = taps.progress(System.nanoTime() / 1_000_000L)

    private fun acceptsInput(client: Minecraft): Boolean {
        val player = client.player ?: return false
        return client.isWindowActive && client.gui.screen() == null && CrawlService.canStart(player)
    }

    @JvmStatic
    fun onKey(key: InputConstants.Key, down: Boolean) {
        if (!ClientPerkNetworking.hasPerk(CrawlService.PERK_ID)) return
        val client = Minecraft.getInstance()
        if (!client.options.keyShift.matches(key)) return
        if (!acceptsInput(client)) {
            taps.reset()
            return
        }
        if (taps.update(down, System.nanoTime() / 1_000_000L) && ClientPlayNetworking.canSend(CrawlToggleC2S.ID)) {
            ClientPlayNetworking.send(CrawlToggleC2S())
        }
    }

    fun tick(client: Minecraft) {
        if (ClientPerkNetworking.hasPerk(CrawlService.PERK_ID) && !acceptsInput(client)) taps.reset()
    }

    fun reset() {
        taps.reset()
        ClientPerkFlags.crawlingPlayer = null
    }
}
