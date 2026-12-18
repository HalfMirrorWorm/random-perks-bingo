package com.randomperks.recap

import com.randomperks.RandomPerksMod
import kotlinx.serialization.json.Json
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** 一个世界的一次服务端会话。进行中的记录与大厅可见的上局回顾分别保存。 */
internal class RecapRecorder(
    private val lastFile: Path,
    private val activeFile: Path,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    var last: RecapData? = read(lastFile)
        private set

    private var activeId: String? = null
    private var startedAt = 0L
    private var clockOrigin = 0L
    private var teams = emptyList<RecapTeam>()
    private val picks = mutableListOf<RecapPick>()
    private val captures = mutableListOf<RecapCapture>()
    private val activity = linkedMapOf<Pair<String, String>, RecapActivity>()
    private var nextSaveTick = 0
    private var pendingLastSave = false

    init {
        // 上次结算时若配置目录写入失败，世界目录里会留下带结束时间的备用副本。
        val backup = read(activeFile)
        if (backup != null && backup.endedAt > (last?.endedAt ?: 0L)) {
            last = backup
            pendingLastSave = true
        }
    }

    fun start(id: String, currentTeams: List<RecapTeam>, elapsedMillis: Long, tick: Int) {
        if (activeId == id) return

        // 续局可能已经自动保存过。选取同一局中记录最完整的快照，不能把两份前缀拼两次。
        val saved = listOfNotNull(read(activeFile), last)
            .filter { it.gameId == id }
            .maxByOrNull { it.picks.size + it.captures.size + it.activity.sumOf { row -> row.uses + row.triggers } }
        picks.clear()
        captures.clear()
        activity.clear()
        if (saved != null) {
            picks.addAll(saved.picks)
            captures.addAll(saved.captures)
            saved.activity.associateByTo(activity) { it.playerUuid to it.perkId }
        }
        teams = (saved?.teams.orEmpty() + currentTeams).distinctBy { it.id }

        // Bingo 的累计用时扣除了关服和结算等待。旧档或回溯后的计时可能小于已记录的事件。
        val lastSecond = maxOf(picks.lastOrNull()?.seconds ?: 0, captures.lastOrNull()?.seconds ?: 0)
        clockOrigin = now() - maxOf(elapsedMillis, lastSecond * 1000L)
        startedAt = saved?.startedAt ?: clockOrigin
        activeId = id
        nextSaveTick = tick + SAVE_INTERVAL_TICKS
    }

    fun recordCapture(teamId: String, playerUuid: String, playerName: String, objective: String) {
        if (activeId == null) return
        captures.add(RecapCapture(seconds(), teamId, playerUuid, playerName, objective))
    }

    fun recordPick(playerUuid: String, playerName: String, teamId: String, perkId: String) {
        if (activeId == null) return
        picks.add(RecapPick(seconds(), playerUuid, playerName, teamId, perkId))
    }

    fun recordActivity(uuid: String, name: String, team: String, perk: String, trigger: Boolean) {
        if (activeId == null) return
        val key = uuid to perk
        val row = activity[key] ?: RecapActivity(uuid, name, team, perk)
        activity[key] = if (trigger) row.copy(triggers = row.triggers + 1) else row.copy(uses = row.uses + 1)
    }

    private fun seconds(): Int =
        ((now() - clockOrigin) / 1000L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    private fun snapshot(id: String, endedAt: Long = 0L) =
        RecapData(id, startedAt, endedAt, teams, picks.toList(), captures.toList(), activity.values.toList())

    fun tick(tick: Int) {
        if ((activeId == null && !pendingLastSave) || tick < nextSaveTick) return
        saveProgress()
        nextSaveTick = tick + SAVE_INTERVAL_TICKS
    }

    fun saveProgress() {
        if (pendingLastSave && write(lastFile, checkNotNull(last))) {
            pendingLastSave = false
            if (activeId == null) deleteProgress()
        }
        val id = activeId ?: return
        write(activeFile, snapshot(id))
    }

    fun finish(id: String) {
        if (activeId != id) return
        val data = snapshot(id, now())
        last = data
        activeId = null
        pendingLastSave = !write(lastFile, data)
        if (!pendingLastSave) {
            deleteProgress()
        } else {
            // 即使结算文件暂时无法写入，也保留本局的完整进度供续局恢复。
            write(activeFile, data)
        }
    }

    fun reset() {
        activeId = null
        picks.clear()
        captures.clear()
        activity.clear()
        teams = emptyList()
        if (!pendingLastSave) deleteProgress()
    }

    private fun deleteProgress() {
        runCatching { Files.deleteIfExists(activeFile) }.onFailure {
            RandomPerksMod.logger.warn("[RandomPerks] failed to delete recap progress {}", activeFile, it)
        }
    }

    private fun read(path: Path): RecapData? = runCatching {
        if (Files.exists(path)) json.decodeFromString(RecapData.serializer(), Files.readString(path)) else null
    }.getOrElse {
        RandomPerksMod.logger.warn("[RandomPerks] failed to read recap {}", path, it)
        null
    }

    private fun write(path: Path, data: RecapData): Boolean {
        val tmp = path.resolveSibling("${path.fileName}.tmp")
        return try {
            Files.createDirectories(path.parent)
            Files.writeString(tmp, json.encodeToString(RecapData.serializer(), data))
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (e: Exception) {
            RandomPerksMod.logger.warn("[RandomPerks] failed to save recap {}", path, e)
            false
        }
    }

    private companion object {
        const val SAVE_INTERVAL_TICKS = 20 * 30
    }
}
