package com.beenm.bnm.plugins.tools

import android.content.Context
import android.os.Environment
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * 选择器库的可视化编辑（BNM/命令库/选择器.json）。
 *
 * 真实结构是扁平的：选择器名 -> { "名称": "...", "支持反向": true, "建议": "entity", ... }
 * 这里只改「名称」，其它字段（支持反向 / 建议 / 字段建议）原样保留。
 */
object BnmSelectorEditor {

    private const val TAG = "BNM_SelectorEditor"
    private const val FILE_CN = "选择器.json"
    private const val FILE_EN = "selectors.json"

    data class Selector(val name: String, val label: String, val extras: String)

    fun libraryDir(context: Context): File {
        val external = File(Environment.getExternalStorageDirectory(), "BNM/命令库")
        return if (external.isDirectory || external.mkdirs()) external
        else File(context.getExternalFilesDir(null) ?: context.filesDir, "BNM/命令库")
    }

    fun selectorFile(context: Context): File {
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

    private fun extrasOf(entry: JSONObject): String {
        val parts = ArrayList<String>()
        if (entry.optBoolean("支持反向", false) || entry.optBoolean("negatable", false)) parts += "支持反向"
        entry.optString("建议").takeIf { it.isNotBlank() }?.let { parts += "建议 " + it }
        if (entry.has("字段建议")) parts += "有字段建议"
        return parts.joinToString(" · ")
    }

    fun list(root: JSONObject): List<Selector> = root.keys().asSequence()
        .filter { root.optJSONObject(it) != null }
        .sorted()
        .map { name ->
            val entry = root.optJSONObject(name) ?: JSONObject()
            Selector(
                name = name,
                label = entry.optString("名称").ifBlank { entry.optString("label") },
                extras = extrasOf(entry)
            )
        }
        .toList()

    fun count(root: JSONObject): Int = list(root).size

    fun has(root: JSONObject, name: String): Boolean = root.has(name.trim())

    fun search(root: JSONObject, keyword: String): List<Selector> {
        val key = keyword.trim().lowercase()
        if (key.isEmpty()) return list(root)
        return list(root).filter { it.name.lowercase().contains(key) || it.label.lowercase().contains(key) }
    }

    /** 加一个选择器（只写名称，其余字段之后可自行补） */
    fun add(root: JSONObject, name: String, label: String): Pair<JSONObject, String> {
        val clean = name.trim()
        if (clean.isBlank()) return root to "选择器名不能为空"
        if (clean.contains(' ')) return root to "选择器名里不要有空格"
        if (root.has(clean)) return root to ("已经有同名选择器了：" + clean)
        root.put(clean, JSONObject().put("名称", label.trim().ifBlank { clean }))
        Log.i(TAG, "已添加选择器：" + clean)
        return root to ("已添加选择器：" + clean)
    }

    fun remove(root: JSONObject, name: String): Pair<JSONObject, String> {
        if (!root.has(name)) return root to ("没有这个选择器：" + name)
        root.remove(name)
        Log.i(TAG, "已删除选择器：" + name)
        return root to ("已删除选择器：" + name)
    }

    /** 改显示名称（其余字段保留） */
    fun setLabel(root: JSONObject, name: String, label: String): Pair<JSONObject, String> {
        val entry = root.optJSONObject(name) ?: return root to ("没有这个选择器：" + name)
        entry.put("名称", label)
        root.put(name, entry)
        Log.i(TAG, "已修改选择器名称：" + name + " → " + label)
        return root to ("已更新：" + name)
    }

    // ── 落盘 ────────────────────────────────────────────────────────────────

    fun load(context: Context): JSONObject {
        val file = selectorFile(context)
        return runCatching { if (file.isFile) JSONObject(file.readText(Charsets.UTF_8)) else JSONObject() }
            .getOrElse { JSONObject() }
    }

    fun save(context: Context, root: JSONObject): Boolean {
        val file = selectorFile(context)
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(root.toString(2), Charsets.UTF_8)
            Log.i(TAG, "选择器库已保存：" + file.absolutePath + "（选择器 " + count(root) + " 个）")
            true
        }.onFailure { Log.w(TAG, "保存选择器库失败：" + it.message, it) }.getOrDefault(false)
    }
}
