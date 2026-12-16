package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.hook.BingoCardAccess
import com.randomperks.lifecycle.BingoLifecycle
import com.randomperks.perk.PerkContext
import com.randomperks.perk.PerkRegistry
import com.randomperks.server.ServerHolder
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import me.jfenn.bingo.api.BingoEvents
import me.jfenn.bingo.api.IBingoApi
import me.jfenn.bingo.api.data.BingoGameStatus
import me.jfenn.bingo.api.state.GameState
import me.jfenn.bingo.common.card.objective.BingoObjectiveCapture
import me.jfenn.bingo.common.state.BingoState
import me.jfenn.bingo.common.team.BingoTeamKey
import me.jfenn.bingo.common.team.TeamCompletedCard
import me.jfenn.bingo.common.team.TeamScore
import me.jfenn.bingo.common.team.TeamState
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerBlockEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.monster.ElderGuardian
import net.minecraft.world.entity.monster.warden.Warden
import net.minecraft.world.entity.TamableAnimal
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader
import net.minecraft.world.Container
import net.minecraft.nbt.CompoundTag
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.storage.TagValueInput
import net.minecraft.world.level.storage.TagValueOutput
import net.minecraft.network.chat.Component
import net.minecraft.util.ProblemReporter
import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

/**
 * 「逆转时间」的数据层: **检查点 + 变更日志** 的伪回溯。
 *
 * <h2>记录</h2>
 * 开局或重启恢复后，等非旁观玩家在线时记录首个检查点，之后每 10 分钟更新一次。检查点包含:
 * <ul>
 *   <li>Bingo 进度 (只拷贝会变的字段, 不序列化整份状态)</li>
 *   <li>每名在线玩家的完整 NBT (背包/生命/饥饿/效果/经验/位置)</li>
 *   <li>所有已加载容器方块实体的 NBT (箱子/桶/熔炉/潜影盒...)</li>
 *   <li>重要生物 (Boss、带名字、已驯服/拴绳、村民/流浪商人) 的 NBT</li>
 *   <li>所有玩家词条状态</li>
 * </ul>
 * 检查点之后, 用 mixin 记录每个坐标**第一次**被写入前的方块状态 (变更日志)。
 * 因此常态开销就是一次 HashMap 查找, 不需要周期性全量扫描。
 *
 * <h2>回溯</h2>
 * 回到最近一次检查点:
 * <ol>
 *   <li>按日志把方块写回去 (分帧, 每 tick 一批, 避免一次性卡死)</li>
 *   <li>恢复容器内容</li>
 *   <li>恢复玩家 NBT (含位置), 并同步给客户端</li>
 *   <li>恢复仍存活的重要生物</li>
 *   <li>恢复 Bingo 进度与词条, 重挂词条效果</li>
 * </ol>
 * 这是"伪回溯": 新生成的区块、记录上限之外的方块、离线玩家、已死亡的重要生物
 * 都不会被还原。
 */
object RewindService {

    /** 触发后到真正回溯的倒计时 */
    private const val COUNTDOWN_TICKS = 20 * 10

    /** 方块变更日志上限, 超过后停止记录并标记为不完整 */
    private const val MAX_BLOCK_EDITS = 250_000

    /** 每个 tick 还原多少方块 (控制单 tick 卡顿) */
    private const val BLOCKS_PER_TICK = 1_500

    /**
     * 还原方块: 通知客户端 + 跳过掉落/邻居更新/方块加入回调/方块实体替换回调,
     * 避免连锁反应, 也避免把"回溯后不该存在的容器"里的东西撒出来。
     */
    private const val RESTORE_FLAGS =
        Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE or Block.UPDATE_SUPPRESS_DROPS or
            Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS or Block.UPDATE_SKIP_ON_PLACE

    // ------------------------------------------------------------------
    // checkpoint model
    // ------------------------------------------------------------------

