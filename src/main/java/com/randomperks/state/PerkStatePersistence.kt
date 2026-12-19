package com.randomperks.state

import com.randomperks.RandomPerksMod
import com.randomperks.game.PerkGrantService
import com.randomperks.game.PerkSession
import com.randomperks.hook.BingoCardAccess
import com.randomperks.lifecycle.BingoLifecycle
import com.randomperks.perk.PerkContext
import com.randomperks.perk.PerkRegistry
import com.randomperks.server.ServerHolder
import me.jfenn.bingo.api.BingoEvents
import me.jfenn.bingo.api.data.BingoGameStatus
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Path
import java.util.UUID

/** 服务端首 tick 根据 Bingo 的局号读档；结算期间保留状态，允许继续游戏。 */
object PerkStatePersistence {
    private const val FILE_NAME = "random-perks-bingo-perks.nbt"
    private const val CURRENT_VERSION = 2
    private const val AUTOSAVE_TICKS = 20 * 30
    private var file: PerkSaveFile? = null
    private var blockedGame: UUID? = null
    private var nextAutosaveTick = 0
    private var pendingRestoreCheck = false
    private val pendingApply = mutableSetOf<UUID>()

    fun register() {
        BingoEvents.INIT.register {
            file = null
            blockedGame = null
            pendingApply.clear()
            pendingRestoreCheck = true
        }
        BingoEvents.GAME_STARTED.register { event ->
            if (file?.gameId == event.id || blockedGame == event.id) return@register
            blockedGame = null
            pendingRestoreCheck = false
            pendingApply.clear()
            file = null
            val server = ServerHolder.server ?: return@register
            val path = statePath(server) ?: return@register
            runCatching {
                file = PerkSaveFile(path, event.id).also { it.startNew() }
                nextAutosaveTick = 0
            }.onFailure { RandomPerksMod.logger.error("[RandomPerks] cannot start save", it) }
        }
        BingoEvents.GAME_RESET.register {
            pendingRestoreCheck = false
            pendingApply.clear()
            runCatching { file?.finish() }.onFailure { RandomPerksMod.logger.warn("[RandomPerks] save cleanup failed", it) }
            file = null
        }
        ServerLifecycleEvents.SERVER_STOPPING.register { write(it) }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (pendingRestoreCheck) {
                pendingRestoreCheck = false
                restoreIfGameRunning(server)
            }
            if (file != null && server.tickCount >= nextAutosaveTick) {
                nextAutosaveTick = server.tickCount + AUTOSAVE_TICKS
                write(server)
            }
        }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
            val player = handler.player
            if (pendingApply.remove(player.uuid)) player.level().getServer().execute { applyPerks(player) }
        }
    }

    private fun write(server: MinecraftServer) {
        val save = file ?: return
        runCatching {
            save.save(encode(save.gameId, server.tickCount, PerkSession.isEnabled(), PerkStateManager.all()))
        }.onFailure { RandomPerksMod.logger.error("[RandomPerks] perk save failed", it) }
    }

    internal fun encode(gameId: UUID, tick: Int, enabled: Boolean, states: Collection<PlayerPerkState>): CompoundTag {
        val root = CompoundTag()
        root.putInt("version", CURRENT_VERSION)
        root.putString("game_id", gameId.toString())
        root.putBoolean("enabled", enabled)
        root.putLong("saved_at_tick", tick.toLong())
        val players = ListTag()
        for (state in states) {
            if (!state.hasSavedData()) continue
            val entry = CompoundTag()
            entry.putString("uuid", state.uuid.toString())

            val pending = ListTag()
            for (offer in state.pendingOffers) {
                val inner = ListTag()
                offer.forEach { inner.add(StringTag.valueOf(it)) }
                pending.add(inner)
            }
            entry.put("pending", pending)

            // 与 pending 一一对应的候选规则 (NORMAL / BLUE)
            val offerKinds = ListTag()
            state.pendingOfferKinds.forEach { offerKinds.add(StringTag.valueOf(it.name)) }
            entry.put("pendingOfferKinds", offerKinds)

            val owned = ListTag()
            state.ownedPerks.forEach { owned.add(StringTag.valueOf(it.id)) }
            entry.put("owned", owned)

            val used = ListTag()
            state.usedPerks.forEach { used.add(StringTag.valueOf(it)) }
            entry.put("used", used)

            // 普通机会与特质机会的获得顺序 (PERK 对应 pending 里的第 N 组)
            val order = ListTag()
            state.pendingOrder.forEach { order.add(StringTag.valueOf(it.name)) }
            entry.put("pendingOrder", order)

            val useCounts = CompoundTag()
            state.useCounts.forEach { (id, count) -> useCounts.putInt(id, count) }
            entry.put("useCounts", useCounts)

            val cooldowns = CompoundTag()
            state.cooldowns.forEach { (id, tick) -> cooldowns.putLong(id, tick) }
            entry.put("cooldowns", cooldowns)

            val memory = CompoundTag()
            state.memory.forEach { (key, value) -> memory.putString(key, value) }
            entry.put("memory", memory)

            players.add(entry)
        }
        root.put("players", players)

        return root
    }

    internal data class Snapshot(val enabled: Boolean, val players: Map<UUID, PlayerPerkState>)

    private fun restoreIfGameRunning(server: MinecraftServer) {
        val bingo = BingoCardAccess.current ?: return
        if (bingo.state.status !in setOf(BingoGameStatus.STARTING, BingoGameStatus.PLAYING, BingoGameStatus.POSTGAME)) return
        BingoCardAccess.restoreLineBaselines(bingo)
        val save = PerkSaveFile(statePath(server) ?: return, bingo.gameId)
        val data = try {
            save.load(server.tickCount)
        } catch (e: Exception) {
            blockedGame = bingo.gameId
            RandomPerksMod.logger.error("[RandomPerks] restore failed, preserving files and suspending writes for this round", e)
            return
        }
        file = save
        nextAutosaveTick = server.tickCount + AUTOSAVE_TICKS
        if (data == null) return
        // 验证全部玩家完成前不修改本局开关或任何玩家的状态。
        PerkSession.restoreRound(data.enabled)
        PerkStateManager.replaceAll(data.players)
        BingoLifecycle.onPerkStateRestored(bingo.gameId)
        pendingApply.addAll(data.players.keys)
        // 服务器刚启动, 通常没有在线玩家; 万一有, 直接补挂
        for (uuid in pendingApply.toList()) {
            val player = server.playerList.getPlayer(uuid) ?: continue
            pendingApply.remove(uuid)
            applyPerks(player)
        }
    }

    /**
     * 重挂词条效果。
     *
     * 永久修饰符由玩家存档恢复。重挂时同 ID 覆盖，并重算临时属性与流派联动。
     */
    private fun applyPerks(player: ServerPlayer) {
        val state = PerkStateManager.get(player.uuid) ?: return
        // 重连/重启后把待选数量重新告诉客户端 (普通词条 + 特质)
        PerkGrantService.notifyChoices(player)
        if (state.ownedPerks.isEmpty()) {
            PerkGrantService.syncAbilities(player)
            return
        }

        val ctx = PerkContext(player, state)
        for (perk in state.ownedPerks.toList()) {
            runCatching { perk.onRespawn(ctx) }
                .onFailure { RandomPerksMod.logger.warn("[RandomPerks] perk {} onRespawn failed after restore", perk.id, it) }
        }
        for (perk in state.ownedPerks.toList()) {
            runCatching { perk.onPerkListChanged(ctx) }
                .onFailure { RandomPerksMod.logger.warn("[RandomPerks] perk {} list-change failed after restore", perk.id, it) }
        }
        PerkGrantService.syncAbilities(player)
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private fun statePath(server: MinecraftServer): Path? = try {
        server.getWorldPath(LevelResource.ROOT).resolve(FILE_NAME)
    } catch (t: Throwable) {
        RandomPerksMod.logger.warn("[RandomPerks] could not resolve the save path", t)
        null
    }

    internal fun decode(root: CompoundTag, gameId: UUID, tick: Int): Snapshot {
        val version = root.getInt("version").orElseThrow()
        if (version !in 1..CURRENT_VERSION) throw IncompatibleSave("Unsupported perk version $version")
        if (version >= 2 || root.contains("game_id")) {
            val stored = UUID.fromString(root.getString("game_id").orElseThrow())
            if (stored != gameId) throw IncompatibleSave("Perks belong to $stored instead of $gameId")
        }
        val savedAt = if (version == 1) root.getLongOr("saved_at_tick", -1L) else root.getLong("saved_at_tick").orElseThrow()
        val players = linkedMapOf<UUID, PlayerPerkState>()
        for (entry in root.getList("players").orElseThrow()) {
            require(entry is CompoundTag)
            val uuid = UUID.fromString(entry.getString("uuid").orElseThrow())
            val state = PlayerPerkState(uuid)
            require(players.put(uuid, state) == null) { "Duplicate player $uuid" }
            fun strings(key: String): List<String> {
                if (version == 1 && !entry.contains(key)) return emptyList()
                return entry.getList(key).orElseThrow().map { (it as StringTag).asString().orElseThrow() }
            }
            // 旧候选保留槽位；已移除定义在下次打开时由 repairHead 按保底规则补位。
            for (group in entry.getList("pending").orElseThrow()) {
                require(group is ListTag && group.size in 1..3)
                state.pendingOffers.add(group.map { (it as StringTag).asString().orElseThrow() })
            }
            val kinds = strings("pendingOfferKinds").map(OfferKind::valueOf)
            if (version == 1 && kinds.isEmpty()) repeat(state.pendingOffers.size) { state.pendingOfferKinds.add(OfferKind.NORMAL) }
            else state.pendingOfferKinds.addAll(kinds)
            val order = strings("pendingOrder").map(ChoiceKind::valueOf)
            if (version == 1 && order.isEmpty()) repeat(state.pendingOffers.size) { state.pendingOrder.add(ChoiceKind.PERK) }
            else state.pendingOrder.addAll(order)
            if (version == 1) repeat(entry.getIntOr("pendingTraits", 0).coerceIn(0, 13)) { state.pendingOrder.add(ChoiceKind.TRAIT) }
            require(state.pendingOffers.size == state.pendingOfferKinds.size &&
                state.pendingOffers.size == state.pendingOrder.count { it == ChoiceKind.PERK })
            strings("owned").distinct().mapNotNullTo(state.ownedPerks, PerkRegistry::byId)
            state.usedPerks.addAll(strings("used") - PerkRegistry.RETIRED_ID)
            fun compound(key: String) = if (version == 1 && !entry.contains(key)) CompoundTag()
                else entry.getCompound(key).orElseThrow()
            val uses = compound("useCounts")
            for (id in uses.keySet() - PerkRegistry.RETIRED_ID) state.useCounts[id] = uses.getInt(id).orElseThrow()
            val cooldowns = compound("cooldowns")
            for (id in cooldowns.keySet() - PerkRegistry.RETIRED_ID) state.cooldowns[id] = cooldowns.getLong(id).orElseThrow()
            val memory = compound("memory")
            for (id in memory.keySet()) state.memory[id] = memory.getString(id).orElseThrow()
            state.rebaseTimers(savedAt, tick)
        }
        return Snapshot(root.getBoolean("enabled").orElseThrow(), players.filterValues { it.hasSavedData() })
    }
}
