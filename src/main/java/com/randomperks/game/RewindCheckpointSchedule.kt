package com.randomperks.game

import me.jfenn.bingo.api.data.BingoGameStatus

/** 重启后先等玩家回到对局，首个有效检查点决定后续十分钟周期的起点。 */
internal class RewindCheckpointSchedule {
    companion object {
        const val INTERVAL_TICKS = 20 * 60 * 10
    }

    @Volatile
    var capturing = false
        private set
    private var nextTick = 0
    private var waitingForPlayer = false

    fun afterRestart(status: BingoGameStatus) {
        if (status == BingoGameStatus.PLAYING && !capturing) waitForFirstCheckpoint()
    }

    fun waitForFirstCheckpoint() {
        capturing = false
        waitingForPlayer = true
    }

    fun resume(now: Int) {
        capturing = true
        waitingForPlayer = false
        nextTick = now + INTERVAL_TICKS
    }

    fun stop() {
        capturing = false
        waitingForPlayer = false
    }

    /** 空服或玩家快照未就绪时保留本次记录机会，下一 tick 再试。 */
    inline fun tick(now: Int, takeCheckpoint: () -> Boolean) {
        if (!waitingForPlayer && (!capturing || now < nextTick)) return
        if (takeCheckpoint()) resume(now)
    }
}