    private class Checkpoint(
        val time: Long,
        val ticks: Int,
        val progress: ProgressSnapshot,
        val perks: List<PerkSnapshot>,
        val players: List<PlayerSnapshot>,
        val containers: List<ContainerSnapshot>,
        val entities: List<EntitySnapshot>,
        /** 检查点存在时场上已有的掉落物/经验球; 回溯时不在这个集合里的都要清掉 */
        val looseEntities: Set<UUID>,
    )

    private class ProgressSnapshot(
        val gameState: GameState,
        val endedAt: Instant?,
        val timeOffline: Duration,
        val timeAdjustment: Duration,
        val isForfeit: Boolean,
        val teams: Map<String, TeamSnapshot>,
        val cards: Map<UUID, CardSnapshot>,
    )

    private class TeamSnapshot(
        val state: TeamState,
        val currentScore: TeamScore,
        val persistentScore: TeamScore,
        val completedCards: List<TeamCompletedCard>,
    )

    private class CardSnapshot(
        val ticks: Int,
        val nextCardId: UUID?,
        val objectives: Map<String, ObjectiveSnapshot>,
    )

    private class ObjectiveSnapshot(
        val teamsSeen: Set<BingoTeamKey>,
        val teamsAchieved: Map<BingoTeamKey, Instant>,
        val teamsLost: Map<BingoTeamKey, Instant>,
        val teamsOnceAchieved: Set<BingoTeamKey>,
        val players: Map<UUID, BingoObjectiveCapture>,
        val playersHolding: Map<UUID, BingoObjectiveCapture>,
        val teamsProgress: Map<BingoTeamKey, Float>,
    )

    private class PerkSnapshot(
        val uuid: UUID,
        val pendingOffers: List<List<String>>,
        val pendingOfferKinds: List<com.randomperks.state.OfferKind>,
        val pendingOrder: List<com.randomperks.state.ChoiceKind>,
        val owned: List<String>,
        val used: Set<String>,
        val useCounts: Map<String, Int>,
        val cooldowns: Map<String, Long>,
        val memory: Map<String, String>,
    )

    private class PlayerSnapshot(
        val uuid: UUID,
        val dimension: ResourceKey<Level>,
        val nbt: CompoundTag,
    )

    private class ContainerSnapshot(
        val dimension: ResourceKey<Level>,
        val pos: Long,
        val type: BlockEntityType<*>,
        val nbt: CompoundTag,
    )

    private class EntitySnapshot(
        val dimension: ResourceKey<Level>,
        val uuid: UUID,
        val type: EntityType<*>,
        val nbt: CompoundTag,
    )

    private class BlockEdit(
        val dimension: ResourceKey<Level>,
        val pos: Long,
        val previous: BlockState,
    )

    private class PendingRewind(val uuid: UUID, val perkId: String, val executeAtTick: Int)

    private class RestoreJob(
        val checkpoint: Checkpoint,
        val activatedBy: UUID,
        val perkId: String,
        val minutes: Int,
        /** 按游戏 tick 计算的回溯时长 (毫秒), 服务器暂停的时间不算 */
        val rewindMillis: Long,
        val edits: List<BlockEdit>,
        val truncated: Boolean,
    ) {
        var index = 0
    }

    // ------------------------------------------------------------------
    // state
    // ------------------------------------------------------------------

    private val loadedBlockEntities: MutableSet<BlockEntity> =
        Collections.newSetFromMap(IdentityHashMap())

    /** dimension -> (packed pos -> 该坐标在检查点时的方块状态) */
    private val blockEdits = HashMap<ResourceKey<Level>, HashMap<Long, BlockState>>()
    private var blockEditCount = 0
    private var journalTruncated = false

    private var checkpoint: Checkpoint? = null
    private var restoreJob: RestoreJob? = null
    private val pendingReapply = mutableSetOf<UUID>()

    @Volatile
    private var bingoState: BingoState? = null

    private val schedule = RewindCheckpointSchedule()

    @Volatile
    private var restoring = false

    private var pending: PendingRewind? = null

    val isCapturing: Boolean get() = schedule.capturing
    val canBegin: Boolean
        get() = isCapturing && checkpoint != null && !restoring && pending == null && ServerHolder.server != null

