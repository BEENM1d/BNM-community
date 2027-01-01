package com.beenm.bnm

import com.beenm.bnm.core.BnmActionEnvironment
import com.beenm.bnm.core.script.BnmScriptEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内嵌 JS 脚本引擎：用户直接写可执行代码时的最小能力（动作、页面、事件、偏好读写）。
 */
class BnmScriptEngineTest {

    private class FakeEnv : BnmActionEnvironment {
        val prefs = mutableMapOf<String, String>()
        val toasts = mutableListOf<String>()
        override fun getPref(key: String): String = prefs[key].orEmpty()
        override fun setPref(key: String, value: String) { prefs[key] = value }
        override fun toast(message: String) { toasts += message }
        override fun navigate(routeId: String): Boolean = true
        override fun copyText(label: String, text: String) = Unit
        override fun openUrl(url: String): Boolean = true
        override fun runCommand(command: String): String? = null
        override fun runBct(presetTitle: String, content: String): String? = null
        override fun sendKey(keyName: String): String? = null
        override fun runCustomAction(name: String, args: String): String? = null
    }

    private fun engineWith(code: String, env: FakeEnv, logs: MutableList<String>): BnmScriptEngine {
        val engine = BnmScriptEngine(pluginId = "user.script", logSink = { logs += it }, actionEnvProvider = { env })
        val error = engine.eval("demo.js", code)
        assertEquals(null, error)
        return engine
    }

    @Test
    fun `script can register an action and be called`() {
        val env = FakeEnv()
        val logs = mutableListOf<String>()
        val engine = engineWith(
            """
            bnm.registerAction("greet", function (args) {
              bnm.toast("你好 " + args);
              bnm.setPref("上次调用", args);
              return "greet:" + args;
            });
            """.trimIndent(),
            env, logs
        )

        assertTrue(engine.registeredHandlerNames().contains("greet"))
        val result = engine.callAction("greet", "世界")

        assertEquals("greet:世界", result)
        assertEquals(listOf("你好 世界"), env.toasts)
        assertEquals("世界", env.prefs["上次调用"])
    }

    @Test
    fun `script can define a page rendered by the declarative renderer`() {
        val env = FakeEnv()
        val logs = mutableListOf<String>()
        val engine = engineWith(
            """
            bnm.definePage({
              id: "user.script.page",
              title: "脚本页面",
              homeTile: true,
              blocks: [
                { "类型": "标题", "文本": "脚本生成的标题" },
                { "类型": "按钮", "文本": "点我", "动作": [ { "类型": "提示", "文本": "来自脚本" } ] }
              ]
            });
            """.trimIndent(),
            env, logs
        )

        assertEquals(1, engine.definedPages.size)
        val page = engine.definedPages.first()
        assertEquals("user.script.page", page.id)
        assertEquals("脚本页面", page.title)
        assertEquals(2, page.blocks.size)
    }

    @Test
    fun `script can read prefs and subscribe to events`() {
        val env = FakeEnv()
        env.prefs["名字"] = "小明"
        val logs = mutableListOf<String>()
        val engine = engineWith(
            """
            bnm.on("bct.presets.changed", function (payload) {
              bnm.toast("事件来了:" + payload);
            });
            bnm.registerAction("readName", function () { return bnm.getPref("名字"); });
            """.trimIndent(),
            env, logs
        )

        assertEquals("小明", engine.callAction("readName", ""))
        assertEquals(1, engine.dispatchEvent("bct.presets.changed", "x"))
        assertTrue(env.toasts.contains("事件来了:x"))
    }

    @Test
    fun `script syntax error is reported instead of crashing`() {
        val env = FakeEnv()
        val logs = mutableListOf<String>()
        val engine = BnmScriptEngine("user.bad", { logs += it }, { env })

        val error = engine.eval("bad.js", "function broken( {")

        assertNotNull(error)
        assertTrue(error!!.contains("脚本出错"))
    }

    @Test
    fun `script can call execution chain and gets friendly error without overlay`() {
        val env = FakeEnv()
        val logs = mutableListOf<String>()
        val engine = engineWith(
            """
            bnm.registerAction("runCmd", function () { return String(bnm.runCommand("say hi")); });
            """.trimIndent(),
            env, logs
        )

        val result = engine.callAction("runCmd", "")
        // 约定：空串=成功（FakeEnv 返回 null 即成功）
        assertEquals("", result)
    }
}
