package com.beenm.bnm.core.kernel

import android.content.Context
import android.content.ContextWrapper
import com.beenm.bnm.core.BnmPluginManifest
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * P0 内核体检（对标 Cordis 逐微粒）：A1–A16 里每一件机制都要有测试锁住。
 * 这些是「一切皆插件」的地基，坏了后面全塌。
 */
class BnmKernelP0Test {

    /**
     * 单测用的假 Context：单元测试跑在 mockable android.jar 上
     * （unitTests.isReturnDefaultValues = true），ContextWrapper 的方法一律返回默认值，
     * 内核这几个机制也从不碰真实 Context。
     */
    private fun fakeContext(): Context = ContextWrapper(null)

    private fun ctx(
        id: String = "test.plugin",
        services: BnmServices = BnmServices(),
        events: BnmEventBus = BnmEventBus(),
        fiber: BnmFiber = BnmFiber(id),
        config: JSONObject = JSONObject()
    ): BnmContext = BnmContext(
        pluginId = id,
        manifest = BnmPluginManifest(id, id),
        hostContext = fakeContext(),
        config = config,
        services = services,
        events = events,
        effects = fiber,
        logSink = { }
    )

    // ── A6：Fiber 状态机 ───────────────────────────────────────────────────

    @Test
    fun `fiber 状态机走 PENDING 到 DISPOSED，失败进 FAILED`() {
        val fiber = BnmFiber("f")
        assertEquals(BnmFiberState.PENDING, fiber.state)

        fiber.markLoading()
        assertEquals(BnmFiberState.LOADING, fiber.state)

        fiber.markActive()
        assertTrue(fiber.isActive)

        fiber.markPending()
        assertEquals(BnmFiberState.PENDING, fiber.state)

        fiber.markFailed("炸了")
        assertEquals(BnmFiberState.FAILED, fiber.state)
        assertEquals("炸了", fiber.lastError)

        fiber.markActive()
        assertNull(fiber.lastError)

        fiber.unload()
        assertEquals(BnmFiberState.DISPOSED, fiber.state)
        assertEquals(0, fiber.unload())
    }

    @Test
    fun `fiber reload 先清旧注册再重跑，抛错进 FAILED`() {
        val fiber = BnmFiber("f")
        val disposed = AtomicInteger()
        fiber.reload {
            fiber.track("a") { disposed.incrementAndGet() }
            fiber.track("b") { disposed.incrementAndGet() }
        }
        assertEquals(BnmFiberState.ACTIVE, fiber.state)
        assertEquals(2, fiber.size())

        val removed = fiber.reload { fiber.track("c") { disposed.incrementAndGet() } }
        assertEquals(2, removed)
        assertEquals(2, disposed.get())
        assertEquals(1, fiber.size())

        fiber.reload { throw IllegalStateException("装载块炸了") }
        assertEquals(BnmFiberState.FAILED, fiber.state)
        assertEquals("装载块炸了", fiber.lastError)
    }

    // ── A4：isolate 按服务名分域 ───────────────────────────────────────────

    @Test
    fun `isolate 只隔离同名服务，其余照旧往上找`() {
        val services = BnmServices()
        services.provide("root", "tools", "rootTools")
        services.provide("root", "render", "rootRender")

        val realm = BnmRealm("isolate(tools)", BnmRealm.ROOT, "tools", "s1")
        services.provideIn(realm, "other", "tools", "isoTools")

        assertEquals("isoTools", services.getIn(realm, "tools"))
        assertEquals("rootTools", services.getIn(BnmRealm.ROOT, "tools"))
        // 没被隔离的名字还是看根域
        assertEquals("rootRender", services.getIn(realm, "render"))
        // 槽位：隔离的与默认的分开
        assertEquals("iso:s1:tools", services.symbolOf(realm, "tools"))
        assertEquals("svc:tools", services.symbolOf(BnmRealm.ROOT, "tools"))
    }