    /** 当前 Bingo 状态 (BingoEvents.INIT 时反射拿到); 供持久化层判断"存档里是否还有一局在打" */
    fun currentBingoState(): BingoState? = bingoState

    fun register() {
        BingoEvents.INIT.register { api -> captureBingoState(api) }

        ServerBlockEntityEvents.BLOCK_ENTITY_LOAD.register { be, _ -> loadedBlockEntities.add(be) }
        ServerBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register { be, _ -> loadedBlockEntities.remove(be) }

        ServerTickEvents.END_SERVER_TICK.register { server -> tick(server) }

        ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
            val uuid = handler.player.uuid
            if (pendingReapply.remove(uuid)) {
                handler.player.level().getServer().execute {
                    val state = PerkStateManager.get(uuid) ?: return@execute
                    applyPerks(handler.player, state)
                }
            }
        }
    }

    /** 服务器关闭: 清掉跨对局的缓存 */
    fun shutdown() {
        stopGame()
        bingoState = null
        loadedBlockEntities.clear()
    }

    private fun captureBingoState(api: IBingoApi) {
        try {
            var type: Class<*>? = api.javaClass
            while (type != null && type != Any::class.java) {
                val field = type.declaredFields.firstOrNull { it.name == "state" }
                if (field != null) {
                    field.isAccessible = true
                    bingoState = field.get(api) as? BingoState
                    if (bingoState != null) {
                        RandomPerksMod.logger.info("[Rewind] captured the Bingo state")
                    }
                    return
                }
                type = type.superclass
            }
            RandomPerksMod.logger.warn("[Rewind] could not locate the Bingo state field")
        } catch (t: Throwable) {
            RandomPerksMod.logger.warn("[Rewind] failed to capture the Bingo state", t)
        }
    }

    // ------------------------------------------------------------------
    // lifecycle
    // ------------------------------------------------------------------

    /** 只安排恢复。首个检查点延至词条读档完成且有玩家在线的 tick 末。 */
    fun afterRestart(status: BingoGameStatus) {
        schedule.afterRestart(status)
    }

    fun startGame() {
        val server = ServerHolder.server ?: return
        clearCaptureData()
        pendingReapply.clear()
        pending = null
        restoring = false
        restoreJob = null
        schedule.waitForFirstCheckpoint()
        schedule.tick(server.tickCount) { takeCheckpoint(server) }
    }

    /**
     * 对局结束但玩家可能选择"继续游戏": 暂停记录, **保留**当前检查点和已捕获的方块变更。
     * 不调用 [stopGame], 否则继续游戏后「逆转时间」就没有可回溯的检查点了。
     */
    fun pauseGame() {
        schedule.stop()
        pending = null
    }

    /** 从结算界面继续游戏: 恢复检查点记录, 不重置已有的检查点 */
    fun resumeGame() {
        val server = ServerHolder.server ?: return
        if (checkpoint == null) {
            // 服务器重启后检查点只在内存里, 已经没了; 重新开始记录,
            // 让「逆转时间」在继续游戏后仍然可用 (只是无法回到重启前)。
            startGame()
            return
        }
        schedule.resume(server.tickCount)
        restoring = false
        pending = null
    }

    fun stopGame() {
        schedule.stop()
        restoring = false
        pending = null
        restoreJob = null
        pendingReapply.clear()
        clearCaptureData()
    }

    fun unavailableMessage(): Component = Component.translatableWithFallback(
        "random-perks-bingo.message.rewind_unavailable",
        "【逆转时间】当前无法回溯，请稍后重试。",
    )

    /** 获得「逆转时间」时启动倒计时。 */
    fun begin(player: ServerPlayer, perkId: String) {
        val server = ServerHolder.server ?: return
        if (!canBegin) {
            player.sendSystemMessage(unavailableMessage(), true)
            return
        }
        pending = PendingRewind(player.uuid, perkId, server.tickCount + COUNTDOWN_TICKS)
        broadcast(server, "【逆转时间】10 秒后，本局将回到最近一次记录点……")
    }

    private fun tick(server: MinecraftServer) {
        val job = restoreJob
        if (job != null) {
            stepRestore(server, job)
            return
        }

        val current = pending
        if (current != null) {
            if (!isCapturing) {
                pending = null
            } else {
                val remaining = current.executeAtTick - server.tickCount
                if (remaining <= 0) {
                    pending = null
                    execute(server, current)
                } else if (remaining % 20 == 0) {
                    broadcast(server, "【逆转时间】${remaining / 20} 秒…", overlay = true)
                }
            }
        }

        // 倒计时期间不刷新检查点, 否则恰好跨过记录点时触发会几乎不退
        if (pending == null) schedule.tick(server.tickCount) { takeCheckpoint(server) }
    }

    // ------------------------------------------------------------------
    // block journal (called from the mixin)
    // ------------------------------------------------------------------

    fun shouldRecordBlockChange(): Boolean = isCapturing && !restoring && !journalTruncated

    fun recordBlockChange(world: ServerLevel, pos: BlockPos, previous: BlockState) {
        val edits = blockEdits.getOrPut(world.dimension()) { HashMap() }
        // 同一坐标只保留间隔内第一次变更前的状态
        if (edits.putIfAbsent(pos.asLong(), previous) == null) {
            blockEditCount++
            if (blockEditCount > MAX_BLOCK_EDITS) {
                journalTruncated = true
                RandomPerksMod.logger.warn(
                    "[Rewind] block journal reached the {} entry cap; later changes will not be recorded",
                    MAX_BLOCK_EDITS,
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // checkpoint capture
    // ------------------------------------------------------------------

    private fun takeCheckpoint(server: MinecraftServer): Boolean {
        val live = bingoState ?: return false
        if (server.playerList.players.none { !it.isSpectator }) return false
        val players = capturePlayers(server)
        if (players.none { server.playerList.getPlayer(it.uuid)?.isSpectator == false }) return false
        val now = System.currentTimeMillis()
        checkpoint = Checkpoint(
            time = now,
            ticks = server.tickCount,
            progress = captureProgress(live),
            perks = capturePerks(),
            players = players,
            containers = captureContainers(),
            entities = captureEntities(server),
            looseEntities = captureLooseEntities(server),
        )
        // 检查点数据已经拿到, 从这里开始记录下一段间隔的方块变更
        blockEdits.clear()
        blockEditCount = 0
        journalTruncated = false
        RandomPerksMod.logger.info("[Rewind] checkpoint stored")
        return true
    }

    private fun captureProgress(live: BingoState) = ProgressSnapshot(
        gameState = live.state,
        endedAt = live.endedAt,
        timeOffline = live.timeOffline,
        timeAdjustment = live.timeAdjustment,
        isForfeit = live.isForfeit,
        teams = live.teams.values.associate { team ->
            team.id to TeamSnapshot(
                state = team.state,
                currentScore = team.currentScore,
                persistentScore = team.persistentScore,
                // TeamCompletedCard 是不可变 data class, 直接共享引用即可
                completedCards = team.completedCards.toList(),
            )
        },
        cards = live.cards.associate { card ->
            card.id to CardSnapshot(
                ticks = card.ticks,
                nextCardId = card.nextCardId,
                objectives = card.objectives.mapValues { (_, objective) ->
                    ObjectiveSnapshot(
                        teamsSeen = objective.teamsSeen.toSet(),
                        teamsAchieved = objective.teamsAchieved.toMap(),
                        teamsLost = objective.teamsLost.toMap(),
                        teamsOnceAchieved = objective.teamsOnceAchieved.toSet(),
                        players = objective.players.toMap(),
                        playersHolding = objective.playersHolding.toMap(),
                        teamsProgress = objective.teamsProgress.toMap(),
                    )
                },
            )
        },
    )

    private fun capturePerks(): List<PerkSnapshot> = PerkStateManager.all().map { state ->
        PerkSnapshot(
            uuid = state.uuid,
            pendingOffers = state.pendingOffers.map { it.toList() },
            pendingOfferKinds = state.pendingOfferKinds.toList(),
            pendingOrder = state.pendingOrder.toList(),
            owned = state.ownedPerks.map { it.id },
            used = state.usedPerks.toSet(),
            useCounts = state.useCounts.toMap(),
            cooldowns = state.cooldowns.toMap(),
            memory = state.memory.toMap(),
        )
    }

    private fun capturePlayers(server: MinecraftServer): List<PlayerSnapshot> =
        server.playerList.players.mapNotNull { player ->
            try {
                val view = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, server.registryAccess())
                player.saveWithoutId(view)
                PlayerSnapshot(player.uuid, player.level().dimension(), view.buildResult())
            } catch (t: Throwable) {
                RandomPerksMod.logger.warn("[Rewind] failed to snapshot player {}", player.name.string, t)
                null
            }
        }

    private fun captureContainers(): List<ContainerSnapshot> {
        val result = ArrayList<ContainerSnapshot>()
        for (be in loadedBlockEntities.toList()) {
            if (be.isRemoved) continue
            if (be !is Container) continue
            val world = be.getLevel() as? ServerLevel ?: continue
            val nbt = try {
                be.saveWithoutMetadata(world.registryAccess())
            } catch (t: Throwable) {
                RandomPerksMod.logger.warn("[Rewind] failed to snapshot container at {}", be.blockPos, t)
                continue
            }
            result.add(ContainerSnapshot(world.dimension(), be.blockPos.asLong(), be.type, nbt))
        }
        return result
    }

    private fun captureEntities(server: MinecraftServer): List<EntitySnapshot> {
        val result = ArrayList<EntitySnapshot>()
        for (world in server.allLevels) {
            for (entity in world.getAllEntities()) {
                if (!isImportant(entity)) continue
                val nbt = try {
                    val view = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, server.registryAccess())
                    entity.saveWithoutId(view)
                    view.buildResult()
                } catch (t: Throwable) {
                    RandomPerksMod.logger.warn("[Rewind] failed to snapshot entity {} at {}", entity.uuid, entity.position(), t)
                    continue
                }
                result.add(EntitySnapshot(world.dimension(), entity.uuid, entity.type, nbt))
            }
        }
        return result
    }

    /** 检查点时场上已有的掉落物与经验球 */
    private fun captureLooseEntities(server: MinecraftServer): Set<UUID> {
        val result = HashSet<UUID>()
        for (world in server.allLevels) {
            for (entity in world.getAllEntities()) {
                if (entity is ItemEntity || entity is ExperienceOrb) {
                    result.add(entity.uuid)
                }
            }
        }
        return result
    }

    private fun isImportant(entity: Entity): Boolean {
        if (entity is ServerPlayer) return false
        if (entity is EnderDragon || entity is WitherBoss ||
            entity is Warden || entity is ElderGuardian
        ) {
            return true
        }
        if (entity is Villager || entity is WanderingTrader) return true
        if (entity.hasCustomName()) return true
        if (entity is TamableAnimal && entity.isTame) return true
        if (entity is Leashable && entity.isLeashed) return true
        return false
    }

    // ------------------------------------------------------------------
    // rewind
    // ------------------------------------------------------------------

    private fun execute(server: MinecraftServer, request: PendingRewind) {
        val snap = checkpoint
        if (snap == null) {
            broadcast(server, "【逆转时间】没有可用的记录点。")
            return
        }

        val edits = flattenBlockEdits()
        val truncated = journalTruncated
        blockEdits.clear()
        blockEditCount = 0

        schedule.stop()
        restoring = true

        // 显示用游戏 tick (暂停的墙钟时间不算 "几分钟前");
        // 但 bingo 的计时器是从墙钟推导的 (暂停时间记在 timeOffline), 所以时间补偿要按墙钟退。
        val elapsedTicks = (server.tickCount - snap.ticks).coerceAtLeast(0)
        val minutes = elapsedTicks / 1200
        val rewindMillis = (System.currentTimeMillis() - snap.time).coerceAtLeast(0L)
        restoreJob = RestoreJob(snap, request.uuid, request.perkId, minutes, rewindMillis, edits, truncated)
        broadcast(server, "【逆转时间】时间开始倒流……")
        RandomPerksMod.logger.info(
            "[Rewind] rewinding to checkpoint {} min ago ({} block edits, truncated={})",
            minutes, edits.size, truncated,
        )
    }

    private fun flattenBlockEdits(): List<BlockEdit> {
        val edits = ArrayList<BlockEdit>(blockEditCount)
        for ((dimension, map) in blockEdits) {
            for ((pos, state) in map) {
                edits.add(BlockEdit(dimension, pos, state))
            }
        }
        return edits
    }

    private fun stepRestore(server: MinecraftServer, job: RestoreJob) {
        var processed = 0
        while (job.index < job.edits.size && processed < BLOCKS_PER_TICK) {
            val edit = job.edits[job.index++]
            processed++
            val world = server.getLevel(edit.dimension) ?: continue
            try {
                world.setBlock(BlockPos.of(edit.pos), edit.previous, RESTORE_FLAGS, 0)
            } catch (t: Throwable) {
                RandomPerksMod.logger.warn("[Rewind] failed to restore block at {}", BlockPos.of(edit.pos), t)
            }
        }

        if (job.index >= job.edits.size) {
            restoreJob = null
            finishRestore(server, job)
        }
    }

    private fun finishRestore(server: MinecraftServer, job: RestoreJob) {
        try {
            // 顺序很重要: clearAllPerkState 会走 onRemove, 有些词条 (深海之息/古拉鲨鱼) 会清玩家身上的
            // 药水效果。先恢复词条状态再装回玩家 NBT, 检查点里的药水才不会被"移除词条"那一步清掉。
            restoreProgress(job.checkpoint, job.rewindMillis)
            restorePerks(server, job.checkpoint, job.activatedBy, job.perkId)
            restorePlayers(server, job.checkpoint)
            restoreContainers(server, job.checkpoint)
            restoreEntities(server, job.checkpoint)
            discardLooseEntitiesSince(server, job.checkpoint)
            reapplyPerks(server)

            val suffix = if (job.truncated) "（方块变更记录达到上限，部分方块未能还原）" else ""
            broadcast(server, "【逆转时间】本局已回到 ${job.minutes} 分钟前的记录点。$suffix")
            RandomPerksMod.logger.info("[Rewind] rewind finished ({} min back)", job.minutes)
        } catch (t: Throwable) {
            RandomPerksMod.logger.error("[Rewind] rewind failed", t)
            broadcast(server, "【逆转时间】回溯过程中出现异常，已尽量恢复。")
        } finally {
            restoring = false
            pending = null
            clearCaptureData()
        }
    }

    private fun restoreProgress(snap: Checkpoint, rewindMillis: Long) {
        val live = bingoState ?: return
        val progress = snap.progress

        live.state = progress.gameState
        live.endedAt = progress.endedAt
        live.timeOffline = progress.timeOffline
        // 计时 = (updatedAt - startedAt) + timeAdjustment - timeOffline
        // 把回溯掉的那段时间从 timeAdjustment 里减掉, 剩余时间才会跟着后退
        live.timeAdjustment = progress.timeAdjustment.minusMillis(rewindMillis.coerceAtLeast(0L))
        live.isForfeit = progress.isForfeit
        live.updatedAt = Instant.now()

        // 队伍: 恢复分数、进行状态与已完成卡片; 队伍成员与地图缓存保持当前值
        for (team in live.teams.values) {
            val saved = progress.teams[team.id] ?: continue
            team.currentScore = saved.currentScore
            team.persistentScore = saved.persistentScore
            team.state = saved.state

            team.completedCards.clear()
            team.completedCards.addAll(saved.completedCards)
        }

        // 卡片: 恢复重掷计数与每个格子的进度 (显示数据/图标保持当前值)
        for (card in live.cards) {
            val saved = progress.cards[card.id] ?: continue
            card.ticks = saved.ticks
            card.nextCardId = saved.nextCardId

            for ((objectiveId, objective) in card.objectives) {
                val objectiveSaved = saved.objectives[objectiveId] ?: continue
                objective.teamsSeen = objectiveSaved.teamsSeen.toMutableSet()
                objective.teamsAchieved = objectiveSaved.teamsAchieved.toMutableMap()
                objective.teamsLost = objectiveSaved.teamsLost.toMutableMap()
                objective.teamsOnceAchieved.clear()
                objective.teamsOnceAchieved.addAll(objectiveSaved.teamsOnceAchieved)
                objective.players = objectiveSaved.players.toMutableMap()
                objective.playersHolding = objectiveSaved.playersHolding.toMutableMap()
                objective.teamsProgress = objectiveSaved.teamsProgress.toMutableMap()
            }
        }
    }

    private fun restoreContainers(server: MinecraftServer, snap: Checkpoint) {
        var missing = 0
        for (container in snap.containers) {
            val world = server.getLevel(container.dimension) ?: continue
            val pos = BlockPos.of(container.pos)
            // 区块没加载就拿不到方块实体。检查点只记录了当时已加载的容器, 数量有限,
            // 这里直接同步加载回来, 否则"容器物品会被还原"的承诺在跨区块时失效。
            world.getChunk(pos.x shr 4, pos.z shr 4)
            val be = world.getBlockEntity(pos)
            if (be == null || be.type != container.type) {
                // 方块已被别的东西取代 —— 伪回溯允许跳过
                missing++
                continue
            }
            try {
                be.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, server.registryAccess(), container.nbt))
                be.setChanged()
                world.sendBlockUpdated(pos, be.blockState, be.blockState, Block.UPDATE_CLIENTS)
            } catch (t: Throwable) {
                RandomPerksMod.logger.warn("[Rewind] failed to restore container at {}", pos, t)
            }
        }
        if (missing > 0) {
            RandomPerksMod.logger.info("[Rewind] skipped {} container(s) that were not loaded", missing)
        }
    }

    private fun restorePlayers(server: MinecraftServer, snap: Checkpoint) {
        for (saved in snap.players) {
            val player = server.playerList.getPlayer(saved.uuid) ?: continue
            try {
                player.closeContainer()
                // 先走正常移除流程, 把客户端身上的旧效果清掉 (会发 RemoveEntityStatusEffect 包)
                for (effect in player.activeEffects.toList()) {
                    player.removeEffect(effect.effect)
                }
                player.load(TagValueInput.create(ProblemReporter.DISCARDING, server.registryAccess(), saved.nbt))

                val world = server.getLevel(saved.dimension) ?: player.level()
                player.stopRiding()
                player.teleportTo(world, player.x, player.y, player.z, emptySet(), player.yRot, player.xRot, false)
                player.resetSentInfo()
                player.inventoryMenu.sendAllDataToRemote()
                if (player.containerMenu !== player.inventoryMenu) {
                    player.containerMenu.sendAllDataToRemote()
                }
                player.onUpdateAbilities()
                // readData 直接改了 activeStatusEffects, 需要手动把恢复后的效果推给客户端
                server.playerList.sendActivePlayerEffects(player)
            } catch (t: Throwable) {
                RandomPerksMod.logger.warn("[Rewind] failed to restore player {}", player.name.string, t)
            }
        }
    }

    private fun restoreEntities(server: MinecraftServer, snap: Checkpoint) {
        var missing = 0
        for (saved in snap.entities) {
            val world = server.getLevel(saved.dimension) ?: continue
            val entity = world.getEntity(saved.uuid)
            if (entity == null || entity.type != saved.type) {
                // 已死亡/未加载/被替换: 按约定不复活
                missing++
                continue
            }
            try {
                entity.load(TagValueInput.create(ProblemReporter.DISCARDING, server.registryAccess(), saved.nbt))
            } catch (t: Throwable) {
                RandomPerksMod.logger.warn("[Rewind] failed to restore entity {}", saved.uuid, t)
            }
        }
        if (missing > 0) {
            RandomPerksMod.logger.info("[Rewind] skipped {} important entities that are gone", missing)
        }
    }

    /** 清掉这段时间新生成的掉落物与经验球, 否则回溯后地上的东西还在 */
    private fun discardLooseEntitiesSince(server: MinecraftServer, snap: Checkpoint) {
        var removed = 0
        for (world in server.allLevels) {
            for (entity in world.getAllEntities().toList()) {
                if (entity !is ItemEntity && entity !is ExperienceOrb) continue
                if (snap.looseEntities.contains(entity.uuid)) continue
                entity.discard()
                removed++
            }
        }
        if (removed > 0) {
            RandomPerksMod.logger.info("[Rewind] discarded {} loose entities created after the checkpoint", removed)
        }
    }

    // ------------------------------------------------------------------
    // perk state
    // ------------------------------------------------------------------

    private fun restorePerks(
        server: MinecraftServer,
        snap: Checkpoint,
        activatorUuid: UUID,
        perkId: String,
    ) {
        BingoLifecycle.clearAllPerkState()
        // restoreProgress 已还原棋盘，清空旧词条后再同步，否则基准会被一并清掉。
        bingoState?.let { BingoCardAccess.restoreLineBaselines(it) }

        for (entry in snap.perks) {
            val state = PerkStateManager.getOrCreate(entry.uuid)
            state.pendingOffers.clear()
            state.pendingOfferKinds.clear()
            state.pendingOrder.clear()
            state.ownedPerks.clear()
            state.usedPerks.clear()
            state.useCounts.clear()
            state.cooldowns.clear()
            state.memory.clear()

            state.pendingOffers.addAll(entry.pendingOffers.map { it.toList() })
            state.pendingOfferKinds.addAll(entry.pendingOfferKinds)
            state.pendingOrder.addAll(entry.pendingOrder)
            state.ownedPerks.addAll(entry.owned.mapNotNull { PerkRegistry.byId(it) })
            state.usedPerks.addAll(entry.used)
            state.useCounts.putAll(entry.useCounts)
            state.cooldowns.putAll(entry.cooldowns)
            state.memory.putAll(entry.memory)
            // 统计已包含回溯前的选择，恢复的机会再次展示时形成新样本。
            state.clearDisplay()
        }

        // The rewind perk itself is not undone: it stays owned and marked as used.
        val activatorState = PerkStateManager.getOrCreate(activatorUuid)
        val rewindPerk = PerkRegistry.byId(perkId)
        if (rewindPerk != null) {
            if (activatorState.ownedPerks.none { it.id == rewindPerk.id }) {
                activatorState.ownedPerks.add(rewindPerk)
            }
            activatorState.usedPerks.add(rewindPerk.id)
        }
        // 效果重挂放到玩家 NBT 恢复之后 (finishRestore 里), 否则会被检查点数据覆盖
    }

    private fun reapplyPerks(server: MinecraftServer) {
        pendingReapply.clear()
        for (state in PerkStateManager.all()) {
            val player = server.playerList.getPlayer(state.uuid)
            if (player == null) {
                pendingReapply.add(state.uuid)
                continue
            }
            applyPerks(player, state)
        }
    }

    private fun applyPerks(player: ServerPlayer, state: PlayerPerkState) {
        val context = PerkContext(player, state)
        for (perk in state.ownedPerks.toList()) {
            runCatching { perk.onRespawn(context) }
                .onFailure { RandomPerksMod.logger.warn("[Rewind] perk {} onRespawn failed", perk.id, it) }
        }
        for (perk in state.ownedPerks.toList()) {
            runCatching { perk.onPerkListChanged(context) }
                .onFailure { RandomPerksMod.logger.warn("[Rewind] perk {} list-change failed", perk.id, it) }
        }
        PerkGrantService.syncAbilities(player)
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private fun clearCaptureData() {
        checkpoint = null
        blockEdits.clear()
        blockEditCount = 0
        journalTruncated = false
    }

    private fun broadcast(server: MinecraftServer, text: String, overlay: Boolean = false) {
        for (player in server.playerList.players) {
            player.sendSystemMessage(Component.literal(text), overlay)
        }
    }
}
