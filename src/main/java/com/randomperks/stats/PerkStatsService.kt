package com.randomperks.stats

import com.randomperks.RandomPerksMod
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.PerkRegistry
import com.randomperks.state.PlayerPerkState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.loader.api.FabricLoader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.time.Instant

/**
 * 词条**选取率**统计 —— 用来判断"玩家更想选什么", 给稀有度平衡提供依据。
 *
 * <h3>口径</h3>
 * <ul>
 *   <li>offered 记录服务端成功下发的最终候选，同一机会只补记新出现的选项。</li>
 *   <li>picked 记录玩家从这些候选中实际选走的词条和特质。</li>
 *   <li>选取率 = picked / offered。</li>
 * </ul>
 * 三选一里平均期望是 33.3%, 但不同稀有度的词条出现在同一组里时, 这个基准会被拉高/拉低,
 * 所以报告里给的是**同稀有度基准** (该稀有度整体的 picked/offered) 和每个词条相对它的差值 ——
 * 差值明显为负 = 同档位里不受欢迎 (可考虑降档); 明显为正 = 该升档。
 *
 * <p>数据**跨对局累计**, 存在 `config/random-perks-bingo-stats.json`, 并记录统计起始时间;
 * 调完稀有度后用 `/randomperks stats reset` 开一段新统计, 免得新旧档位的数据混在一起。
 *
 * <p>写入是延迟批量化的: 记录时只标脏, 每 30 秒 / 服务器停止时才真正落盘。
 */
object PerkStatsService {

    /** 少于这个抽到次数就不参与"最不受欢迎"排序 (噪声太大), 列表里也会标记出来 */
    const val MIN_SAMPLES = 10

    @Serializable
    internal data class StatsData(
        /** 统计起始时间 (ISO-8601); 首次记录或 reset 时写入 */
        var since: String? = null,
        val offered: MutableMap<String, Int> = mutableMapOf(),
        val picked: MutableMap<String, Int> = mutableMapOf(),
    ) {
        fun recordDisplay(state: PlayerPerkState, ids: Collection<String>): Boolean {
            if (ids.isEmpty() || state.nextChoiceKind() == null) return false
            val period = since ?: Instant.now().toString().also { since = it }
            val previous = state.displayedIds(period)
            val current = ids.toSet()
            if (previous == current) return false

            // 单格补位不重复计算另外两格。完整刷新会展示全新的一组。
            val added = current - previous
            for (id in added) offered[id] = (offered[id] ?: 0) + 1
            state.rememberDisplay(period, current)
            return added.isNotEmpty()
        }

        fun recordPick(state: PlayerPerkState, id: String): Boolean {
            val period = since ?: return false
            // 管理员跳过界面直接选择、统计重置前打开的面板，都没有本期展示样本。
            if (id !in state.displayedIds(period) || id !in offered) return false
            picked[id] = (picked[id] ?: 0) + 1
            return true
        }
    }

    /** 旧版本没有记录特质展示，普通候选也在生成时入账，保留原始数据供查阅。 */
    @Serializable
    internal data class StatsFile(val current: StatsData, val legacy: StatsData? = null)

    /** 报告用的一行 */
    class Entry(val id: String, val offered: Int, val picked: Int, val rarity: PerkRarity?) {
        val rate: Float get() = if (offered <= 0) 0f else picked.toFloat() / offered

        /** 样本是否足够 (不足时排序/对比只能当参考) */
        val sufficient: Boolean get() = offered >= MIN_SAMPLES
    }

    /** 按稀有度汇总: 该档整体被抽到/被选中的次数 */
    class RaritySummary(val rarity: PerkRarity, val perkCount: Int, val offered: Int, val picked: Int) {
        val rate: Float get() = if (offered <= 0) 0f else picked.toFloat() / offered
    }

    private const val FLUSH_INTERVAL_TICKS = 20 * 30

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private var file = StatsFile(StatsData())
    private val data get() = file.current
    private var dirty = false
    private var nextFlushTick = 0