    @Test
    fun `ctx isolate 派生不改父 ctx，撤销后恢复`() {
        val services = BnmServices()
        val parent = ctx(services = services)
        services.provide("root", "tools", "rootTools")

        val iso = parent.isolate("tools")
        val handle = iso.provide("tools", "isoTools")
        assertEquals("isoTools", iso.get("tools"))
        assertEquals("rootTools", parent.get("tools"))

        // 隔离是"按服务名"的：撤销后本域槽位空了就是空，不会偷偷回落到根域（对齐 Cordis）
        handle.dispose()
        assertNull(iso.get("tools"))
        assertEquals("rootTools", parent.get("tools"))
    }

    @Test
    fun `重复 provide 默认抛错，显式 override 才顶掉并可恢复`() {
        val services = BnmServices()
        services.provide("p1", "cap", "first")
        try {
            services.provide("p2", "cap", "second")
            fail("同槽位重复注册应该直接抛（对齐 Cordis）")
        } catch (expected: IllegalStateException) {
        }
        assertEquals("first", services.get("cap"))
        assertEquals("p1", services.providerOf("cap"))

        val second = services.provide("p2", "cap", "second", override = true)
        assertEquals("second", services.get("cap"))
        assertEquals("p2", services.providerOf("cap"))

        second.dispose()
        assertEquals("first", services.get("cap"))
    }

    @Test
    fun `ctx 上重复 provide 抛错会传到调用方，不被 effect 吞掉`() {
        val services = BnmServices()
        val parent = ctx(services = services)
        parent.provide("cap", "a")
        try {
            parent.provide("cap", "b")
            fail("重复 provide 应该抛到调用方")
        } catch (expected: IllegalStateException) {
        }
        val handle = parent.provideOrOverride("cap", "b")
        assertEquals("b", parent.get("cap"))
        handle.dispose()
        assertEquals("a", parent.get("cap"))
    }

    // ── A8：配置模式（Config schema） ──────────────────────────────────────

    @Test
    fun `配置模式：必填 类型 枚举 都对得上才算通过`() {
        val schema = BnmConfigSchema.of(
            JSONObject(
                """{
                  "type": "object",
                  "required": ["名称"],
                  "properties": {
                    "名称": { "type": "string", "minLength": 2 },
                    "模式": { "type": "string", "enum": ["快速", "完整"], "default": "快速" },
                    "重试": { "type": "integer", "min": 0, "max": 5, "default": 2 },
                    "开关": { "type": "boolean", "default": true }
                  }
                }"""
            )
        )
        assertEquals(emptyList<String>(), schema.validate(JSONObject().put("名称", "工具")))

        val problems = schema.validate(JSONObject().put("名称", "x").put("模式", "随便").put("重试", 9))
        assertEquals(3, problems.size)
        assertTrue(problems.any { it.contains("至少 2 个字符") })
        assertTrue(problems.any { it.contains("只能是 快速/完整") })
        assertTrue(problems.any { it.contains("不能大于 5") })

        assertTrue(schema.validate(JSONObject()).any { it.contains("必填") })
    }

    @Test
    fun `配置模式：填默认值递归生效，不改原对象`() {
        val schema = BnmConfigSchema.of(
            JSONObject(
                """{
                  "type": "object",
                  "properties": {
                    "模式": { "type": "string", "default": "快速" },
                    "子": { "type": "object", "properties": { "深度": { "type": "integer", "default": 3 } } }
                  }
                }"""
            )
        )
        val raw = JSONObject()
        val filled = schema.applyDefaults(raw)
        assertEquals("快速", filled.getString("模式"))
        assertEquals(3, filled.getJSONObject("子").getInt("深度"))
        assertEquals(0, raw.length())
    }

    @Test
    fun `Service 基类按配置模式填默认值并校验`() {
        // 空配置 → 默认值填上
        val filled = SchemaService(ctx(), JSONObject())
        assertEquals("快速", filled.config.getString("模式"))
        assertEquals(emptyList<String>(), filled.validate())

        // 值给错了 → 校验报出来
        val bad = SchemaService(ctx(), JSONObject().put("模式", "错误的值"))
        assertEquals(1, bad.validate().size)
    }

