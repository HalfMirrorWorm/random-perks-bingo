package com.randomperks.hook

import com.randomperks.RandomPerksMod
import me.jfenn.bingo.api.BingoEvents
import me.jfenn.bingo.common.options.BingoCardOptions
import me.jfenn.bingo.common.state.BingoState

/**
 * 给 Java mixin 用的薄封装。活动卡牌的取法在 bingo 里是 internal,
 * Java 看不到那个方法, Kotlin 这边开了 friend path 可以。
 */
object BingoCardAccess {
    @Volatile
    var current: BingoState? = null
        private set

    /** 仅保存当前对局引用，供连线、上局回顾和词条存档读取。 */
    fun register() {
        BingoEvents.INIT.register { api ->
            current = runCatching {
                val field = generateSequence<Class<*>>(api.javaClass) { it.superclass }
                    .flatMap { it.declaredFields.asSequence() }
                    .first { it.name == "state" && it.type == BingoState::class.java }
                field.isAccessible = true
                field.get(api) as BingoState
            }.onFailure {
                RandomPerksMod.logger.error("[RandomPerks] cannot access Bingo state", it)
            }.getOrNull()
        }
        BingoEvents.CLOSE.register { current = null }
    }

    fun activeCardOptions(state: BingoState): BingoCardOptions = state.getActiveCard().options

    /** 从各队实际使用的棋盘重建基准，已有连线不再发特质。 */
    fun restoreLineBaselines(state: BingoState) {
        RandomPerksHooks.resetLineCounts()
        for (team in state.teams.values) {
            val card = state.getCard(team) ?: continue
            RandomPerksHooks.updateLineBaseline(team.id, card.countLines(team))
        }
    }
}
