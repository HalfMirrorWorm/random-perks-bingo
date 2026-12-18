package com.randomperks.recap

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecapRecorderTest {
    @TempDir
    lateinit var directory: Path

    private val lastFile get() = directory.resolve("config/last.json")
    private val activeFile get() = directory.resolve("world/active.json")
    private val red = RecapTeam("red", "红队", 0xFF0000)
    private val blue = RecapTeam("blue", "蓝队", 0x0000FF)
    private var now = 1_000_000L

    @Test
    fun `activity survives restart and continuation without altering last recap`() {
        val first = recorder()
        first.start("a", listOf(red), 0, 0)
        first.recordActivity("1", "Alex", "red", "summon_horse", false)
        first.finish("a")
        val previous = first.last!!
        first.start("a", listOf(red), 0, 1)
        first.recordActivity("1", "Alex", "red", "summon_horse", false)
        repeat(5) { first.recordActivity("1", "Alex", "red", "swift_dash", true) }
        first.saveProgress()
        val second = recorder()
        second.start("a", listOf(red), 0, 1)
        second.finish("a")
        val rows = second.last!!.activity
        assertEquals(1, previous.activity.single().uses)
        assertEquals(2, rows.single { it.perkId == "summon_horse" }.uses)
        assertEquals(5, rows.single { it.perkId == "swift_dash" }.triggers)
        second.start("b", listOf(red), 0, 2)
        second.finish("b")
        assertTrue(second.last!!.activity.isEmpty())
    }

    @Test
    fun `old recap without activity still opens`() {
        Files.createDirectories(lastFile.parent)
        Files.writeString(lastFile, """{"gameId":"before","endedAt":10}""")
        assertEquals("before", recorder().last?.gameId)
        assertTrue(recorder().last!!.activity.isEmpty())
    }

    private fun recorder() = RecapRecorder(lastFile, activeFile) { now }

    @Test
    fun `same game resumes without resetting the timeline or mutating the first result`() {
        val recorder = recorder()
        recorder.start("a", listOf(red), 0, 0)
        now += 10_000
        recorder.recordCapture("red", "1", "甲", "苹果")
        recorder.recordPick("1", "甲", "red", "swift_speed")
        recorder.finish("a")
        val first = recorder.last!!

        now += 300_000
        recorder.start("a", listOf(red, blue), 10_000, 6200)
        now += 5_000
        recorder.recordCapture("blue", "2", "乙", "面包")
        recorder.recordPick("2", "乙", "blue", "swift_jump")
        assertEquals(1, first.captures.size)
        assertEquals(first, recorder.last)
        recorder.finish("a")

        val final = recorder().last!!
        assertEquals(first.startedAt, final.startedAt)
        assertEquals(now, final.endedAt)
        assertEquals(listOf(red, blue), final.teams)
        assertEquals(listOf("苹果", "面包"), final.captures.map { it.objective })
        assertEquals(listOf("swift_speed", "swift_jump"), final.picks.map { it.perkId })
        assertEquals(listOf(10, 15), final.captures.map { it.seconds })
        assertEquals(listOf(10, 15), final.picks.map { it.seconds })
    }

    @Test
    fun `autosave after 600 ticks and shutdown save restore the latest progress only once`() {
        val first = recorder()
        first.start("a", listOf(red), 0, 200)
        now += 30_000
        first.recordCapture("red", "1", "甲", "苹果")
        first.tick(799)
        assertFalse(Files.exists(activeFile))
        first.tick(800)
        assertTrue(Files.exists(activeFile))
        assertNull(recorder().last)

        now += 600_000
        val second = recorder()
        second.start("a", listOf(red), 30_000, 1)
        now += 2_000
        second.recordPick("1", "甲", "red", "swift_speed")
        second.saveProgress()

        val third = recorder()
        third.start("a", listOf(red), 32_000, 1)
        third.start("a", listOf(red), 32_000, 2)
        third.finish("a")
        val final = third.last!!
        assertEquals(30, final.captures.single().seconds)
        assertEquals(32, final.picks.single().seconds)
        assertFalse(Files.exists(activeFile))
    }

    @Test
    fun `restart during continuation keeps both segments and the previous result stays visible`() {
        val first = recorder()
        first.start("a", listOf(red), 0, 0)
        first.recordCapture("red", "1", "甲", "苹果")
        first.finish("a")

        val resumed = recorder()
        resumed.start("a", listOf(red), 10_000, 0)
        resumed.recordPick("1", "甲", "red", "swift_speed")
        resumed.saveProgress()
        val restarted = recorder()
        assertEquals(first.last, restarted.last)
        restarted.start("a", listOf(red), 12_000, 0)
        restarted.recordCapture("red", "1", "甲", "石头")
        restarted.finish("a")
        assertEquals(listOf("苹果", "石头"), restarted.last!!.captures.map { it.objective })
        assertEquals(1, restarted.last!!.picks.size)
    }

    @Test
    fun `reset and a different game id prevent stale progress leaking into a new round`() {
        val first = recorder()
        first.start("a", listOf(red), 0, 0)
        first.recordPick("1", "甲", "red", "swift_speed")
        first.saveProgress()
        val second = recorder()
        second.start("b", listOf(blue), 0, 0)
        second.recordCapture("blue", "2", "乙", "石头")
        second.finish("a")
        assertNull(second.last)
        second.finish("b")
        assertTrue(second.last!!.picks.isEmpty())
        assertEquals(listOf(blue), second.last!!.teams)

        second.start("c", listOf(red), 0, 1000)
        second.saveProgress()
        second.reset()
        second.recordPick("1", "甲", "red", "swift_jump")
        second.saveProgress()
        assertFalse(Files.exists(activeFile))
        assertEquals("b", recorder().last!!.gameId)
    }

    @Test
    fun `failed final save survives reset and restart and is retried`() {
        val first = recorder()
        first.start("a", listOf(red), 0, 0)
        first.recordCapture("red", "1", "甲", "苹果")
        // 用同名普通文件临时挡住配置目录，模拟结算时配置文件不可写。
        Files.createFile(lastFile.parent)
        first.finish("a")
        first.reset()
        assertTrue(Files.exists(activeFile))
        Files.delete(lastFile.parent)

        val restarted = recorder()
        assertEquals(first.last, restarted.last)
        restarted.saveProgress()
        assertFalse(Files.exists(activeFile))
        assertEquals(first.last, recorder().last)
    }

    @Test
    fun `older completed recap can resume when the bingo clock is behind its last event`() {
        Files.createDirectories(lastFile.parent)
        Files.writeString(lastFile, """{
            "gameId":"a", "startedAt":100, "endedAt":50100,
            "picks":[{"seconds":50,"playerUuid":"1","playerName":"甲","teamId":"red","perkId":"swift_speed"}]
        }""")
        val resumed = recorder()
        resumed.start("a", listOf(red), 0, 0)
        now += 1_000
        resumed.recordCapture("red", "1", "甲", "石头")
        resumed.finish("a")
        assertEquals(100L, resumed.last!!.startedAt)
        assertEquals(50, resumed.last!!.picks.single().seconds)
        assertEquals(51, resumed.last!!.captures.single().seconds)
    }
}
