package com.beenm.bnm.plugins.tools

import android.content.Context
import android.os.Environment
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * 枚举库的可视化编辑：加/删枚举、给枚举加值/删值。
 *
 * 文件结构（BNM/命令库/枚举.json）是扁平的：
 *   { "gamemode": { "survival": "生存", "creative": "创造" }, "weather": { ... } }
 * 也就是 枚举名 -> { 值: 中文标签 }。
 */
object BnmEnumEditor {

    private const val TAG = "BNM_EnumEditor"
    private const val FILE_CN = "枚举.json"
    private const val FILE_EN = "enums.json"

    data class EnumEntry(val name: String, val values: List<Pair<String, String>>) {
        val valueCount: Int get() = values.size
        /** 前几个值的预览（大枚举只看前 3 个，避免列表被撑爆） */
        val preview: String get() {
            val head = values.take(3).joinToString("、") {
                it.first + (if (it.second.isNotBlank() && it.second != it.first) "(" + it.second + ")" else "")
            }
            return if (values.size > 3) head + " …" else head
        }
    }

    fun libraryDir(context: Context): File {
        val external = File(Environment.getExternalStorageDirectory(), "BNM/命令库")
        return if (external.isDirectory || external.mkdirs()) external
        else File(context.getExternalFilesDir(null) ?: context.filesDir, "BNM/命令库")
    }

    fun enumFile(context: Context): File {
        val dir = libraryDir(context)
        val cn = File(dir, FILE_CN)
        val en = File(dir, FILE_EN)
        return when {
            cn.isFile -> cn
            en.isFile -> en
            else -> cn
        }
    }

    // ── 纯逻辑（可单测） ───────────────────────────────────────────────────

    fun list(root: JSONObject): List<EnumEntry> = root.keys().asSequence()
        .filter { root.optJSONObject(it) != null }
        .sorted()
        .map { name ->
            val obj = root.optJSONObject(name) ?: JSONObject()
            EnumEntry(
                name = name,
                values = obj.keys().asSequence().sorted().map { key -> key to obj.optString(key) }.toList()
            )
        }
        .toList()

    fun count(root: JSONObject): Int = list(root).size

    fun has(root: JSONObject, name: String): Boolean = root.has(name.trim())

    fun search(root: JSONObject, keyword: String): List<EnumEntry> {
        val key = keyword.trim().lowercase()
        if (key.isEmpty()) return list(root)
        return list(root).filter { entry ->
            entry.name.lowercase().contains(key) ||
                entry.values.any { it.first.lowercase().contains(key) || it.second.lowercase().contains(key) }
        }
    }

    /** 加一个枚举（可顺带给一个初始值） */
    fun addEnum(root: JSONObject, name: String, firstValue: String = "", firstLabel: String = ""): Pair<JSONObject, String> {
        val clean = name.trim()
        if (clean.isBlank()) return root to "枚举名不能为空"
        if (clean.contains(' ')) return root to "枚举名里不要有空格"
        if (root.has(clean)) return root to ("已经有同名枚举了：" + clean)
        val obj = JSONObject()
        if (firstValue.isNotBlank()) obj.put(firstValue.trim(), firstLabel.trim().ifBlank { firstValue.trim() })
        root.put(clean, obj)
        Log.i(TAG, "已添加枚举：" + clean)
        return root to ("已添加枚举：" + clean)
    }

    fun removeEnum(root: JSONObject, name: String): Pair<JSONObject, String> {
        if (!root.has(name)) return root to ("没有这个枚举：" + name)
        root.remove(name)
        Log.i(TAG, "已删除枚举：" + name)
        return root to ("已删除枚举：" + name)
    }

    /** 给枚举加一个值（重名不覆盖） */
    fun addValue(root: JSONObject, enumName: String, value: String, label: String): Pair<JSONObject, String> {
        val obj = root.optJSONObject(enumName) ?: return root to ("没有这个枚举：" + enumName)
        val clean = value.trim()
        if (clean.isBlank()) return root to "值不能为空"
        if (clean.contains(' ')) return root to "值里不要有空格"
        if (obj.has(clean)) return root to (enumName + " 里已经有这个值了：" + clean)
        obj.put(clean, label.trim().ifBlank { clean })
        root.put(enumName, obj)
        Log.i(TAG, "已给枚举 " + enumName + " 加值：" + clean)
        return root to ("已添加：" + enumName + " → " + clean)
    }

    fun removeValue(root: JSONObject, enumName: String, value: String): Pair<JSONObject, String> {
        val obj = root.optJSONObject(enumName) ?: return root to ("没有这个枚举：" + enumName)
        if (!obj.has(value)) return root to (enumName + " 里没有这个值：" + value)
        obj.remove(value)
        root.put(enumName, obj)
        Log.i(TAG, "已删除枚举值：" + enumName + " → " + value)
        return root to ("已删除：" + enumName + " → " + value)
    }

    // ── 落盘 ────────────────────────────────────────────────────────────────

    fun load(context: Context): JSONObject {
        val file = enumFile(context)
        return runCatching { if (file.isFile) JSONObject(file.readText(Charsets.UTF_8)) else JSONObject() }
            .getOrElse { JSONObject() }
    }

    fun save(context: Context, root: JSONObject): Boolean {
        val file = enumFile(context)
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(root.toString(2), Charsets.UTF_8)
            Log.i(TAG, "枚举库已保存：" + file.absolutePath + "（枚举 " + count(root) + " 个）")
            true
        }.onFailure { Log.w(TAG, "保存枚举库失败：" + it.message, it) }.getOrDefault(false)
    }
}
