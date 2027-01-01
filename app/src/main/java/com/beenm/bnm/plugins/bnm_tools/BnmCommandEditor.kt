package com.beenm.bnm.plugins.tools

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 命令库的可视化编辑：只做"最常用的一件事"——增删改**命令条目**，其余字段原样保留。
 *
 * 真实库里存在两种结构，编辑器都要认：
 *   A) 带包裹层：{ "命令": { "give": { "描述": "...", "patterns": { ... } } }, "枚举": {...} }
 *   B) 扁平结构：{ "ability": { "描述": "...", "模式": { "ability_01": { "描述": "...", "参数": [...] } } }, ... }
 *      —— 官方随包库就是 B 这种（根就是命令表，模式键叫「模式」，参数是对象数组）。
 * 载入器是中英双语取值，所以这里读取两种写法都接受，写入时沿用文件原有的风格。
 */
object BnmCommandEditor {

    private const val TAG = "BNM_CommandEditor"
    private const val KEY_CN = "命令"
    private const val KEY_EN = "commands"
    private const val FILE_CN = "命令.json"
    private const val FILE_EN = "commands.json"

    /** 非命令段（这些顶层键不是命令，列命令时要跳过） */
    private val SECTION_KEYS = setOf(
        "命令", "commands", "枚举", "enums", "选择器", "selectors",
        "执行", "execute", "语法", "配置", "config", "元数据", "meta", "说明"
    )

    data class Command(val name: String, val description: String)

    fun libraryDir(context: Context): File {
        val external = File(android.os.Environment.getExternalStorageDirectory(), "BNM/命令库")
        return if (external.isDirectory || external.mkdirs()) external
        else File(context.getExternalFilesDir(null) ?: context.filesDir, "BNM/命令库")
    }

    fun commandFile(context: Context): File {
        val dir = libraryDir(context)
        val cn = File(dir, FILE_CN)
        val en = File(dir, FILE_EN)
        return when {
            cn.isFile -> cn
            en.isFile -> en
            else -> cn
        }
    }

    // ── 结构判定 ────────────────────────────────────────────────────────────

    /** 是否带包裹层（结构 A） */
    fun isWrapped(root: JSONObject): Boolean = root.optJSONObject(KEY_CN) != null || root.optJSONObject(KEY_EN) != null

    /** 命令所在的对象（A 取包裹层，B 就是根） */
    private fun commandMap(root: JSONObject, createIfMissing: Boolean): JSONObject {
        root.optJSONObject(KEY_CN)?.let { return it }
        root.optJSONObject(KEY_EN)?.let { return it }
        // 扁平结构：根本身就是命令表（注意别返回新建的空对象，否则改动不会落到 root 上）
        return root
    }

    private fun writeBack(root: JSONObject, map: JSONObject, wrapped: Boolean) {
        if (!wrapped) return
        root.put(if (root.has(KEY_EN) && !root.has(KEY_CN)) KEY_EN else KEY_CN, map)
    }

    // ── 读 / 写 ─────────────────────────────────────────────────────────────

    fun list(root: JSONObject): List<Command> {
        val wrapped = isWrapped(root)
        val map = commandMap(root, createIfMissing = false)
        return map.keys().asSequence()
            .filter { wrapped || it !in SECTION_KEYS }
            .filter { map.optJSONObject(it) != null }
            .sorted()
            .map { name ->
                val entry = map.optJSONObject(name)
                Command(
                    name = name,
                    description = entry?.optString("描述").orEmpty()
                        .ifBlank { entry?.optString("description").orEmpty() }
                )
            }
            .toList()
    }

    fun count(root: JSONObject): Int = list(root).size

    /**
     * 按关键词搜索命令：匹配**名字**或**描述**（大小写不敏感）；关键词为空返回全部。
     * 命令上百条时靠它找人，不然翻不到。
     */
    fun search(root: JSONObject, keyword: String): List<Command> {
        val key = keyword.trim().lowercase()
        if (key.isEmpty()) return list(root)
        return list(root).filter {
            it.name.lowercase().contains(key) || it.description.lowercase().contains(key)
        }
    }

