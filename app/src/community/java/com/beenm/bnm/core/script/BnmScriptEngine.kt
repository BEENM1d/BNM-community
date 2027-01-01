package com.beenm.bnm.core.script

import com.beenm.bnm.core.BnmActionEnvironment
import com.beenm.bnm.core.BnmDeclarativePage
import com.beenm.bnm.core.BnmDeclarativeUiParser
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import com.beenm.bnm.core.ui.toast

/**
 * 脚本扩展：**直接写可执行代码**，不用编译 APK、不用做成 dex。
 *
 * 用户在 `BNM/插件/<插件id>/scripts` 目录里的 .js 文件（例如 hello.js）` 里写 JavaScript，插件加载时执行；
 * 脚本可以：
 *   - 注册自定义动作：bnm.registerAction("名字", fn)，JSON 页面里用「插件动作」调用；
 *   - 动态定义页面：bnm.definePage({ id, title, blocks: [...] })，直接生成真实界面；
 *   - 订阅事件：bnm.on("theme.changed", fn)；
 *   - 调宿主能力：toast / navigate / getPref / setPref / copy / openUrl；
 *   - 调执行链：runCommand / sendKey（依赖悬浮窗服务）；
 *
 * 引擎是 Rhino（纯 Java，无 native 依赖）；每个插件一个作用域，互不干扰；
 * 出错只影响该插件自己，错误文案会进插件管理页的内核日志。
 */
