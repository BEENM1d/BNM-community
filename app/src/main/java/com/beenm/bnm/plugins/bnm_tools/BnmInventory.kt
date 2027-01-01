package com.beenm.bnm.plugins.tools

import android.content.Context
import android.util.Log
import com.beenm.bnm.core.BnmOverrides
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 可覆盖清单：把"你现在能替换哪些图标 / 素材 / 文案"自动列出来，写到
 *   BNM/资源/可覆盖清单.txt   （给人看的）
 *   BNM/资源/可覆盖清单.json  （给工具/脚本用的）
 *
 * 目的：不用翻代码、不用猜名字 —— 打开文件就知道该往 BNM/资源/图片 或 BNM/资源/素材 里放什么。
 * 图标名从 R.drawable / R.mipmap 反射枚举；素材名从 assets 递归枚举；文案给出已配的键与用法。
 */
object BnmInventory {

    private const val TAG = "BNM_Inventory"
    private const val TXT_NAME = "可覆盖清单.txt"
    private const val JSON_NAME = "可覆盖清单.json"

    fun txtFile(context: Context): File = File(BnmOverrides.rootDir(context), TXT_NAME)
    fun jsonFile(context: Context): File = File(BnmOverrides.rootDir(context), JSON_NAME)

    /** 生成清单；force=false 时只在文件不存在时生成。返回生成的文件（未生成返回 null） */
    fun ensure(context: Context, force: Boolean = false): File? {
        val txt = txtFile(context)
        if (!force && txt.isFile && txt.length() > 0L) return null
        return runCatching { generate(context) }
            .onFailure { Log.w(TAG, "生成可覆盖清单失败：" + it.message, it) }
            .getOrNull()
    }

    private fun generate(context: Context): File {
        val icons = drawableNames()
        val assets = assetNames(context)
        val textEntries = BnmOverrides.textEntries(context, 50)

        val json = JSONObject()
            .put("图标", JSONArray(icons))
            .put("素材", JSONArray(assets))
            .put("已配置文案", JSONArray(textEntries))

        val sb = StringBuilder()
        sb.appendLine("BNM 资源覆盖清单（自动生成，可直接照抄文件名）")
        sb.appendLine("目录：图片/ 素材/ 文案.json    改完在 设置→插件→资源 里点「重新加载资源覆盖」")
        sb.appendLine()
        sb.appendLine("■ 图标（放 BNM/资源/图片/<名字>.png 或 .webp / .jpg）：")
        icons.forEach { sb.appendLine("    " + it) }
        sb.appendLine()
        sb.appendLine("■ 素材（放 BNM/资源/素材/<相对路径>）：")
        assets.forEach { sb.appendLine("    " + it) }
        sb.appendLine()
        sb.appendLine("■ 文案覆盖（BNM/资源/文案.json）：")
        sb.appendLine("    键可以写逻辑键，也可以直接写界面上看到的原话，例如：")
        sb.appendLine("    { \"插件管理\": \"我的控制台\", \"开启悬浮窗\": \"启动悬浮球\" }")
        if (textEntries.isNotEmpty()) {
            sb.appendLine("    当前已配：")
            textEntries.forEach { sb.appendLine("      " + it) }
        }
        sb.appendLine()
        sb.appendLine("■ 其他可改的位置：")
        sb.appendLine("    BNM/插件/<id>/plugin.json   外部/声明式插件（commands、bct、themes、prompts、scripts）")
        sb.appendLine("    BNM/命令库/                 你自己的命令库")
        sb.appendLine("    BNM/编译依赖/               设备端编译插件时要用的 jar（Android API 已随包，一般不用放）")
        sb.appendLine("    BNM/核心/                   宿主体热更新补丁（classes.dex 或 src/*.java）")

        val txtFile = txtFile(context)
        txtFile.writeText(sb.toString(), Charsets.UTF_8)
        jsonFile(context).writeText(json.toString(2), Charsets.UTF_8)
        Log.i(TAG, "可覆盖清单已生成：" + txtFile.absolutePath + "（图标 " + icons.size + " 个 / 素材 " + assets.size + " 个）")
        return txtFile
    }

    /** 供管理页展示可换图标用 */
    fun drawableNameList(): List<String> = drawableNames()

    /** 资源名 → drawable 资源 id（找不到返回 null） */
    fun drawableId(name: String): Int? {
        for (clsName in listOf("com.beenm.bnm.R\$drawable", "com.beenm.bnm.R\$mipmap")) {
            runCatching {
                val cls = Class.forName(clsName)
                return cls.getField(name).getInt(null)
            }
        }
        return null
    }

    /** R.drawable 与 R.mipmap 里的全部资源名 */
    private fun drawableNames(): List<String> {
        val out = LinkedHashSet<String>()
        listOf("com.beenm.bnm.R\$drawable", "com.beenm.bnm.R\$mipmap").forEach { clsName ->
            runCatching {
                val cls = Class.forName(clsName)
                cls.fields.mapNotNull { it.name }.forEach { out += it }
            }.onFailure { Log.w(TAG, "枚举 " + clsName + " 失败：" + it.message) }
        }
        return out.sorted()
    }

    /** assets 下的全部文件（递归，跳过体积很大的贴图包内部） */
    private fun assetNames(context: Context): List<String> {
        val out = ArrayList<String>()
        fun walk(path: String) {
            val children = runCatching { context.assets.list(path) }.getOrNull() ?: return
            children.forEach { name ->
                val child = if (path.isEmpty()) name else path + "/" + name
                val nested = runCatching { context.assets.list(child) }.getOrNull()
                // compiler/ 是设备端编译插件用的内部工具，不建议覆盖，不列进清单免得误导
                if (child.startsWith("compiler/")) return@forEach
                if (nested != null && nested.isNotEmpty()) walk(child) else out += child
            }
        }
        walk("")
        return out.sorted()
    }
}
