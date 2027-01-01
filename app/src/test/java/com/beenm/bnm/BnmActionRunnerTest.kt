package com.beenm.bnm

import com.beenm.bnm.core.BnmAction
import com.beenm.bnm.core.BnmActionEnvironment
import com.beenm.bnm.core.BnmActionRunner
import com.beenm.bnm.core.BnmCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 动作链执行器（轻量脚本层）：占位符、条件、各动作的分发与失败提示。
 */
class BnmActionRunnerTest {

    private class FakeEnv : BnmActionEnvironment {
        val prefs = mutableMapOf<String, String>()
        val toasts = mutableListOf<String>()
        val copied = mutableListOf<String>()
        val commands = mutableListOf<String>()
        var customResult: String? = null

        override fun getPref(key: String): String = prefs[key].orEmpty()
        override fun setPref(key: String, value: String) { prefs[key] = value }
        override fun toast(message: String) { toasts += message }
        override fun navigate(routeId: String): Boolean = routeId == "music" || routeId == "settings"
        override fun copyText(label: String, text: String) { copied += text }
        override fun openUrl(url: String): Boolean = url.startsWith("https://")
        override fun runCommand(command: String): String? { commands += command; return null }
        override fun runBct(presetTitle: String, content: String): String? = null
        override fun sendKey(keyName: String): String? = "需要先在首页打开悬浮窗：命令执行 / BCT 执行 / 发按键都依赖悬浮窗服务"
        override fun runCustomAction(name: String, args: String): String? =
            if (name == "known") "插件动作 " + args + " 执行完成" else customResult
    }

    @Test
    fun `toast resolves pref placeholder`() {
        val env = FakeEnv()
        env.prefs["名字"] = "小明"
        val runner = BnmActionRunner(env)

        val steps = runner.run(listOf(BnmAction.Toast("你好 {pref:名字}")))

        assertEquals(listOf("你好 小明"), env.toasts)
        assertTrue(steps.all { it.success })
    }

    @Test
    fun `navigate fails with friendly message for unknown route`() {
        val env = FakeEnv()
        val runner = BnmActionRunner(env)

        val steps = runner.run(listOf(BnmAction.Navigate("music"), BnmAction.Navigate("not.exists")))

        assertTrue(steps[0].success)
        assertFalse(steps[1].success)
        assertTrue(steps[1].message.contains("没有这个页面"))
    }

    @Test
    fun `setPref and conditions work together`() {
        val env = FakeEnv()
        val runner = BnmActionRunner(env)

        runner.run(listOf(BnmAction.SetPref("计数", "3")))
        assertEquals("3", env.prefs["计数"])
        assertTrue(runner.evaluate(BnmCondition.PrefCompare("计数", ">", "2")))
        assertFalse(runner.evaluate(BnmCondition.PrefCompare("计数", ">", "5")))
        assertTrue(runner.evaluate(BnmCondition.PrefNotBlank("计数")))
        assertTrue(runner.evaluate(BnmCondition.PrefEquals("计数", "3")))
    }

    @Test
    fun `if action runs matching branch only`() {
        val env = FakeEnv()
        env.prefs["开关"] = "true"
        val runner = BnmActionRunner(env)

        runner.run(
            listOf(
                BnmAction.If(
                    condition = BnmCondition.PrefEquals("开关", "true"),
                    thenActions = listOf(BnmAction.Toast("开了")),
                    elseActions = listOf(BnmAction.Toast("关了"))
                )
            )
        )

        assertEquals(listOf("开了"), env.toasts)
    }

    @Test
    fun `command bct and key report failure when overlay unavailable`() {
        val env = FakeEnv()
        val runner = BnmActionRunner(env)

        val command = runner.runOne(BnmAction.RunCommand("say hi"))
        val key = runner.runOne(BnmAction.SendKey("KEYCODE_ESCAPE"))

        assertTrue(command.success)
        assertEquals(listOf("say hi"), env.commands)
        assertFalse(key.success)
        assertTrue(key.message.contains("悬浮窗"))
    }

    @Test
    fun `custom action resolves through registry`() {
        val env = FakeEnv()
        val runner = BnmActionRunner(env)

        val ok = runner.runOne(BnmAction.Custom("known", "参数"))
        val missing = runner.runOne(BnmAction.Custom("unknown", ""))

        assertTrue(ok.success)
        assertEquals("插件动作 参数 执行完成", ok.message)
        assertFalse(missing.success)
        assertTrue(missing.message.contains("没有这个插件动作"))
    }

    @Test
    fun `empty values are rejected instead of silently succeeding`() {
        val env = FakeEnv()
        val runner = BnmActionRunner(env)

        assertFalse(runner.runOne(BnmAction.Copy("")).success)
        assertFalse(runner.runOne(BnmAction.RunCommand("")).success)
        assertFalse(runner.runOne(BnmAction.OpenUrl("not-a-url")).success)
    }
}
