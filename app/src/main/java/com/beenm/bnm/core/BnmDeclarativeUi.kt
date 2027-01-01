package com.beenm.bnm.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 声明式界面：让"不写代码"的插件也能自己加页面、自己定义按钮要做什么。
 *
 * 一个页面 = 一串"块"（标题/说明/按钮/开关/输入/单选/跳转/列表），
 * 每个按钮 = 一串"动作"（提示/跳转/写设置/复制/开链接/执行命令/BCT/发按键/调用插件动作/条件）。
 *
 * 这份文件只做"数据 + 解析"，不依赖 Compose 与 Android UI，方便单测。
 */
data class BnmDeclarativePage(
    val id: String,
    val title: String,
    val pageTitle: String = "",
    val group: String = "我的插件",
    val order: Int = 500,
    val showBack: Boolean = true,
    /** 是否同时在首页生成入口 */
    val homeTile: Boolean = false,
    /** 是否同时在设置页生成入口 */
    val settingsSection: Boolean = false,
    val blocks: List<BnmUiBlock> = emptyList()
)

sealed class BnmUiBlock {
    /** 小标题 */
    data class Heading(val text: String) : BnmUiBlock()

    /** 说明文字 */
    data class Note(val text: String) : BnmUiBlock()

    /** 按钮（点一下执行动作链） */
    data class Button(
        val text: String,
        val subtitle: String = "",
        val detail: String = "",
        val actions: List<BnmAction> = emptyList()
    ) : BnmUiBlock()

    /** 开关（值写进插件命名空间，可触发动作） */
    data class Toggle(
        val key: String,
        val title: String,
        val subtitle: String = "",
        val defaultValue: Boolean = false,
        val onEnable: List<BnmAction> = emptyList(),
        val onDisable: List<BnmAction> = emptyList()
    ) : BnmUiBlock()

    /** 文本输入（数值模式只收数字） */
    data class Input(
        val key: String,
        val title: String,
        val subtitle: String = "",
        val defaultValue: String = "",
        val numeric: Boolean = false
    ) : BnmUiBlock()

    /** 单选（下拉/芯片） */
    data class Choice(
        val key: String,
        val title: String,
        val subtitle: String = "",
        val defaultValue: String = "",
        val options: List<Pair<String, String>> = emptyList()
    ) : BnmUiBlock()

    /** 跳到别的插件页面 */
    data class Nav(
        val text: String,
        val subtitle: String = "",
        val route: String
    ) : BnmUiBlock()

    /** 动态文字：支持 {pref:键} 等占位符 */
    data class DynamicText(
        val title: String,
        val template: String
    ) : BnmUiBlock()

    /** 带动作的列表行 */
    data class ListBlock(
        val title: String,
        val items: List<Button>
    ) : BnmUiBlock()
}

sealed class BnmAction {
    data class Toast(val text: String) : BnmAction()
    data class Navigate(val route: String) : BnmAction()
    data class SetPref(val key: String, val value: String) : BnmAction()
    data class Copy(val text: String, val label: String = "BNM") : BnmAction()
    data class OpenUrl(val url: String) : BnmAction()
    /** 执行一条 Minecraft 命令（需要悬浮窗/授权引擎在跑） */
    data class RunCommand(val command: String) : BnmAction()
    /** 执行 BCT：给预设标题或直接给内容 */
    data class RunBct(val presetTitle: String = "", val content: String = "") : BnmAction()
    /** 发送一个按键（例如 KEYCODE_ESCAPE） */
    data class SendKey(val key: String) : BnmAction()
    /** 调用代码插件注册的自定义动作，复杂逻辑走这里 */
    data class Custom(val name: String, val args: String = "") : BnmAction()
    /** 条件：满足走 then，否则走 else */
    data class If(
        val condition: BnmCondition,
        val thenActions: List<BnmAction>,
        val elseActions: List<BnmAction> = emptyList()
    ) : BnmAction()
}

sealed class BnmCondition {
    /** 设置项等于某值 */
    data class PrefEquals(val key: String, val value: String) : BnmCondition()
    /** 设置项非空 */
    data class PrefNotBlank(val key: String) : BnmCondition()
    /** 设置项为空 */
    data class PrefBlank(val key: String) : BnmCondition()
    /** 数值比较 */
    data class PrefCompare(val key: String, val op: String, val value: String) : BnmCondition()
}

/** 页面 / 块 / 动作 的 JSON 解析（中英文键都收） */
object BnmDeclarativeUiParser {

