package com.randomperks.recap

import com.randomperks.game.RewindService
import com.randomperks.network.PerkNetworking
import com.randomperks.server.ServerHolder
import kotlinx.serialization.json.Json
import me.jfenn.bingo.api.BingoEvents
import me.jfenn.bingo.api.data.BingoGameStatus
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.storage.LevelResource
import java.util.UUID

/** 连接 Bingo 的对局事件和大厅的「上局回顾」。 */
object RecapService {
    private var recorder: RecapRecorder? = null

    fun register() {
        BingoEvents.INIT.register { api ->
            val world = api.server.getWorldPath(LevelResource.ROOT)
            recorder = RecapRecorder(
                FabricLoader.getInstance().configDir.resolve("random-perks-bingo-recap.json"),
                world.resolve("random-perks-bingo-recap-active.json"),
            )
            // 重启时 PLAYING → PLAYING 不触发 GAME_STARTED。结算中的对局等玩家选「继续游戏」。
            if (api.game.status == BingoGameStatus.PLAYING) {
                startRecording(api.game.id, api.server.tickCount)
            }
        }
        BingoEvents.GAME_STARTED.register { event ->
            startRecording(event.id, ServerHolder.server?.tickCount ?: 0)
        }
        BingoEvents.GAME_ENDED.register { event -> recorder?.finish(event.id.toString()) }
        BingoEvents.GAME_RESET.register { recorder?.reset() }
        ServerTickEvents.END_SERVER_TICK.register { server -> recorder?.tick(server.tickCount) }
        ServerLifecycleEvents.SERVER_STOPPING.register { recorder?.saveProgress() }
        BingoEvents.CLOSE.register { recorder = null }
    }

    private fun startRecording(id: UUID, tick: Int) {
        val state = RewindService.currentBingoState()
        val teams = state?.teams?.values.orEmpty().map { team ->
            val name = runCatching { team.name.value.string }.getOrDefault(team.id)
            val color = runCatching {
                val rgb = team.textColor.colorValue
                if (rgb == null) 0xFFFFFF else 0xFF000000.toInt() or rgb
            }.getOrDefault(0xFFFFFF)
            RecapTeam(team.id, name, color)
        }
        // 续局的第一个计时 tick 前，Bingo 只在 timeAdjustment 中保留上一段用时。
        val elapsed = state?.ingameDuration() ?: state?.timeAdjustment
        recorder?.start(id.toString(), teams, elapsed?.toMillis() ?: 0L, tick)
    }

    fun recordCapture(teamId: String, playerUuid: UUID?, playerName: String?, objectiveName: String) {
        recorder?.recordCapture(teamId, playerUuid?.toString().orEmpty(), playerName.orEmpty(), objectiveName)
    }

    fun recordPerkPick(player: ServerPlayer, perkId: String) {
        recorder?.recordPick(player.uuid.toString(), player.name.string, player.team?.name.orEmpty(), perkId)
    }

    fun recordUse(uuid: UUID, perkId: String) {
        val current = recorder ?: return
        val player = ServerHolder.server?.playerList?.getPlayer(uuid) ?: return
        current.recordActivity(uuid.toString(), player.name.string, player.team?.name.orEmpty(), perkId, false)
    }

    fun recordTrigger(player: ServerPlayer, perkId: String) {
        recorder?.recordActivity(player.uuid.toString(), player.name.string, player.team?.name.orEmpty(), perkId, true)
    }

    fun openFor(player: ServerPlayer) {
        val payload = lastRecap() ?: RecapData()
        PerkNetworking.sendRecap(player, Json.encodeToString(RecapData.serializer(), payload))
    }

    fun lastRecap(): RecapData? = recorder?.last
}
