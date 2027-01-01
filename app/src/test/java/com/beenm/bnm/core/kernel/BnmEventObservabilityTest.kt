package com.beenm.bnm.core.kernel

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** P5 可观测性：append-only 事件日志 + 事件观察者（C1/C2）。 */
class BnmEventObservabilityTest {

    private fun tempFile() = Files.createTempDirectory("bnm-journal").resolve("events.jsonl").toFile()

    @Test
    fun `日志只追加，重启后序号继续且坏行不覆盖原文件`() {
        val file = tempFile()
        val first = BnmEventJournal(file)
        assertTrue(first.append("host", "log", "host.log", "第一条"))
        assertTrue(first.append("app", "event", "app.start", "启动"))

        file.appendText("这不是 JSON\n", Charsets.UTF_8)
        val restarted = BnmEventJournal(file)
        assertTrue(restarted.append("app", "event", "app.foreground", "前台"))

        val entries = restarted.read(limit = 10)
        assertEquals(listOf(1L, 2L, 3L), entries.map { it.seq })
        assertEquals("app.foreground", entries.last().event)
        assertTrue("坏行必须原样保留，不能被重写掉", file.readText(Charsets.UTF_8).contains("这不是 JSON"))
    }

    @Test
    fun `来源过滤与回放只读不派发`() {
        val file = tempFile()
        val journal = BnmEventJournal(file)
        journal.append("app", "event", "app.start", "")
        journal.append("bct", "event", "bct.done", "")
        journal.append("app", "event", "app.exit", "")

        assertEquals(listOf("app.start", "app.exit"), journal.read(source = "app").map { it.event })
        assertEquals(listOf("app", "bct"), journal.sources())

        val replayed = ArrayList<String>()
        assertEquals(2, journal.replay(source = "app") { replayed += it.event })
        assertEquals(listOf("app.start", "app.exit"), replayed)
    }

    @Test
    fun `异步追加会按入队顺序落盘`() {
        val file = tempFile()
        val journal = BnmEventJournal(file)
        repeat(20) { index ->
            assertTrue(journal.appendQueued("load", "log", "load.batch", index.toString()))
        }
        assertTrue(journal.flush(2_000L))
        val entries = journal.read(limit = 50)
        assertEquals(20, entries.size)
        assertEquals((1L..20L).toList(), entries.map { it.seq })
        assertEquals((0 until 20).map { it.toString() }, entries.map { it.detail })
    }

    @Test
    fun `五种分发都会通知观察者，观察者异常不影响监听器，clear 不清观察者`() = runBlocking {
        val seen = ArrayList<String>()
        val bus = BnmEventBus()
        bus.observeAll { event, _, mode -> seen += event + ":" + mode.name }
        bus.observeAll { _, _, _ -> error("观察者故意失败") }
        var emitted = 0
        bus.on("p", "e.emit") { emitted++ }
        bus.emit("e.emit")
        bus.bail("e.bail")
        bus.waterfall("e.waterfall", null) { null }
        bus.serial("e.serial")
        bus.parallel("e.parallel")

        assertEquals(1, emitted)
        assertEquals(
            listOf("e.emit:EMIT", "e.bail:BAIL", "e.waterfall:WATERFALL", "e.serial:SERIAL", "e.parallel:PARALLEL"),
            seen
        )

        bus.clear()
        bus.emit("e.after-clear")
        assertTrue(seen.last() == "e.after-clear:EMIT")

        val journal = BnmEventJournal(tempFile())
        assertTrue(journal.appendQueued("host", "log", "after-clear"))
        assertTrue(journal.flush(2_000L))
    }
}