    fun parsePages(root: JSONObject): List<BnmDeclarativePage> {
        val array = BnmHost.Composition.firstArray(root, "页面", "pages") ?: return emptyList()
        val pages = ArrayList<BnmDeclarativePage>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            pages += parsePage(item, i)
        }
        return pages.filter { it.id.isNotBlank() }
    }

    fun parsePage(item: JSONObject, index: Int = 0): BnmDeclarativePage {
        val id = BnmHost.Composition.firstString(item, "id", "标识", "页面id").trim()
        val title = BnmHost.Composition.firstString(item, "标题", "title", "名称").ifBlank { id }
        val blocksArray = BnmHost.Composition.firstArray(item, "块", "blocks", "内容") ?: JSONArray()
        val blocks = ArrayList<BnmUiBlock>(blocksArray.length())
        for (i in 0 until blocksArray.length()) {
            val block = blocksArray.optJSONObject(i) ?: continue
            parseBlock(block)?.let { blocks += it }
        }
        return BnmDeclarativePage(
            id = id,
            title = title,
            pageTitle = BnmHost.Composition.firstString(item, "页面标题", "pageTitle", "副标题"),
            group = BnmHost.Composition.firstString(item, "分组", "group").ifBlank { "我的插件" },
            order = BnmHost.Composition.firstInt(item, 500 + index, "顺序", "order"),
            showBack = BnmHost.Composition.firstBoolean(item, true, "显示返回", "showBack"),
            homeTile = BnmHost.Composition.firstBoolean(item, false, "首页入口", "homeTile"),
            settingsSection = BnmHost.Composition.firstBoolean(item, false, "设置分区", "settingsSection"),
            blocks = blocks
        )
    }

    fun parseBlocks(array: JSONArray?): List<BnmUiBlock> {
        if (array == null) return emptyList()
        val out = ArrayList<BnmUiBlock>(array.length())
        for (i in 0 until array.length()) {
            val block = array.optJSONObject(i) ?: continue
            parseBlock(block)?.let { out += it }
        }
        return out
    }

    private fun parseBlock(block: JSONObject): BnmUiBlock? {
        val type = BnmHost.Composition.firstString(block, "类型", "type", "kind").trim().lowercase()
        return when (type) {
            "标题", "heading", "title" -> BnmUiBlock.Heading(
                BnmHost.Composition.firstString(block, "文本", "text", "标题")
            )

            "说明", "note", "text" -> BnmUiBlock.Note(
                BnmHost.Composition.firstString(block, "文本", "text", "内容")
            )

            "按钮", "button" -> BnmUiBlock.Button(
                text = BnmHost.Composition.firstString(block, "文本", "text", "标题"),
                subtitle = BnmHost.Composition.firstString(block, "说明", "subtitle", "副标题"),
                detail = BnmHost.Composition.firstString(block, "角标", "detail"),
                actions = parseActions(BnmHost.Composition.firstArray(block, "动作", "actions"))
            )

            "开关", "toggle", "switch" -> BnmUiBlock.Toggle(
                key = BnmHost.Composition.firstString(block, "键", "key", "id"),
                title = BnmHost.Composition.firstString(block, "标题", "title", "文本"),
                subtitle = BnmHost.Composition.firstString(block, "说明", "subtitle"),
                defaultValue = BnmHost.Composition.firstBoolean(block, false, "默认", "default") ||
                    BnmHost.Composition.firstString(block, "默认", "default").equals("true", ignoreCase = true),
                onEnable = parseActions(BnmHost.Composition.firstArray(block, "开启动作", "onEnable")),
                onDisable = parseActions(BnmHost.Composition.firstArray(block, "关闭动作", "onDisable"))
            )

            "输入", "input", "field" -> BnmUiBlock.Input(
                key = BnmHost.Composition.firstString(block, "键", "key", "id"),
                title = BnmHost.Composition.firstString(block, "标题", "title", "文本"),
                subtitle = BnmHost.Composition.firstString(block, "说明", "subtitle"),
                defaultValue = BnmHost.Composition.firstString(block, "默认", "default"),
                numeric = BnmHost.Composition.firstBoolean(block, false, "数值", "numeric")
            )

            "单选", "choice", "select", "enum" -> BnmUiBlock.Choice(
                key = BnmHost.Composition.firstString(block, "键", "key", "id"),
                title = BnmHost.Composition.firstString(block, "标题", "title", "文本"),
                subtitle = BnmHost.Composition.firstString(block, "说明", "subtitle"),
                defaultValue = BnmHost.Composition.firstString(block, "默认", "default"),
                options = parseOptions(BnmHost.Composition.firstArray(block, "选项", "options"))
            )

            "跳转", "nav", "navigation" -> BnmUiBlock.Nav(
                text = BnmHost.Composition.firstString(block, "文本", "text", "标题"),
                subtitle = BnmHost.Composition.firstString(block, "说明", "subtitle"),
                route = BnmHost.Composition.firstString(block, "路由", "route", "页面id")
            )

            "动态文字", "dynamictext", "dynamic" -> BnmUiBlock.DynamicText(
                title = BnmHost.Composition.firstString(block, "标题", "title"),
                template = BnmHost.Composition.firstString(block, "模板", "template", "文本")
            )

            "列表", "list" -> BnmUiBlock.ListBlock(
                title = BnmHost.Composition.firstString(block, "标题", "title"),
                items = parseBlocks(BnmHost.Composition.firstArray(block, "条目", "items"))
                    .filterIsInstance<BnmUiBlock.Button>()
            )

            else -> null
        }
    }

    private fun parseOptions(array: JSONArray?): List<Pair<String, String>> {
        if (array == null) return emptyList()
        val out = ArrayList<Pair<String, String>>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
            if (obj != null) {
                val value = BnmHost.Composition.firstString(obj, "值", "value", "id")
                val label = BnmHost.Composition.firstString(obj, "文本", "label", "标题").ifBlank { value }
                if (value.isNotBlank()) out += value to label
            } else {
                val raw = array.optString(i, "").trim()
                if (raw.isNotBlank()) out += raw to raw
            }
        }
        return out
    }

    fun parseActions(array: JSONArray?): List<BnmAction> {
        if (array == null) return emptyList()
        val out = ArrayList<BnmAction>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            parseAction(obj)?.let { out += it }
        }
        return out
    }

    /** 简写：字符串直接当"提示"或"跳转" */
    fun parseActionRaw(value: String): BnmAction? {
        val text = value.trim()
        if (text.isEmpty()) return null
        return when {
            text.startsWith("route:", ignoreCase = true) -> BnmAction.Navigate(text.substringAfter(':').trim())
            text.startsWith("toast:", ignoreCase = true) -> BnmAction.Toast(text.substringAfter(':').trim())
            else -> BnmAction.Toast(text)
        }
    }

    fun parseAction(action: JSONObject): BnmAction? {
        val type = BnmHost.Composition.firstString(action, "类型", "type", "kind").trim().lowercase()
        return when (type) {
            "提示", "toast", "message" -> BnmAction.Toast(
                BnmHost.Composition.firstString(action, "文本", "text", "消息", "message")
            )

            "跳转", "navigate", "route", "open" -> BnmAction.Navigate(
                BnmHost.Composition.firstString(action, "路由", "route", "页面", "page")
            )

            "设置", "setpref", "set", "写入设置" -> BnmAction.SetPref(
                key = BnmHost.Composition.firstString(action, "键", "key"),
                value = BnmHost.Composition.firstString(action, "值", "value")
            )

            "复制", "copy", "clipboard" -> BnmAction.Copy(
                text = BnmHost.Composition.firstString(action, "文本", "text", "内容"),
                label = BnmHost.Composition.firstString(action, "标签", "label").ifBlank { "BNM" }
            )

            "开链接", "openurl", "url", "browser" -> BnmAction.OpenUrl(
                BnmHost.Composition.firstString(action, "链接", "url", "地址")
            )

            "执行命令", "runcommand", "command", "cmd" -> BnmAction.RunCommand(
                BnmHost.Composition.firstString(action, "命令", "command", "文本")
            )

            "执行bct", "runbct", "bct" -> BnmAction.RunBct(
                presetTitle = BnmHost.Composition.firstString(action, "预设", "preset", "标题"),
                content = BnmHost.Composition.firstString(action, "内容", "content")
            )

            "发按键", "sendkey", "key", "keyevent" -> BnmAction.SendKey(
                BnmHost.Composition.firstString(action, "按键", "key", "值")
            )

            "插件动作", "custom", "handler", "action" -> BnmAction.Custom(
                name = BnmHost.Composition.firstString(action, "名称", "name"),
                args = BnmHost.Composition.firstString(action, "参数", "args")
            )

            "如果", "if", "条件" -> BnmAction.If(
                condition = parseCondition(BnmHost.Composition.firstObject(action, "条件", "condition") ?: JSONObject()),
                thenActions = parseActions(BnmHost.Composition.firstArray(action, "则", "then", "动作")),
                elseActions = parseActions(BnmHost.Composition.firstArray(action, "否则", "else"))
            )

            else -> null
        }
    }

    fun parseCondition(condition: JSONObject): BnmCondition {
        val key = BnmHost.Composition.firstString(condition, "键", "key")
        val op = BnmHost.Composition.firstString(condition, "判断", "op", "compare").trim().lowercase()
        val value = BnmHost.Composition.firstString(condition, "值", "value")
        return when (op) {
            "非空", "notblank", "exists" -> BnmCondition.PrefNotBlank(key)
            "为空", "blank", "empty" -> BnmCondition.PrefBlank(key)
            "大于", ">", "gt" -> BnmCondition.PrefCompare(key, ">", value)
            "小于", "<", "lt" -> BnmCondition.PrefCompare(key, "<", value)
            "大于等于", ">=", "gte" -> BnmCondition.PrefCompare(key, ">=", value)
            "小于等于", "<=", "lte" -> BnmCondition.PrefCompare(key, "<=", value)
            else -> BnmCondition.PrefEquals(key, value)
        }
    }
}
