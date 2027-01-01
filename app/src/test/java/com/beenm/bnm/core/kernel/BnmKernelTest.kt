package com.beenm.bnm.core.kernel

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 内核体检：对标 Cordis 的五条机制必须逐条成立。
 * 这些是「一切皆插件」的地基，坏了后面全塌，所以单独锁死。
 */
class BnmKernelTest {

    // ── 可逆副作用 ─────────────────────────────────────────────────────────

    @Test
    fun `disposableOf 只生效一次`() {
        var count = 0
        val disposable = disposableOf { count++ }
        disposable.dispose()
        disposable.dispose()
        disposable.dispose()
        assertEquals(1, count)
    }

    @Test
    fun `effectScope 逆序撤销，单条失败不影响其余`() {
        val scope = BnmEffectScope("test")
        val order = mutableListOf<String>()
        scope.track("a") { order += "a" }
        scope.track("b") { order += "b" }
        scope.track("boom") { throw IllegalStateException("故意炸") }
        scope.track("d") { order += "d" }

        assertEquals(4, scope.size())
        assertEquals(4, scope.disposeAll())
        // 逆序：d → boom(抛) → b → a
        assertEquals(listOf("d", "b", "a"), order)
        assertEquals(0, scope.size())
    }

    @Test
    fun `compositeDisposable 逆序撤销子句柄`() {
        val order = mutableListOf<Int>()
        val composite = compositeDisposable(
            disposableOf { order += 1 },
            disposableOf { order += 2 },
            disposableOf { order += 3 }
        )
        composite.dispose()
        assertEquals(listOf(3, 2, 1), order)
    }

    // ── 服务仓库 ───────────────────────────────────────────────────────────

    @Test
    fun `服务表 provide 后可取，撤销后消失`() {
        val services = BnmServices()
        val disposable = services.provide("plugin.a", "engine.demo", "A")
        assertTrue(services.has("engine.demo"))
        assertEquals("A", services.getAs<String>("engine.demo"))
        assertEquals("plugin.a", services.providerOf("engine.demo"))

        disposable.dispose()
        assertFalse(services.has("engine.demo"))
        assertNull(services.get("engine.demo"))
    }

    @Test
    fun `服务被替换后撤销，会恢复上一个提供方`() {
        val services = BnmServices()
        services.provide("plugin.a", "engine.demo", "A")
        // 默认重复注册会抛错，这里显式 override（覆盖 + 恢复）
        val second = services.provide("plugin.b", "engine.demo", "B", override = true)
        assertEquals("B", services.getAs<String>("engine.demo"))

        second.dispose()
        assertEquals("A", services.getAs<String>("engine.demo"))
        assertEquals("plugin.a", services.providerOf("engine.demo"))
    }

