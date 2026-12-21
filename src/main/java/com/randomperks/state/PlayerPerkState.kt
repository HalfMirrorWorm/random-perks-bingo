package com.randomperks.state

import com.randomperks.perk.PerkDefinition
import java.util.UUID
import com.randomperks.recap.RecapService

/** memory 中保存服务器绝对 tick 的键。剩余时长和次数不参与换算。 */
private val ABSOLUTE_TICK_MEMORY_KEYS = setOf(
    com.randomperks.perk.content.HunterPerks.HomingBow.TICK_KEY, // 上次补箭
    com.randomperks.game.SoulOutService.KEY_END,       // 灵魂出窍结束
)

/**
 * 一个待选机会的类型。
 *
 * 普通词条机会与特质机会放进同一条**按获得顺序**排列的队列:
 * 先获得的先选, 不再按"普通优先/特质优先"分类。
 */
enum class ChoiceKind { PERK, TRAIT }

/**
 * 普通词条机会的候选规则。
 *
 * - [NORMAL]: 常规三选一, 按品质权重抽取
 * - [BLUE]: "蔚蓝"特质发放的额外机会, 候选全部为蓝色品质
 */
enum class OfferKind { NORMAL, BLUE }

/**
 * 单个玩家在"本局"中的词条状态。
 */
class PlayerPerkState(val uuid: UUID) {

    // 每次下发菜单生成新标识。只在当前连接有效，不进入存档或检查点。
    private data class Menu(val token: UUID, val kind: ChoiceKind, val ids: List<String>)
    private var menu: Menu? = null

    internal fun openMenu(kind: ChoiceKind, ids: List<String>): UUID =
        UUID.randomUUID().also { menu = Menu(it, kind, ids.toList()) }

    internal fun accepts(token: UUID, kind: ChoiceKind, id: String? = null): Boolean {
        val current = menu ?: return false
        return token == current.token && kind == current.kind && kind == nextChoiceKind() &&
            (kind != ChoiceKind.PERK || current.ids == currentOffer()) &&
            (id == null || id in current.ids)
    }

    internal fun closeMenu() { menu = null }

    // 多人同时查看 V 页时，每个玩家每刻至多构建一份公开卡组。
    // 本人的剩余次数走增量状态包，避免每次使用都刷新自己的整组图标。
    private var cardsTick: Int? = null
    private var publicCards = emptyList<Pair<String, Int>>()
    private var ownCards = emptyList<Pair<String, Int>>()

    internal fun cardSnapshot(tick: Int, self: Boolean): List<Pair<String, Int>> {
        if (cardsTick != tick) {
            val same = ownCards.size == ownedPerks.size &&
                ownedPerks.indices.all { ownCards[it].first == ownedPerks[it].id }
            if (!same) ownCards = ownedPerks.map { it.id to 0 }
            if (!same || ownedPerks.indices.any { publicCards[it].second != usesRemaining(ownedPerks[it]) }) {
                publicCards = ownedPerks.map { it.id to usesRemaining(it) }
            }
            cardsTick = tick
        }
        return if (self) ownCards else publicCards
    }

    // 主动趴下仅属于本次连接，不写入存档。
    internal var crawling = false

    internal var listMembers: List<com.randomperks.game.PerkOfferService.Member>? = null
    internal var listStatus: com.randomperks.network.PerkStatusS2C? = null

    internal fun clearViews() {
        closeMenu()
        crawling = false
        cardsTick = null
        ownCards = emptyList()
        publicCards = emptyList()
        listMembers = null
        listStatus = null
        selection = null
    }

    internal fun hasSavedData() = ownedPerks.isNotEmpty() || pendingOrder.isNotEmpty() ||
        usedPerks.isNotEmpty() || useCounts.isNotEmpty() || cooldowns.isNotEmpty() || memory.isNotEmpty()

    /**
     * 待选机会队列。
     *
     * 每个元素是一组固定的候选词条 id (通常 3 个)。选项在**发放机会时**生成:
     * - 同队成员独立抽取，待选组之间排重
     * - 未做出选择前, 反复打开界面看到的始终是同一组 (队列第一个)
     */
    val pendingOffers: MutableList<List<String>> = mutableListOf()

    /**
     * 与 [pendingOffers] 一一对应的候选规则 (长度保持一致)。
     * 旧存档没有该字段时按 [OfferKind.NORMAL] 处理。
     */
    val pendingOfferKinds: MutableList<OfferKind> = mutableListOf()

    /**
     * 待选机会的**获得顺序**: PERK 对应 [pendingOffers] 的队首, TRAIT 对应一次特质选择。
     * 普通机会和特质机会混排, 严格按获得先后处理。
     */
    val pendingOrder: MutableList<ChoiceKind> = mutableListOf()

    /** 当前累积的待选机会次数 (普通 + 特质) */
    val pendingChoices: Int get() = pendingOrder.size

    /** 队首的待选类型 (没有待选时为 null) */
    fun nextChoiceKind(): ChoiceKind? = pendingOrder.firstOrNull()

    /** 已获得的词条 (同一时刻不可重复，升华或管理命令可能移除) */
    val ownedPerks: MutableList<PerkDefinition> = mutableListOf()

    /**
     * 已经使用过的一次性词条 id。
     *
     * 一次性词条获得时不立即生效, 由玩家在 V 界面点击触发; 触发成功后记在这里,
     * 词条卡面随之停止闪烁。局间随 [reset] 清空。
     */
    val usedPerks: MutableSet<String> = mutableSetOf()

    /**
     * 多次使用的贮藏词条已使用次数 (仅 maxUses > 1 的词条)。
     * 单次词条仍然只使用 [usedPerks], 旧存档语义保持不变。
     */
    val useCounts: MutableMap<String, Int> = mutableMapOf()