    @Test
    fun `Registry 插件配置校验不过就不跑，fiber 进 FAILED`() {
        val parent = ctx()
        val ran = AtomicInteger()
        val fiber = parent.plugin(
            BnmRegistryService.BnmSubPlugin(
                body = { _, _ -> ran.incrementAndGet() },
                name = "schema.child",
                schema = BnmConfigSchema.of(
                    JSONObject("""{"type":"object","required":["名称"]}""")
                )
            ),
            JSONObject()
        )
        assertEquals(0, ran.get())
        assertEquals(BnmFiberState.FAILED, fiber.state)
        assertTrue(fiber.lastError.orEmpty().contains("配置校验失败"))
    }

    // ── A2：accessor / mixin / set ─────────────────────────────────────────

    @Test
    fun `accessor 计算型服务：没人提供时按需算`() {
        val services = BnmServices()
        val parent = ctx(services = services)
        var computed = 0
        parent.accessor("now") {
            computed++
            "v" + computed
        }
        assertEquals("v1", parent.get("now"))
        assertTrue(parent.hasService("now"))
        assertEquals("v2", parent.get("now"))
        assertEquals(2, computed)
    }

    @Test
    fun `mixin 把服务成员挂到 ctx 上，可撤销`() {
        val parent = ctx()
        parent.provide("greeter", Greeter())
        val handle = parent.mixin("greeter", listOf("greet"))
        assertEquals("hi bnm", parent.call("greet", "bnm"))
        assertTrue(parent.mixinNames().contains("greet"))

        handle.dispose()
        assertFalse(parent.mixinNames().contains("greet"))
        try {
            parent.call("greet", "bnm")
            fail("撤销后不该还能调")
        } catch (expected: IllegalStateException) {
        }
    }

    @Test
    fun `set 只能改自己 provide 过的服务`() {
        val services = BnmServices()
        val mine = ctx(services = services)
        val other = ctx(id = "other", services = services)
        mine.provide("cap", "a")

        mine.set("cap", "b")
        assertEquals("b", services.get("cap"))

        try {
            other.set("cap", "c")
            fail("别人的服务不该能 set")
        } catch (expected: IllegalStateException) {
        }
        assertEquals("b", services.get("cap"))

        try {
            mine.set("missing", "x")
            fail("没 provide 过的名字不该能 set")
        } catch (expected: IllegalStateException) {
        }
    }

    // ── A3 / A5：extend / intercept / resolveConfig ────────────────────────

    @Test
    fun `resolveConfig 内层拦截胜过外层，插件自身配置优先级最低`() {
        val parent = ctx(config = JSONObject().put("b", 0).put("c", 0))
        val outer = parent.intercept("svc", JSONObject().put("a", 1).put("b", 1))
        val inner = outer.intercept("svc", JSONObject().put("b", 2))

        val merged = inner.resolveConfig("svc")
        assertEquals(1, merged.getInt("a"))
        assertEquals(2, merged.getInt("b"))
        assertEquals(0, merged.getInt("c"))
        // 父 ctx 不受影响
        assertEquals(0, parent.resolveConfig("svc").getInt("b"))
    }

    @Test
    fun `extend 派生的 ctx 共享 fiber，但能换域与拦截层`() {
        val parent = ctx()
        val child = parent.extend()
        assertEquals(parent.fiber, child.fiber)
        assertEquals(parent.pluginId, child.pluginId)
        assertNull(child.parent?.parent)
        assertEquals(parent, child.parent)
    }

    // ── A9 / A10：inject 依赖驱动 ──────────────────────────────────────────

    @Test
    fun `inject 服务齐了激活，服务走了回滚`() {
        val services = BnmServices()
        val parent = ctx(services = services)
        val activated = AtomicInteger()
        val disposed = AtomicInteger()

        parent.inject("cap") { child ->
            activated.incrementAndGet()
            child.onDispose { disposed.incrementAndGet() }
        }
        assertEquals(0, activated.get())

        val handle = services.provide("p", "cap", "v")
        assertEquals(1, activated.get())
        assertEquals(0, disposed.get())

        handle.dispose()
        assertEquals(1, disposed.get())

        services.provide("p", "cap", "v2")
        assertEquals(2, activated.get())
    }

