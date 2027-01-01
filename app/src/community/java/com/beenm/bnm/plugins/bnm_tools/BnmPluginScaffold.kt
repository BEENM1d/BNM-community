package com.beenm.bnm.plugins.tools

import android.content.Context
import android.os.Environment
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 插件骨架生成器：在 App 里点一下就能新建一个可用的**声明式插件**（不用写代码、不用读文档）。
 *
 * 三种模板：
 *   BASIC    —— JS 页面 + hello 动作（想写代码就从它开始）
 *   COMMAND  —— 命令链页面：按钮依次执行 命令 / 按键 / 跳转（纯 JSON，不用写代码）
 *   SETTINGS —— 设置面板页面：开关 / 输入 / 单选 / 动态文字（纯 JSON）
 *
 * 生成内容（BNM/插件/<你起的名字>/）：plugin.json、commands、themes、prompts、scripts（BASIC）、说明.txt
 */
object BnmPluginScaffold {

    private const val TAG = "BNM_Scaffold"

    /** 模板种类 */
    enum class Template(val label: String) {
        BASIC("基础（JS 页面）"),
        COMMAND("命令链页面"),
        SETTINGS("设置面板")
    }

    data class Created(val dir: File, val id: String, val files: Int)

    fun pluginRoot(context: Context): File {
        val external = File(Environment.getExternalStorageDirectory(), "BNM/插件")
        return if (external.isDirectory || external.mkdirs()) external
        else File(context.getExternalFilesDir(null) ?: context.filesDir, "BNM/插件")
    }

    // ── 纯函数：模板内容（可单测） ──────────────────────────────────────────

    /** 插件清单。三种模板共用，差别在贡献与页面。 */
    fun pluginJson(id: String, name: String, template: Template): String {
        val contributions = JSONObject()
        contributions.put("首页入口", JSONObject().put("标题", name).put("分组", "我的插件").put("说明", "点这里进入我的插件"))
        contributions.put("命令库", JSONArray().put("commands/*.json"))
        contributions.put("主题", JSONArray().put("themes/*.json"))
        contributions.put("AI提示词", JSONArray().put("prompts/*.md"))

        val root = JSONObject()
        root.put("id", id)
        root.put("name", name)
        root.put("version", "1.0.0")
        root.put("apiVersion", 1)
        root.put("描述", "我在 App 里新建的插件（" + template.label + "），改 plugin.json 和各子目录里的文件即可")
        if (template == Template.BASIC) {
            root.put("脚本", JSONArray().put("scripts/*.js"))
        }
        root.put("贡献", contributions)
        if (template == Template.COMMAND || template == Template.SETTINGS) {
            root.put("页面", JSONArray().put(pageJson(id, name, template)))
        }
        root.put(
            "设置",
            JSONArray().put(
                JSONObject()
                    .put("键", "enabled_extra")
                    .put("标题", name + " 开关")
                    .put("类型", "bool")
                    .put("默认", "true")
                    .put("说明", "示例开关，可在插件页直接切换")
            )
        )
        return root.toString(2)
    }

    /** 声明式页面（命令链 / 设置面板两种模板各一套块） */
    fun pageJson(id: String, name: String, template: Template): JSONObject {
        val blocks = JSONArray()
        if (template == Template.COMMAND) {
            blocks.put(JSONObject().put("类型", "标题").put("文本", "命令链（需要悬浮窗在运行）"))
            blocks.put(button("执行一条命令", "say 来自" + name, "执行命令", "命令", "say hi"))
            blocks.put(
                buttonWithActions(
                    "发一个按键", "例如 ESC", "按键", name,
                    JSONArray().put(JSONObject().put("类型", "发按键").put("按键", "KEYCODE_ESCAPE"))
                )
            )
            blocks.put(
                buttonWithActions(
                    "跳到音符区", "页面跳转", "跳转", name,
                    JSONArray().put(JSONObject().put("类型", "跳转").put("路由", "music"))
                )
            )
            blocks.put(JSONObject().put("类型", "标题").put("文本", "常用开关"))
            blocks.put(JSONObject().put("类型", "开关").put("键", "链开关").put("标题", "命令链总开关").put("说明", "存在插件自己的命名空间里"))
        } else {
            blocks.put(JSONObject().put("类型", "标题").put("文本", "我的设置"))
            blocks.put(JSONObject().put("类型", "开关").put("键", "开关A").put("标题", "示例开关").put("说明", "改这里试试"))
            blocks.put(JSONObject().put("类型", "输入").put("键", "目标").put("标题", "目标选择器").put("默认", "@s"))
            blocks.put(
                JSONObject().put("类型", "单选").put("键", "模式").put("标题", "模式").put("默认", "严格")
                    .put("选项", JSONArray().put("严格").put(JSONObject().put("值", "宽松").put("文本", "宽松模式")))
            )
            blocks.put(JSONObject().put("类型", "动态文字").put("标题", "实时内容").put("模板", "当前时间 {time}，模式={pref:模式}"))
        }
        return JSONObject()
            .put("id", id + ".page")
            .put("标题", name)
            .put("页面标题", "由 " + template.label + " 模板生成")
            .put("分组", "我的插件")
            .put("顺序", 520)
            .put("首页入口", true)
            .put("设置分区", true)
            .put("块", blocks)
    }