    @Test
    fun `require 缺服务时当场抛错，而不是静默降级`() {
        val services = BnmServices()
        try {
            services.require<String>("engine.missing")
            fail("应该抛出 IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("engine.missing"))
        }
    }

    @Test
    fun `removeByProvider 只清掉该提供方的服务`() {
        val services = BnmServices()
        services.provide("plugin.a", "k1", 1)
        services.provide("plugin.a", "k2", 2)
        services.provide("plugin.b", "k3", 3)
        assertEquals(2, services.removeByProvider("plugin.a"))
        assertEquals(listOf("k3"), services.keys())
    }

    // ── 依赖驱动（inject） ─────────────────────────────────────────────────

    @Test
    fun `inject 服务齐备即激活，服务消失即撤销，回来再激活`() {
        val services = BnmServices()
        val injector = BnmInjector(services)
        var activations = 0
        var alive = false

        injector.activate(listOf("engine.x")) { scope ->
            activations++
            alive = true
            scope.track("inner") { alive = false }
        }
        assertFalse("服务没就绪时不应激活", alive)

        val provider = services.provide("plugin.x", "engine.x", "X")
        assertTrue("服务就绪后应激活", alive)
        assertEquals(1, activations)

        provider.dispose()
        assertFalse("服务消失后应撤销", alive)

        services.provide("plugin.x", "engine.x", "X")
        assertTrue("服务回来后应重新激活", alive)
        assertEquals(2, activations)
    }

    @Test
    fun `inject 多依赖必须全部就绪才激活`() {
        val services = BnmServices()
        val injector = BnmInjector(services)
        var active = false
        injector.activate(listOf("a", "b")) { active = true }

        services.provide("p", "a", 1)
        assertFalse("只齐一个不该激活", active)
        services.provide("p", "b", 2)
        assertTrue("两个都齐才激活", active)
    }

    // ── 事件总线五种分发 ───────────────────────────────────────────────────

    @Test
    fun `emit 广播给全部监听器，不等待也不返回`() {
        val bus = BnmEventBus()
        val seen = mutableListOf<String>()
        bus.on("p1", "demo", { seen += "1" })
        bus.on("p2", "demo", { seen += "2" })
        bus.emit("demo", null)
        assertEquals(listOf("1", "2"), seen)
    }

    @Test
    fun `bail 第一个给出非空结果的说了算`() {
        val bus = BnmEventBus()
        bus.onBail("p1", "who") { null }
        bus.onBail("p2", "who") { "第二个" }
        bus.onBail("p3", "who") { "第三个" }
        assertEquals("第二个", bus.bail("who"))
    }

    @Test
    fun `bail 全都不认领时返回 null`() {
        val bus = BnmEventBus()
        bus.onBail("p1", "who") { null }
        assertNull(bus.bail("who"))
    }

    @Test
    fun `waterfall 可以包住下一个监听器的结果`() {
        val bus = BnmEventBus()
        bus.onWaterfall("p1", "value") { current, next -> next("[" + current + "]") }
        bus.onWaterfall("p2", "value") { current, next -> next("$current!") }
        assertEquals("[x]!", bus.waterfall("value", "x") { it })
    }

    @Test
    fun `waterfall 不调 next 即短路，后面监听器看不到`() {
        val bus = BnmEventBus()
        bus.onWaterfall("p1", "value") { _, _ -> "被抢占" }
        bus.onWaterfall("p2", "value") { current, next -> next("$current+不该出现") }
        assertEquals("被抢占", bus.waterfall("value", "x") { it })
    }

    @Test
    fun `waterfall 没有监听器时走兜底`() {
        val bus = BnmEventBus()
        assertEquals("fallback", bus.waterfall("nobody", null) { "fallback" })
    }

    @Test
    fun `serial 按注册顺序等待并返回最后一个非空结果`() {
        val bus = BnmEventBus()
        val order = mutableListOf<Int>()
        bus.onSerial("p1", "job") { order += 1; null }
        bus.onSerial("p2", "job") { order += 2; "第二个结果" }
        bus.onSerial("p3", "job") { order += 3; null }
        val result = runBlocking { bus.serial("job") }
        assertEquals(listOf(1, 2, 3), order)
        assertEquals("第二个结果", result)
    }

    @Test
    fun `parallel 并发跑全部并等齐`() {
        val bus = BnmEventBus()
        val done = java.util.Collections.synchronizedList(mutableListOf<String>())
        bus.onParallel("p1", "job") { done += "1" }
        bus.onParallel("p2", "job") { done += "2" }
        runBlocking { bus.parallel("job") }
        assertEquals(2, done.size)
        assertTrue(done.containsAll(listOf("1", "2")))
    }

    @Test
    fun `单个监听器抛异常不影响其它监听器`() {
        val bus = BnmEventBus()
        val seen = mutableListOf<String>()
        bus.on("p1", "demo", { throw IllegalStateException("炸") })
        bus.on("p2", "demo", { seen += "活着" })
        bus.emit("demo", null)
        assertEquals(listOf("活着"), seen)
    }

    @Test
    fun `撤销订阅后不再收到事件，removeOwner 一次清干净`() {
        val bus = BnmEventBus()
        val seen = mutableListOf<String>()
        val first = bus.on("p1", "demo", { seen += "a" })
        bus.on("p2", "demo", { seen += "b" })

        first.dispose()
        bus.emit("demo", null)
        assertEquals(listOf("b"), seen)

        bus.removeOwner("p2")
        bus.emit("demo", null)
        assertEquals(listOf("b"), seen)
    }

    @Test
    fun `prepend 监听器排在普通监听器前面`() {
        val bus = BnmEventBus()
        val seen = mutableListOf<String>()
        bus.onBail("p1", "demo") { seen += "普通"; null }
        bus.onBail("p2", "demo", prepend = true) { seen += "抢先"; null }
        bus.bail("demo")
        assertEquals(listOf("抢先", "普通"), seen)
    }

    @Test
    fun `snapshot 自省列出事件与监听器数量`() {
        val bus = BnmEventBus()
        bus.on("p1", "demo", { })
        bus.onBail("p1", "who") { null }
        val snapshot = bus.snapshot()
        assertEquals(2, snapshot.size)
        assertSame(BnmEventMode.EMIT, snapshot.first { it.first == "demo" }.second)
        assertSame(BnmEventMode.BAIL, snapshot.first { it.first == "who" }.second)
    }
}