    @Test
    fun `using 是 inject 的别名`() {
        val services = BnmServices()
        val parent = ctx(services = services)
        val hits = AtomicInteger()
        parent.using("cap") { hits.incrementAndGet() }
        assertEquals(0, hits.get())
        services.provide("p", "cap", "v")
        assertEquals(1, hits.get())
    }

    @Test
    fun `严格读：提供方非 ACTIVE 时算缺席`() {
        val services = BnmServices()
        services.provide("p1", "cap", "v")
        services.providerActiveProbe = { providerId -> providerId == "p2" }
        assertNull(services.getActive(BnmRealm.ROOT, "cap"))
        assertEquals("v", services.getIn(BnmRealm.ROOT, "cap"))
        assertNotNull(services.get("cap"))
    }

    // ── A11：ctx.plugin 三形态 ─────────────────────────────────────────────

    @Test
    fun `ctx plugin 支持函数 对象 显式三种形态`() {
        val parent = ctx()

        val fn = AtomicInteger()
        parent.plugin({ _: BnmContext, _: JSONObject -> fn.incrementAndGet() })
        assertEquals(1, fn.get())

        val applyObject = SampleApply()
        parent.plugin(applyObject)
        assertEquals(1, applyObject.applied)

        val explicit = AtomicInteger()
        parent.plugin(BnmRegistryService.BnmSubPlugin({ _, _ -> explicit.incrementAndGet() }, "demo"))
        assertEquals(1, explicit.get())
        assertEquals(3, parent.registry.size)
    }

    @Test
    fun `ctx plugin 支持构造类形态`() {
        SampleConstructed.instances.set(0)
        val parent = ctx()
        parent.plugin(SampleConstructed::class)
        assertEquals(1, SampleConstructed.instances.get())
        assertNotNull(parent.registry.get(SampleConstructed::class))
    }

    @Test
    fun `子插件 inject：服务到齐才激活，服务走了挂起，回来再激活`() {
        val services = BnmServices()
        val parent = ctx(services = services)
        val activated = AtomicInteger()
        val disposed = AtomicInteger()

        val fiber = parent.plugin(
            BnmRegistryService.BnmSubPlugin(
                name = "child",
                inject = listOf("cap"),
                body = { child, _ ->
                    activated.incrementAndGet()
                    child.onDispose { disposed.incrementAndGet() }
                }
            )
        )
        assertEquals(BnmFiberState.PENDING, fiber.state)

        val handle = services.provide("p", "cap", "v")
        assertEquals(BnmFiberState.ACTIVE, fiber.state)
        assertEquals(1, activated.get())

        handle.dispose()
        assertEquals(BnmFiberState.PENDING, fiber.state)
        assertEquals(1, disposed.get())

        services.provide("p", "cap", "v2")
        assertEquals(2, activated.get())
        assertEquals(BnmFiberState.ACTIVE, fiber.state)
    }

    @Test
    fun `父 fiber 卸载时子插件跟着卸载`() {
        val parent = ctx()
        val parentFiber = parent.fiber
        val child = parent.plugin(BnmRegistryService.BnmSubPlugin({ _, _ -> }, "child"))
        assertEquals(BnmFiberState.ACTIVE, child.state)

        parentFiber.unload()
        assertEquals(BnmFiberState.DISPOSED, child.state)
    }

    @Test
    fun `registry delete 卸载子插件并从表里移除`() {
        val parent = ctx()
        val sub = BnmRegistryService.BnmSubPlugin({ _, _ -> }, "child")
        val child = parent.plugin(sub)
        assertEquals(1, parent.registry.size)
        assertEquals(1, parent.registry.delete(sub))
        assertEquals(BnmFiberState.DISPOSED, child.state)
        assertEquals(0, parent.registry.size)
    }

    // ── A8：Service 基类 ───────────────────────────────────────────────────

    @Test
    fun `Service 基类构造即注册，dispose 即注销`() {
        val services = BnmServices()
        val parent = ctx(services = services)
        val service = CapService(parent)
        assertTrue(parent.hasService("cap.test"))
        // 提供方是"哪个插件"，不是服务名
        assertEquals("test.plugin", services.providerOf("cap.test"))

        service.start()
        assertTrue(service.started)

        service.dispose()
        assertFalse(parent.hasService("cap.test"))
    }