    private fun button(text: String, desc: String, kind: String, badge: String, command: String): JSONObject =
        buttonWithActions(text, desc, badge, "", JSONArray().put(JSONObject().put("类型", kind).put("命令", command)))

    private fun buttonWithActions(
        text: String,
        desc: String,
        badge: String,
        name: String,
        actions: JSONArray
    ): JSONObject = JSONObject()
        .put("类型", "按钮")
        .put("文本", text)
        .put("说明", desc)
        .put("角标", badge)
        .put("动作", actions)

    /** BASIC 模板的 JS：注册动作 + 用 JS 画一个页面 */
    fun scriptJs(id: String, name: String): String = """
        // $name 的脚本：这里是可直接执行的代码
        bnm.log("脚本开始加载：$name");

        // 1) 注册动作：JSON 页面里的「插件动作」按钮可以调用它
        bnm.registerAction("hello", function (args) {
          bnm.toast("收到：" + args);
          return "执行完成：" + args;
        });

        // 2) 定义一个页面（会在首页出现入口，也会出现在设置里）
        bnm.definePage({
          id: "$id.page",
          title: "$name 页面",
          pageTitle: "这一页完全由 JS 生成",
          group: "我的插件",
          order: 520,
          blocks: [
            { "类型": "标题", "文本": "我是 JS 画出来的" },
            { "类型": "按钮", "文本": "调用脚本动作", "说明": "执行 scripts/page.js 里的 hello", "动作": [ { "类型": "插件动作", "名称": "hello", "参数": "来自页面" } ] },
            { "类型": "开关", "键": "开关示例", "标题": "示例开关", "说明": "值存在插件自己的命名空间" },
            { "类型": "输入", "键": "输入示例", "标题": "示例输入", "默认": "@s" },
            { "类型": "动态文字", "标题": "实时内容", "模板": "时间 {time}" }
          ]
        });

        bnm.log("脚本加载完成：$name");
    """.trimIndent()

    fun commandLibraryJson(name: String): String = JSONObject()
        .put(
            "命令", JSONObject().put(
                "demo_cmd", JSONObject()
                    .put("描述", name + " 的示例命令（把 demo_cmd 改成你要的命令名，如 give）")
                    .put("patterns", JSONObject().put("demo_cmd", JSONObject().put("描述", "示例").put("params", JSONArray())))
            )
        )
        .put("枚举", JSONObject().put("demo_enum", JSONObject().put("描述", "示例枚举").put("values", JSONArray().put("a").put("b"))))
        .toString(2)

    fun promptMd(name: String): String = "# " + name + " 的 AI 附加规则\n- 当用户提到「" + name + "」时，按我自己的习惯来回答。\n"

    fun readmeText(name: String, template: Template): String = listOf(
        name + " —— 这是 App 自动生成的插件骨架（模板：" + template.label + "）",
        "",
        "改哪里：",
        "  plugin.json         插件名字、描述、首页入口、贡献、页面块、设置项（改完回插件页点「重新加载全部插件」）",
        "  commands/*.json     你自己的命令/枚举（写法照抄示例，键名中英文都认）",
        "  themes/*.json       配色（accent 主色 / accentMuted 浅 / accentStrong 深）",
        "  prompts/*.md        给 AI Agent 的附加规则",
        "  scripts/*.js        JS 脚本（基础模板已生成一份，可直接执行代码）",
        "",
        "还能加什么（同一个目录里新建即可）：",
        "  src/*.java           Java 源码，宿主会在手机上编译成插件代码（需先开启「允许代码插件」）",
        "  classes.dex          自己编好的插件代码",
        "",
        "打包备份：设置→插件→配置→导出配置包（会把上面的文本文件一起带走）。"
    ).joinToString("\n")

    // ── 落盘 ────────────────────────────────────────────────────────────────

    /** 创建一个新插件；名字可以写中文 */
    fun create(context: Context, displayName: String, template: Template = Template.BASIC): Created {
        val name = displayName.trim().ifBlank { "我的插件" }
        val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
        val id = "user.p" + stamp

        // 目录名直接用中文名字（加载器按目录发现插件，目录名不必等于 id），重名自动加序号
        var dir = File(pluginRoot(context), name)
        var index = 2
        while (dir.exists()) {
            dir = File(pluginRoot(context), name + index)
            index++
        }
        dir.mkdirs()

        var count = 0
        fun write(rel: String, text: String) {
            val f = File(dir, rel)
            f.parentFile?.mkdirs()
            f.writeText(text, Charsets.UTF_8)
            count++
        }

        write("plugin.json", pluginJson(id, name, template))
        write("commands/" + id + ".json", commandLibraryJson(name))
        write(
            "themes/" + id + ".json",
            JSONObject()
                .put("id", id + ".theme")
                .put("title", name + " 配色")
                .put("accent", "#2E7BE0")
                .put("accentMuted", "#8FB6E8")
                .put("accentStrong", "#12427F")
                .toString(2)
        )
        write("prompts/" + id + ".md", promptMd(name))
        if (template == Template.BASIC) {
            write("scripts/page.js", scriptJs(id, name))
        }
        write("说明.txt", readmeText(name, template))

        Log.i(TAG, "已创建插件骨架：" + dir.absolutePath + "（" + count + " 个文件，id=" + id + "，模板=" + template.label + "）")
        return Created(dir = dir, id = id, files = count)
    }
}
