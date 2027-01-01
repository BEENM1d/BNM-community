package com.beenm.bnm.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 动作执行环境：宿主实现它，把"提示/跳转/写设置/复制/开链接/执行命令/BCT/发按键/插件动作"
 * 接到真实能力上。测试里可以用假的实现，所以这一层完全可单测。
 */
interface BnmActionEnvironment {
    /** 读取插件自己的设置命名空间 */
    fun getPref(key: String): String
    fun setPref(key: String, value: String)
    fun toast(message: String)

    /** 返回 false 表示这个路由/链接不存在，方便页面给出提示 */
    fun navigate(routeId: String): Boolean
    fun copyText(label: String, text: String)
    fun openUrl(url: String): Boolean

    /** 需要悬浮窗/授权引擎在跑；不可用时返回错误文案 */
    fun runCommand(command: String): String?
    fun runBct(presetTitle: String, content: String): String?
    fun sendKey(keyName: String): String?

    /** 代码插件注册的自定义动作；没注册返回 null */
    fun runCustomAction(name: String, args: String): String?
}

/**
 * 命令/BCT/按键执行能力：由悬浮窗宿主实现并注册成服务。
 * 声明式页面里的"执行命令/执行 BCT/发按键"都走它；没有实现时页面会给出友好提示。
 * 返回值：null 表示成功，非 null 是错误文案。
 */
interface BnmCommandExecution {
    fun runCommand(command: String): String?
    fun runBct(presetTitle: String, content: String): String?
    fun sendKey(keyName: String): String?
}

/**
 * 环境工厂：每个插件一个命名空间，页面里的设置项互不干扰。
 * 宿主在启动时注册一个实现，声明式页面按插件 id 取自己的环境。
 */
interface BnmActionEnvironmentFactory {
    fun forNamespace(namespace: String): BnmActionEnvironment
}

/**
 * 动作链执行器（轻量"脚本层"）：
 *  - 支持 `{pref:键}` `{time}` `{date}` 占位符；
 *  - 支持条件（等于/非空/为空/数值比较）；
 *  - 每一步的失败都写进结果列表，页面可以直接展示"刚刚做了什么"。
 */
class BnmActionRunner(private val env: BnmActionEnvironment) {

    data class Step(val source: BnmAction, val message: String, val success: Boolean)

    fun run(actions: List<BnmAction>): List<Step> {
        val steps = mutableListOf<Step>()
        actions.forEach { action -> steps += runOne(action) }
        return steps
    }

    fun runOne(action: BnmAction): Step = when (action) {
        is BnmAction.Toast -> {
            val text = resolveTemplate(action.text)
            env.toast(text)
            Step(action, "提示：" + text, true)
        }

        is BnmAction.Navigate -> {
            val route = resolveTemplate(action.route).trim()
            val ok = env.navigate(route)
            Step(action, if (ok) "已跳转：" + route else "没有这个页面：" + route, ok)
        }

        is BnmAction.SetPref -> {
            val value = resolveTemplate(action.value)
            env.setPref(action.key.trim(), value)
            Step(action, "已保存设置 " + action.key.trim() + " = " + value, true)
        }

        is BnmAction.Copy -> {
            val text = resolveTemplate(action.text)
            if (text.isEmpty()) {
                Step(action, "没有可复制的内容", false)
            } else {
                env.copyText(action.label.ifBlank { "BNM" }, text)
                Step(action, "已复制 " + text.length + " 个字符", true)
            }
        }

        is BnmAction.OpenUrl -> {
            val url = resolveTemplate(action.url).trim()
            val ok = url.isNotEmpty() && env.openUrl(url)
            Step(action, if (ok) "已打开链接" else "链接无效或打不开：" + url, ok)
        }

        is BnmAction.RunCommand -> {
            val command = resolveTemplate(action.command).trim()
            if (command.isEmpty()) {
                Step(action, "命令是空的", false)
            } else {
                val error = env.runCommand(command)
                Step(action, if (error == null) "已执行命令：" + command else error, error == null)
            }
        }

        is BnmAction.RunBct -> {
            val presetTitle = resolveTemplate(action.presetTitle).trim()
            val content = resolveTemplate(action.content)
            if (presetTitle.isEmpty() && content.isBlank()) {
                Step(action, "BCT 预设和内容都是空的", false)
            } else {
                val error = env.runBct(presetTitle, content)
                Step(action, if (error == null) "已执行 BCT" + (if (presetTitle.isNotEmpty()) "：" + presetTitle else "") else error, error == null)
            }
        }

        is BnmAction.SendKey -> {
            val key = resolveTemplate(action.key).trim()
            if (key.isEmpty()) {
                Step(action, "按键是空的", false)
            } else {
                val error = env.sendKey(key)
                Step(action, if (error == null) "已发送按键：" + key else error, error == null)
            }
        }

        is BnmAction.Custom -> {
            val name = resolveTemplate(action.name).trim()
            val args = resolveTemplate(action.args)
            val output = if (name.isEmpty()) null else env.runCustomAction(name, args)
            when {
                name.isEmpty() -> Step(action, "插件动作没有名字", false)
                output == null -> Step(action, "没有这个插件动作：" + name, false)
                else -> Step(action, output, true)
            }
        }

        is BnmAction.If -> {
            val matched = evaluate(action.condition)
            val branch = if (matched) action.thenActions else action.elseActions
            val label = if (matched) "条件成立" else "条件不成立"
            if (branch.isEmpty()) {
                Step(action, label + "，没有要执行的动作", true)
            } else {
                val inner = run(branch)
                val failures = inner.count { !it.success }
                Step(
                    source = action,
                    message = label + "：" + inner.joinToString("；") { it.message },
                    success = failures == 0
                )
            }
        }
    }

    fun evaluate(condition: BnmCondition): Boolean = when (condition) {
        is BnmCondition.PrefEquals -> env.getPref(condition.key) == resolveTemplate(condition.value)
        is BnmCondition.PrefNotBlank -> env.getPref(condition.key).isNotBlank()
        is BnmCondition.PrefBlank -> env.getPref(condition.key).isBlank()
        is BnmCondition.PrefCompare -> {
            val left = env.getPref(condition.key).trim().toDoubleOrNull()
            val right = resolveTemplate(condition.value).trim().toDoubleOrNull()
            if (left == null || right == null) {
                false
            } else {
                when (condition.op) {
                    ">" -> left > right
                    "<" -> left < right
                    ">=" -> left >= right
                    "<=" -> left <= right
                    else -> false
                }
            }
        }
    }

    /** 占位符：`{pref:键}` / `{time}` / `{date}` */
    fun resolveTemplate(text: String): String {
        if (text.isEmpty() || !text.contains('{')) return text
        val builder = StringBuilder()
        var index = 0
        while (index < text.length) {
            val start = text.indexOf('{', index)
            if (start < 0) {
                builder.append(text, index, text.length)
                break
            }
            val end = text.indexOf('}', start + 1)
            if (end < 0) {
                builder.append(text, index, text.length)
                break
            }
            builder.append(text, index, start)
            val token = text.substring(start + 1, end).trim()
            builder.append(resolveToken(token))
            index = end + 1
        }
        return builder.toString()
    }

    private fun resolveToken(token: String): String {
        val lower = token.lowercase(Locale.US)
        return when {
            lower.startsWith("pref:") -> env.getPref(token.substring(5).trim())
            lower == "time" || token == "时间" -> SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            lower == "date" || token == "日期" -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            else -> "{" + token + "}"
        }
    }
}
