package com.beenm.bnm.core.engines

import android.content.Context
import android.content.ContextWrapper
import com.beenm.bnm.core.BnmPluginManifest
import com.beenm.bnm.core.kernel.BnmContext
import com.beenm.bnm.core.kernel.BnmEventBus
import com.beenm.bnm.core.kernel.BnmFiber
import com.beenm.bnm.core.kernel.BnmServices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

/**
 * P3 引擎 seam 的回归闸门：Definition / Provider / Consumer 三角色可替换。
 *
 * 这里不启动 Android 宿主，只验证 seam 的公共语义：
 *   - 全部 key 稳定、唯一、带 `engine.` 前缀；
 *   - 默认提供方注册后能被外部提供方显式覆盖；
 *   - 覆盖方卸载后默认实现恢复（注册可逆）；
 *   - `BnmContext` 的 Definition 重载与字符串入口等价。
 */
class BnmEngineSeamsTest {

    private fun fakeContext(): Context = ContextWrapper(null)

    private fun context(services: BnmServices): BnmContext = BnmContext(
        pluginId = "test.plugin",
        manifest = BnmPluginManifest(id = "test.plugin", name = "测试插件"),
        hostContext = fakeContext(),
        config = JSONObject(),
        services = services,
        events = BnmEventBus(),
        effects = BnmFiber("test.plugin"),
        logSink = {}
    )

    @Test
    fun `引擎 seam 的 key 稳定且唯一`() {
        val keys = BnmEngineDefinitions.all.map { it.key }
        assertEquals(
            listOf(
                "engine.completion",
                "engine.bct",
                "engine.update",
                "engine.analytics",
                "engine.security",
                "engine.keyauth",
                "engine.shell-backends",
                "engine.overlay-panel-renderers",
                "engine.dialogs",
                "engine.assets",
                "engine.notify",
                "engine.accessibility"
            ),
            keys
        )
        assertEquals(keys.size, keys.distinct().size)
        keys.forEach { key ->
            assertTrue("引擎 key 必须以 engine. 开头：" + key, key.startsWith("engine."))
        }
        assertTrue(BnmEngineDefinitions.all.all { it.apiVersion == 1 })
    }

    @Test
    fun `每个 seam 都支持默认提供方 - 外部覆盖 - 卸载恢复`() {
        BnmEngineDefinitions.all.forEach { definition ->
            val services = BnmServices()
            val defaultImpl = Any()
            val overrideImpl = Any()

            val defaultHandle = services.provide("default.engine", definition.key, defaultImpl)
            assertSame(definition.key, defaultImpl, services.get(definition.key))

            val overrideHandle = services.provide(
                providerId = "external.engine",
                key = definition.key,
                instance = overrideImpl,
                override = true
            )
            assertSame(definition.key, overrideImpl, services.get(definition.key))
            assertEquals("external.engine", services.providerOf(definition.key))

            overrideHandle.dispose()
            assertSame(definition.key, defaultImpl, services.get(definition.key))
            assertEquals("default.engine", services.providerOf(definition.key))

            defaultHandle.dispose()
            assertNull(services.get(definition.key))
        }
    }

    @Test
    fun `ctx 的 Definition 重载与字符串入口等价且覆盖可撤销`() {
        val services = BnmServices()
        val ctx = context(services)
        val defaultImpl = Any()
        val overrideImpl = Any()
        val defaultCompletion = dummyCompletion(defaultImpl)
        val overrideCompletion = dummyCompletion(overrideImpl)

        val defaultHandle = ctx.provide(BnmEngineDefinitions.completion, defaultCompletion)
        assertSame(defaultCompletion, ctx.require(BnmEngineDefinitions.completion))
        assertTrue(ctx.hasService(BnmEngineDefinitions.completion))

        val overrideHandle = ctx.provideOrOverride(
            BnmEngineDefinitions.completion,
            overrideCompletion
        )
        assertSame(overrideCompletion, ctx.require(BnmEngineDefinitions.completion))
        assertEquals("test.plugin", services.providerOf(BnmEngineDefinitions.completion.key))

        overrideHandle.dispose()
        assertSame(defaultCompletion, ctx.require(BnmEngineDefinitions.completion))

        defaultHandle.dispose()
        assertNull(ctx.service(BnmEngineDefinitions.completion))
    }

    private fun dummyCompletion(marker: Any): BnmCompletionEngine = object : BnmCompletionEngine {
        override fun complete(source: String): BnmCompletionResult = BnmCompletionResult(
            mode = BnmCompletionMode.UNINITIALIZED,
            prompt = marker.toString(),
            help = "",
            canFinish = false,
            candidates = emptyList()
        )
    }
}