    private val statsFile: Path
        get() = FabricLoader.getInstance().configDir.resolve("random-perks-bingo-stats.json")

    fun register() {
        load()

        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (!dirty) return@register
            if (server.tickCount < nextFlushTick) return@register
            nextFlushTick = server.tickCount + FLUSH_INTERVAL_TICKS
            save()
        }

        ServerLifecycleEvents.SERVER_STOPPING.register { save() }
    }

    internal fun decode(contents: String): StatsFile {
        val root = json.parseToJsonElement(contents).jsonObject
        if ("current" in root) return json.decodeFromJsonElement(StatsFile.serializer(), root)
        val old = json.decodeFromJsonElement(StatsData.serializer(), root)
        return StatsFile(StatsData(), old)
    }

    fun load() {
        file = runCatching {
            if (Files.exists(statsFile)) {
                decode(Files.readString(statsFile))
            } else {
                StatsFile(StatsData())
            }
        }.getOrElse {
            RandomPerksMod.logger.warn("[RandomPerks] failed to read perk stats: {}", it.toString())
            StatsFile(StatsData())
        }
        RandomPerksMod.logger.info("[RandomPerks] perk stats loaded ({} perk(s) tracked)", data.offered.size)
    }

    private fun save() {
        if (!dirty) return
        runCatching {
            val path = statsFile
            Files.createDirectories(path.parent)
            val tmp = path.resolveSibling("${path.fileName}.tmp")
            Files.writeString(tmp, json.encodeToString(StatsFile.serializer(), file))
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
            }
            dirty = false
        }.onFailure {
            RandomPerksMod.logger.warn("[RandomPerks] failed to save perk stats: {}", it.toString())
        }
    }

    // ------------------------------------------------------------------
    // recording
    // ------------------------------------------------------------------

    fun recordDisplay(state: PlayerPerkState, ids: Collection<String>) {
        if (data.recordDisplay(state, ids)) dirty = true
    }

    /** 玩家从候选里选走了这个词条 */
    fun recordPicked(state: PlayerPerkState, id: String) {
        if (data.recordPick(state, id)) dirty = true
    }

    // ------------------------------------------------------------------
    // reporting
    // ------------------------------------------------------------------

    /** 统计起始时间 (ISO-8601); 还没有数据时为 null */
    fun since(): String? = data.since

    fun legacyPicks(): Int = file.legacy?.picked?.values?.sum() ?: 0

    /** 按选取率降序排列 (同率按被抽到次数降序, 再按 id) */
    fun entries(): List<Entry> =
        data.offered.entries
            .filter { it.value > 0 }
            .map { (id, offered) ->
                Entry(id, offered, data.picked[id] ?: 0, PerkRegistry.historyRarity(id))
            }
            .sortedWith(
                compareByDescending<Entry> { it.rate }
                    .thenByDescending { it.offered }
                    .thenBy { it.id },
            )

    /** 各稀有度的整体表现 (只列有过投放的档位) */
    fun raritySummaries(): List<RaritySummary> {
        val perks = IntArray(PerkRarity.entries.size)
        val offered = IntArray(PerkRarity.entries.size)
        val picked = IntArray(PerkRarity.entries.size)

        for ((id, count) in data.offered) {
            val rarity = PerkRegistry.historyRarity(id) ?: continue
            val i = rarity.ordinal
            perks[i]++
            offered[i] += count
            picked[i] += data.picked[id] ?: 0
        }

        return PerkRarity.entries
            .map { RaritySummary(it, perks[it.ordinal], offered[it.ordinal], picked[it.ordinal]) }
            .filter { it.offered > 0 }
    }

    fun totalOffered(): Int = data.offered.values.sum()

    fun totalPicked(): Int = data.picked.values.sum()

    fun reset() {
        file = StatsFile(StatsData(since = Instant.now().toString()))
        dirty = true
        save()
        RandomPerksMod.logger.info("[RandomPerks] perk stats cleared")
    }
}