    fun isUsed(perkId: String): Boolean = perkId in usedPerks

    fun markUsed(perkId: String) {
        if (selection?.perk == perkId) selection = null
        if (usedPerks.add(perkId)) RecapService.recordUse(uuid, perkId)
    }

    /** 该贮藏词条还剩几次可用 */
    fun usesRemaining(perk: PerkDefinition): Int {
        if (!perk.isOneTime) return 0
        val used = useCounts[perk.id] ?: if (perk.id in usedPerks) perk.maxUses else 0
        return (perk.maxUses - used).coerceAtLeast(0)
    }

    /** 消费一次使用次数; 次数用完后自动记入 [usedPerks] */
    fun consumeUse(perk: PerkDefinition) {
        if (perk.maxUses <= 1) {
            markUsed(perk.id)
            return
        }
        if (usesRemaining(perk) <= 0) return
        val used = (useCounts[perk.id] ?: 0) + 1
        useCounts[perk.id] = used
        if (used >= perk.maxUses) usedPerks.add(perk.id)
        RecapService.recordUse(uuid, perk.id)
    }

    /** 主动技能/触发效果的冷却到期时间 (游戏 tick 时间) */
    val cooldowns: MutableMap<String, Long> = mutableMapOf()

    /** 词条自定义数据 (如"猎杀印记"记录的目标 UUID、偷窃目标等) */
    val memory: MutableMap<String, String> = mutableMapOf()

    // 物品面板仅在本次连接有效，不写存档。
    internal var selection: InventorySelection? = null

    /** 读档在装回原始数据后各调用一次，保留记录当时的剩余冷却和已过时间。 */
    internal fun rebaseTimers(savedAtTick: Long, currentTick: Int) {
        if (savedAtTick < 0L) return // 旧存档没有记录保存时刻
        val offset = currentTick.toLong() - savedAtTick
        cooldowns.replaceAll { _, deadline -> (deadline + offset).coerceAtLeast(0L) }
        for (key in ABSOLUTE_TICK_MEMORY_KEYS) {
            val tick = memory[key]?.toLongOrNull() ?: continue
            // 服务器重启后，上次补箭可能早于本进程的第 0 tick，必须保留这段已过时间。
            memory[key] = (tick + offset).toString()
        }
    }

    // 只有队首可以展示。沿用 memory 的存档机制，重连或重启后仍可识别同一组。
    internal fun displayedIds(period: String): Set<String> {
        if (memory["stats_period"] != period) return emptySet()
        return memory["stats_displayed"]?.split(',')?.toSet().orEmpty()
    }

    internal fun rememberDisplay(period: String, ids: Set<String>) {
        memory["stats_period"] = period
        memory["stats_displayed"] = ids.joinToString(",")
    }

    internal fun clearDisplay() {
        closeMenu()
        memory.remove("stats_period")
        memory.remove("stats_displayed")
    }

    fun hasPerk(id: String): Boolean = ownedPerks.any { it.id == id }

    /** 当前应展示的普通候选 (只有队首是 PERK 时才有) */
    fun currentOffer(): List<String>? =
        if (pendingOrder.firstOrNull() == ChoiceKind.PERK) pendingOffers.firstOrNull() else null

    /** 队首普通候选的规则 (没有记录时按普通处理) */
    fun currentOfferKind(): OfferKind =
        if (pendingOrder.firstOrNull() == ChoiceKind.PERK) {
            pendingOfferKinds.firstOrNull() ?: OfferKind.NORMAL
        } else {
            OfferKind.NORMAL
        }

    /** 普通词条 + 特质的总待选数 (给通知/列表显示用) */
    val totalPending: Int get() = pendingOrder.size

    /** 消费队首的普通机会 */
    fun consumeOffer() {
        if (pendingOrder.firstOrNull() != ChoiceKind.PERK) return
        clearDisplay()
        pendingOrder.removeAt(0)
        if (pendingOffers.isNotEmpty()) pendingOffers.removeAt(0)
        if (pendingOfferKinds.isNotEmpty()) pendingOfferKinds.removeAt(0)
    }

    /** 消费队首的特质机会 */
    fun consumeTraitChoice() {
        if (pendingOrder.firstOrNull() != ChoiceKind.TRAIT) return
        clearDisplay()
        pendingOrder.removeAt(0)
    }

    /**
     * 移除最后 [count] 个普通词条机会, 并同步移除对应的候选和候选规则。
     * 特质机会与其余普通机会的先后顺序保持不变。
     *
     * @return 普通机会不足 [count] 时返回 false, 且不做任何修改
     */
    fun removeLastPerkChoices(count: Int): Boolean {
        if (count <= 0) return false
        val perkPositions = pendingOrder.indices.filter { pendingOrder[it] == ChoiceKind.PERK }
        if (perkPositions.size < count) return false

        for (orderIndex in perkPositions.takeLast(count).sortedDescending()) {
            val offerIndex = pendingOrder.subList(0, orderIndex).count { it == ChoiceKind.PERK }
            if (orderIndex == 0) clearDisplay()
            pendingOrder.removeAt(orderIndex)
            if (offerIndex in pendingOffers.indices) pendingOffers.removeAt(offerIndex)
            if (offerIndex in pendingOfferKinds.indices) pendingOfferKinds.removeAt(offerIndex)
        }
        return true
    }

    fun reset() {
        clearViews()
        pendingOffers.clear()
        pendingOfferKinds.clear()
        pendingOrder.clear()
        ownedPerks.clear()
        usedPerks.clear()
        useCounts.clear()
        cooldowns.clear()
        memory.clear()
    }
}
