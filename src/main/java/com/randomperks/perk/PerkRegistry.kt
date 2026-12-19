package com.randomperks.perk

/**
 * 全局词条注册表 (静态定义, 局间不变)。
 */
object PerkRegistry {
    // 历史回顾与统计仍能显示旧名称，注册表和抽取池中没有这个定义。
    const val RETIRED_ID = "mythic_time_rewind"

    fun historyName(id: String) = net.minecraft.network.chat.Component.translatable(
        if (id == RETIRED_ID) "random-perks-bingo.history.removed" else "random-perks-bingo.perk.$id.name"
    )

    fun historyRarity(id: String) = if (id == RETIRED_ID) PerkRarity.MYTHIC else byId(id)?.rarity

    private val perks = LinkedHashMap<String, PerkDefinition>()

    fun register(perk: PerkDefinition) {
        perks[perk.id] = perk
    }

    fun byId(id: String): PerkDefinition? = perks[id]

    /** 当前真正可用的词条 (依赖缺失的会被 [PerkDefinition.isAvailable] 过滤掉) */
    val all: Collection<PerkDefinition> get() = perks.values.filter { it.isAvailable() }

    fun size(): Int = all.size

    /** 仅供单元测试使用 */
    internal fun clear() {
        perks.clear()
    }
}