    // ── A12 / A13：事件 ────────────────────────────────────────────────────

    @Test
    fun `once 只收一次`() {
        val parent = ctx()
        val hits = AtomicInteger()
        parent.once("ping") { hits.incrementAndGet() }
        parent.events.emit("ping")
        parent.events.emit("ping")
        assertEquals(1, hits.get())
    }

    @Test
    fun `事件模式登记：同事件两种模式直接抛`() {
        val bus = BnmEventBus()
        bus.on("owner", "evt") { }
        assertEquals(BnmEventMode.EMIT, bus.modeOf("evt"))
        try {
            bus.bail("evt")
            fail("同一个事件不该能用两种模式分发")
        } catch (expected: IllegalStateException) {
        }
        bus.emit("evt")
        assertEquals(1, bus.declarations().size)
    }

    // ── A14 / A15：timer / logger ─────────────────────────────────────────

    @Test
    fun `timer 卸载后不再触发`() {
        val fiber = BnmFiber("timer")
        val timer = BnmTimer(fiber)
        val hits = AtomicInteger()
        timer.interval(30L) { hits.incrementAndGet() }
        Thread.sleep(150L)
        val before = hits.get()
        assertTrue("定时器应该跑过", before >= 1)

        fiber.unload()
        // Let any in-flight tick that started before unload finish, then assert no new ticks arrive.
        Thread.sleep(60L)
        val afterUnload = hits.get()
        Thread.sleep(150L)
        assertEquals(afterUnload, hits.get())
    }

    @Test
    fun `logger 带来源前缀并按等级过滤`() {
        val lines = ArrayList<String>()
        val parent = BnmContext(
            pluginId = "demo",
            manifest = BnmPluginManifest("demo", "demo"),
            hostContext = fakeContext(),
            config = JSONObject(),
            services = BnmServices(),
            events = BnmEventBus(),
            effects = BnmFiber("demo"),
            logSink = { line -> lines += line }
        )
        val logger = parent.logger("bct")
        logger.info("起来了吗")
        assertEquals("[bct] 起来了吗", lines.first())
        assertEquals(parent.logger, parent.logger)

        logger.minLevel = BnmLogger.Level.ERROR
        logger.debug("这条不该出现")
        assertEquals(1, lines.size)
    }

    // ── A16：内省 ──────────────────────────────────────────────────────────

    @Test
    fun `root fiber registry reflect 四件内省句柄都在`() {
        val parent = ctx()
        val child = parent.isolate("cap")
        assertEquals(parent, child.root)
        assertEquals(parent.fiber, child.fiber)
        assertEquals(parent.registry, child.registry)
        assertNotNull(child.reflect)
        assertEquals(parent, child.parent)
        assertTrue(parent.reflect.keys().isEmpty())
    }

    // ── 测试用桩 ───────────────────────────────────────────────────────────

    class Greeter {
        fun greet(name: String): String = "hi " + name
    }

    class SampleApply {
        var applied = 0

        fun apply(ctx: BnmContext, config: JSONObject) {
            applied++
            ctx.provide("apply.object", applied)
        }
    }

    class SampleConstructed(ctx: BnmContext, config: JSONObject) {
        init {
            instances.incrementAndGet()
            ctx.provide("apply.class", config.optString("name", "constructed"))
        }

        companion object {
            val instances = AtomicInteger()
        }
    }

    class SchemaService(ctx: BnmContext, rawConfig: JSONObject) : BnmService(
        ctx,
        "schema.test",
        rawConfig,
        BnmConfigSchema.of(
            JSONObject(
                """{
                  "type": "object",
                  "properties": { "模式": { "type": "string", "enum": ["快速", "完整"], "default": "快速" } }
                }"""
            )
        )
    )

    class CapService(ctx: BnmContext) : BnmService(ctx, "cap.test") {
        var started = false

        override fun start() {
            started = true
        }
    }
}