class BnmScriptEngine(
    private val pluginId: String,
    private val logSink: (String) -> Unit,
    private val actionEnvProvider: () -> BnmActionEnvironment?
) {
    private val lock = Any()
    private var scope: Scriptable? = null
    private var initialized = false

    /** 脚本注册的自定义动作 */
    private val handlers = LinkedHashMap<String, ScriptFunction>()

    /** 脚本注册的事件订阅 */
    private val subscriptions = LinkedHashMap<String, MutableList<ScriptFunction>>()

    /** 脚本动态定义的页面 */
    val definedPages = mutableListOf<BnmDeclarativePage>()

    data class ScriptFunction(val name: String, val description: String, val function: Any?)

    fun registeredHandlerNames(): Set<String> = handlers.keys.toSet()

    /** 执行一段脚本；返回 null 表示成功，否则是错误文案 */
    fun eval(sourceName: String, code: String): String? {
        synchronized(lock) {
            Context.enter()
            try {
                val cx = Context.getCurrentContext() ?: return "脚本引擎未就绪"
                cx.optimizationLevel = -1
                if (!initialized) {
                    val newScope = cx.initStandardObjects()
                    ScriptableObject.putProperty(newScope, "__bnm", Context.javaToJS(BnmScriptApi(), newScope))
                    cx.evaluateString(newScope, PRELUDE, "bnm-prelude", 1, null)
                    scope = newScope
                    initialized = true
                }
                val target = scope ?: return "脚本作用域创建失败"
                cx.evaluateString(target, code, sourceName, 1, null)
                return null
            } catch (error: RhinoException) {
                return "脚本出错(" + sourceName + " 第 " + error.lineNumber() + " 行)：" + error.details()
            } catch (error: Throwable) {
                return "脚本执行失败(" + sourceName + ")：" + (error.message ?: error.javaClass.simpleName)
            } finally {
                Context.exit()
            }
        }
    }

    /** 调用脚本注册的动作；返回 null 表示没有这个动作 */
    fun callAction(name: String, args: String): String? {
        val handler = handlers[name] ?: return null
        return callFunction(handler.function, listOf(args, name, pluginId)) ?: ""
    }

    /** 触发事件订阅 */
    fun dispatchEvent(event: String, payload: Any?): Int {
        val list = subscriptions[event] ?: return 0
        var count = 0
        list.forEach { item ->
            callFunction(item.function, listOf(payload?.toString() ?: "", event, pluginId))
            count++
        }
        return count
    }

    fun dispose() {
        synchronized(lock) {
            handlers.clear()
            subscriptions.clear()
            scope = null
            initialized = false
        }
    }

    private fun callFunction(function: Any?, args: List<Any?>): String? {
        val fn = function as? Function ?: return null
        synchronized(lock) {
            Context.enter()
            try {
                val cx = Context.getCurrentContext() ?: return "脚本引擎未就绪"
                val target = scope ?: return "脚本作用域不存在"
                val jsArgs = args.map { Context.javaToJS(it, target) }.toTypedArray()
                val result = fn.call(cx, target, target, jsArgs)
                return when {
                    result == null || result is Undefined -> ""
                    else -> Context.toString(result)
                }
            } catch (error: RhinoException) {
                return "脚本动作执行失败：" + error.details()
            } catch (error: Throwable) {
                return "脚本动作执行失败：" + (error.message ?: error.javaClass.simpleName)
            } finally {
                Context.exit()
            }
        }
    }

    private fun env(): BnmActionEnvironment? = actionEnvProvider()

    /**
     * 暴露给脚本的对象（JS 侧看到的是 __bnm，脚本前奏会包装成更友好的 bnm.xxx）。
     */
    inner class BnmScriptApi {

        fun log(message: Any?) = logSink("[脚本] " + (message?.toString() ?: ""))

        fun toast(message: Any?) {
            val text = message?.toString().orEmpty()
            val environment = env()
            if (environment == null) {
                logSink("[脚本] 宿主动作环境未就绪，toast 被忽略：" + text)
            } else {
                environment.toast(text)
            }
        }

        fun navigate(route: String): Boolean = env()?.navigate(route) ?: false

        fun getPref(key: String): String = env()?.getPref(key).orEmpty()

        fun setPref(key: String, value: Any?) {
            env()?.setPref(key, value?.toString().orEmpty())
        }

        fun copy(text: Any?) {
            env()?.copyText("BNM 脚本", text?.toString().orEmpty())
        }

        fun openUrl(url: String): Boolean = env()?.openUrl(url) ?: false

        // 约定：返回空串=成功，非空=错误文案
        fun runCommand(command: String): String {
            val environment = env() ?: return NO_OVERLAY
            return environment.runCommand(command).orEmpty()
        }

        fun sendKey(key: String): String {
            val environment = env() ?: return NO_OVERLAY
            return environment.sendKey(key).orEmpty()
        }

        /** 定义页面：参数用 JS 对象，脚本前奏会转成 JSON 再传进来 */
        fun definePage(json: String) {
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: run {
                logSink("[脚本] definePage 参数不是合法对象")
                return
            }
            val page = BnmDeclarativeUiParser.parsePage(obj, definedPages.size)
            if (page.id.isBlank()) {
                logSink("[脚本] definePage 缺少 id")
                return
            }
            definedPages.removeAll { it.id == page.id }
            definedPages += page
            logSink("[脚本] 定义页面：" + page.id + "（" + page.blocks.size + " 块）")
        }

        /** 脚本直接改界面文案：bnm.setText("开启悬浮窗", "启动悬浮球")；新文留空即还原 */
        fun setText(original: String, replacement: String) {
            val ctx = com.beenm.bnm.core.BnmHost.instanceOrNull()?.appContext()
            if (ctx == null) {
                logSink("[脚本] 改文案失败：宿主未就绪")
                return
            }
            val ok = com.beenm.bnm.core.BnmOverrides.putText(ctx, original, replacement)
            logSink("[脚本] 改文案：" + original + " → " + replacement + " 结果=" + ok)
        }

        /** 脚本直接换图标：bnm.setIcon("bnm_logo", "/sdcard/图片.png") */
        fun setIcon(name: String, path: String): Boolean {
            val ctx = com.beenm.bnm.core.BnmHost.instanceOrNull()?.appContext()
            if (ctx == null) {
                logSink("[脚本] 换图标失败：宿主未就绪")
                return false
            }
            val file = java.io.File(path)
            if (!file.isFile) {
                logSink("[脚本] 换图标失败：找不到文件 " + path)
                return false
            }
            val ok = com.beenm.bnm.core.BnmOverrides.putImage(
                ctx, name, file.inputStream(), file.extension.ifBlank { "png" }
            ) != null
            logSink("[脚本] 换图标：" + name + " ← " + path + " 结果=" + ok)
            return ok
        }

        /** 注册自定义动作：JS 函数会被保存，之后由 JSON 页面或脚本调用 */
        fun registerHandler(name: String, description: String?, function: Any?) {
            val key = name.trim()
            if (key.isEmpty()) return
            handlers[key] = ScriptFunction(key, description.orEmpty(), function)
        }

        /** 订阅事件 */
        fun subscribe(event: String, function: Any?) {
            val key = event.trim()
            if (key.isEmpty()) return
            subscriptions.getOrPut(key) { mutableListOf() } += ScriptFunction(key, "", function)
        }

        fun actionNames(): String = handlers.keys.joinToString(",")
    }

    companion object {
        private const val NO_OVERLAY =
            "需要先在首页打开悬浮窗：命令执行 / 发按键都依赖悬浮窗服务"

        /** 脚本前奏：把 Java 侧的对象包装成写起来舒服的 bnm.xxx */
        private val PRELUDE = """
            var bnm = (function () {
              function toJson(value) {
                if (value === undefined || value === null) return '{}';
                if (typeof value === 'string') return value;
                try { return JSON.stringify(value); } catch (e) { return '{}'; }
              }
              return {
                log: function (m) { __bnm.log(String(m)); },
                toast: function (m) { __bnm.toast(String(m)); },
                navigate: function (r) { return __bnm.navigate(String(r)); },
                getPref: function (k, d) { var v = __bnm.getPref(String(k)); return (v === '' && d !== undefined) ? d : v; },
                setPref: function (k, v) { __bnm.setPref(String(k), String(v)); },
                copy: function (t) { __bnm.copy(String(t)); },
                openUrl: function (u) { return __bnm.openUrl(String(u)); },
                runCommand: function (c) { return __bnm.runCommand(String(c)); },
                sendKey: function (k) { return __bnm.sendKey(String(k)); },
                definePage: function (page) { __bnm.definePage(toJson(page)); },
                registerAction: function (name, fn) { __bnm.registerHandler(String(name), '', fn); },
                setText: function (a, b) { __bnm.setText(String(a), String(b == null ? '' : b)); },
                setIcon: function (name, path) { return __bnm.setIcon(String(name), String(path)); },
                on: function (event, fn) { __bnm.subscribe(String(event), fn); },
                actionNames: function () { return __bnm.actionNames(); }
              };
            })();
        """.trimIndent()
    }
}