    fun has(root: JSONObject, name: String): Boolean = list(root).any { it.name == name.trim() }

    /** 加一条命令：沿用文件原有风格（A 写 patterns，B 写 模式 + 参数对象数组） */
    fun add(root: JSONObject, name: String, description: String, params: List<String> = emptyList()): Pair<JSONObject, String> {
        val clean = name.trim()
        if (clean.isBlank()) return root to "命令名不能为空"
        if (clean.contains(' ')) return root to "命令名里不要有空格"
        if (has(root, clean)) return root to ("已经有同名命令了：" + clean)

        val wrapped = isWrapped(root)
        val map = commandMap(root, createIfMissing = true)
        val desc = description.ifBlank { clean }

        val entry = JSONObject()
        entry.put("描述", desc)
        entry.put("description", desc)
        if (wrapped) {
            val paramArray = JSONArray()
            params.map { it.trim() }.filter { it.isNotBlank() }.forEach { paramArray.put(it) }
            entry.put(
                "patterns",
                JSONObject().put(clean, JSONObject().put("描述", desc).put("params", paramArray))
            )
        } else {
            val paramArray = JSONArray()
            params.map { it.trim() }.filter { it.isNotBlank() }.forEach { paramName ->
                paramArray.put(JSONObject().put("类型", "string").put("名称", paramName).put("描述", paramName))
            }
            entry.put(
                "模式",
                JSONObject().put(clean + "_01", JSONObject().put("描述", desc).put("description", desc).put("参数", paramArray))
            )
        }
        map.put(clean, entry)
        writeBack(root, map, wrapped)
        Log.i(TAG, "已添加命令：" + clean + "（" + (if (wrapped) "带包裹层" else "扁平结构") + "）")
        return root to ("已添加命令：" + clean)
    }

    fun remove(root: JSONObject, name: String): Pair<JSONObject, String> {
        val wrapped = isWrapped(root)
        val map = commandMap(root, createIfMissing = false)
        if (!map.has(name)) return root to ("没有这条命令：" + name)
        map.remove(name)
        writeBack(root, map, wrapped)
        Log.i(TAG, "已删除命令：" + name)
        return root to ("已删除命令：" + name)
    }

    fun setDescription(root: JSONObject, name: String, description: String): Pair<JSONObject, String> {
        val wrapped = isWrapped(root)
        val map = commandMap(root, createIfMissing = false)
        val entry = map.optJSONObject(name) ?: return root to ("没有这条命令：" + name)
        entry.put("描述", description)
        if (entry.has("description")) entry.put("description", description)
        // 同步改模式/patterns 里的描述，补全里显示的就是它
        (entry.optJSONObject("模式") ?: entry.optJSONObject("patterns"))?.keys()?.forEach { key ->
            val sub = (entry.optJSONObject("模式") ?: entry.optJSONObject("patterns"))?.optJSONObject(key)
            sub?.put("描述", description)
            if (sub?.has("description") == true) sub.put("description", description)
        }
        map.put(name, entry)
        writeBack(root, map, wrapped)
        Log.i(TAG, "已修改命令描述：" + name)
        return root to ("已更新：" + name)
    }

    // ── 落盘 ────────────────────────────────────────────────────────────────

    fun load(context: Context): JSONObject {
        val file = commandFile(context)
        return runCatching { if (file.isFile) JSONObject(file.readText(Charsets.UTF_8)) else JSONObject() }
            .getOrElse { JSONObject() }
    }

    fun save(context: Context, root: JSONObject): Boolean {
        val file = commandFile(context)
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(root.toString(2), Charsets.UTF_8)
            Log.i(TAG, "命令库已保存：" + file.absolutePath + "（命令 " + count(root) + " 条）")
            true
        }.onFailure { Log.w(TAG, "保存命令库失败：" + it.message, it) }.getOrDefault(false)
    }
}
