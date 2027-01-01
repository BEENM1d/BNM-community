package com.beenm.bnm.plugins.tools

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File

/**
 * 手机内改文件：把 BNM 下最常改的几类文本文件列出来、读出来、写回去。
 *
 * 目的：不装文件管理器、不接电脑，也能改插件声明、JS 脚本、命令库 JSON、配色、说明。
 * 只处理文本（json/js/md/txt/bct/theme 等），二进制（dex/apk/zip/图片）只列出不可编辑。
 */
object BnmFileBrowser {

    private const val TAG = "BNM_FileBrowser"
    private const val MAX_FILE_BYTES = 512 * 1024

    private val TEXT_EXT = setOf("json", "js", "md", "txt", "bct", "xml", "csv", "log", "properties")

    data class Entry(val file: File, val label: String, val sizeKb: Long, val editable: Boolean, val bytes: Long) {
        /** 给人看的体积：小于 1KB 显示字节，避免出现 "0KB" */
        val sizeLabel: String get() = if (bytes < 1024) bytes.toString() + "B" else sizeKb.toString() + "KB"
    }

    fun publicRoot(context: Context): File {
        val external = Environment.getExternalStorageDirectory()
        return if (external != null && (external.isDirectory || external.mkdirs())) external
        else context.getExternalFilesDir(null) ?: context.filesDir
    }

    /** 常用可改目录（按重要性排序） */
    fun roots(context: Context): List<Pair<String, File>> = listOf(
        "插件（声明 / 脚本 / 命令 / 配色）" to File(publicRoot(context), "BNM/插件"),
        "资源（文案 / 说明）" to File(publicRoot(context), "BNM/资源"),
        "命令库" to File(publicRoot(context), "BNM/命令库"),
        "核心补丁源码" to File(publicRoot(context), "BNM/核心")
    )

    /** 列出目录下的文件（限制深度与条数，避免卡顿） */
    fun list(root: File, maxDepth: Int = 3, limit: Int = 80): List<Entry> {
        if (!root.isDirectory) return emptyList()
        val base = root.absolutePath.length
        val out = ArrayList<Entry>()
        root.walkTopDown().maxDepth(maxDepth).forEach { f ->
            if (f.isFile && out.size < limit) {
                val rel = f.absolutePath.substring(base).trimStart(File.separatorChar)
                // 跳过插件源码目录（src 下是给编译器读的 .java，不需要在手机里手改）
                val segments = rel.split(File.separatorChar, '/')
                if (segments.any { it.equals("src", ignoreCase = true) }) return@forEach
                out += Entry(
                    file = f,
                    label = rel.replace(File.separatorChar, '/'),
                    sizeKb = f.length() / 1024,
                    editable = isText(f),
                    bytes = f.length()
                )
            }
        }
        return out.sortedBy { it.label }
    }

    fun isText(file: File): Boolean =
        file.extension.lowercase() in TEXT_EXT && file.length() in 1..MAX_FILE_BYTES.toLong()

    /** 读文本（超限或非文本返回 null，并给出原因） */
    fun read(file: File): Pair<String?, String> {
        if (!file.isFile) return null to "文件不存在"
        if (!isText(file)) return null to "这个文件不支持在手机里编辑（" + file.extension + "，" + file.length() / 1024 + "KB）"
        return runCatching { file.readText(Charsets.UTF_8) to ("共 " + file.readText(Charsets.UTF_8).length + " 字") }
            .getOrElse { null to ("读取失败：" + (it.message ?: "未知错误")) }
    }

    /**
     * 保存前校验：能校验的（json）给出**人话错误**（含行列），其余类型直接放过。
     * 返回 null 表示没问题；返回非空字符串是给用户看的提示。
     */
    fun validate(fileName: String, text: String): String? {
        if (!fileName.endsWith(".json", ignoreCase = true)) return null
        // 命令库里的几个已知文件：除了 JSON 合法性，再提醒该有的顶层字段
        libraryHint(fileName)?.let { (aliases, human) ->
            val root = runCatching { org.json.JSONObject(text.trim()) }.getOrNull()
            if (root != null && aliases.none { root.has(it) }) {
                return human
            }
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return "内容是空的（JSON 至少要有 {}）"
        return runCatching {
            val tokener = org.json.JSONTokener(trimmed)
            tokener.nextValue()
            // org.json 是宽松解析：多个 JSON 拼在一起时只吃第一个值，
            // 所以必须自己确认"后面没有多余内容"，否则 {}{} 这种会被误判为合法。
            if (tokener.more()) {
                val rest = tokener.nextClean()
                return "JSON 后面还有多余内容（下一个字符是 " + rest + "）：一个文件里只应有一段 JSON"
            }
            null
        }.getOrElse { error ->
            val message = error.message.orEmpty()
            // org.json 的错误里通常带 "at character N"，换算成行列更好定位
            val index = Regex("at character (\\d+)").find(message)?.groupValues?.get(1)?.toIntOrNull()
            if (index == null) {
                "JSON 有问题：" + message
            } else {
                val before = trimmed.take(index.coerceAtLeast(0))
                val line = before.count { it == '\n' } + 1
                val column = before.length - before.lastIndexOf('\n')
                "JSON 有问题（第 " + line + " 行第 " + column + " 列）：" + message
            }
        }
    }

    /** 命令库已知文件的"应有的顶层字段"（中英文都认）；返回 别名列表 to 人话提示 */
    private fun libraryHint(fileName: String): Pair<List<String>, String>? = when (fileName) {
        "命令.json", "commands.json" ->
            listOf("命令", "commands") to "命令.json 里应该有「命令」这个对象（当前没找到，补全提示会变空）"
        "枚举.json", "enums.json" ->
            listOf("枚举", "enums") to "枚举.json 里应该有「枚举」这个对象（当前没找到）"
        "选择器.json", "selectors.json" ->
            listOf("选择器", "selectors") to "选择器.json 里应该有「选择器」这个对象（当前没找到）"
        "执行语法.json", "execute.json" ->
            listOf("执行", "execute", "语法") to "执行语法.json 里应该有「执行」或「语法」字段（当前没找到）"
        "配置.json", "config.json" ->
            listOf("配置", "config") to "配置.json 里应该有「配置」对象（当前没找到）"
        else -> null
    }

    /** 新建文本文件（不覆盖已存在的文件）；返回 结果说明 */
    fun create(dir: File, name: String, content: String = ""): Pair<Boolean, String> {
        val clean = name.trim()
        if (clean.isBlank()) return false to "文件名不能为空"
        if (clean.contains('/') || clean.contains('\\')) return false to "文件名里不要带路径分隔符"
        if (!clean.contains('.')) return false to "建议带上扩展名，例如 my.json / my.js / 说明.txt"
        val file = File(dir, clean)
        if (file.exists()) return false to "已经存在同名文件：" + clean
        return runCatching {
            dir.mkdirs()
            file.writeText(content, Charsets.UTF_8)
            Log.i(TAG, "已新建：" + file.absolutePath)
            true to ("已新建：" + clean + "（" + content.length + " 字）")
        }.getOrElse { false to ("新建失败：" + (it.message ?: "未知错误")) }
    }

    /** 重命名（同目录内）；返回结果说明 */
    fun rename(file: File, newName: String): Pair<Boolean, String> {
        val target = checkTarget(file, newName) ?: return false to "名字不合法"
        return runCatching {
            if (!file.renameTo(target)) return false to "重命名失败（可能被占用）"
            Log.i(TAG, "重命名：" + file.absolutePath + " → " + target.absolutePath)
            true to ("已重命名为：" + target.name)
        }.getOrElse { false to ("重命名失败：" + (it.message ?: "未知错误")) }
    }

    /** 复制一份（同目录内，方便拿现成文件改出变体） */
    fun copy(file: File, newName: String): Pair<Boolean, String> {
        val target = checkTarget(file, newName) ?: return false to "名字不合法"
        return runCatching {
            if (!file.isFile) return false to "只能复制文件"
            file.copyTo(target, overwrite = false)
            Log.i(TAG, "复制：" + file.absolutePath + " → " + target.absolutePath)
            true to ("已复制为：" + target.name)
        }.getOrElse { false to ("复制失败：" + (it.message ?: "未知错误")) }
    }

    /** 目标名合法性 + 同目录内不重名；不合法返回 null */
    private fun checkTarget(file: File, newName: String): File? {
        val clean = newName.trim()
        if (clean.isBlank()) return null
        if (clean.contains('/') || clean.contains('\\')) return null
        val target = File(file.parentFile ?: return null, clean)
        if (target.exists()) return null
        return target
    }

    /** 删除文件（只删普通文件，不递归删目录） */
    fun delete(file: File): Pair<Boolean, String> {
        if (!file.isFile) return false to "不是文件，不能删"
        return runCatching {
            val ok = file.delete()
            Log.i(TAG, "删除 " + file.absolutePath + " 结果=" + ok)
            if (ok) true to ("已删除：" + file.name) else false to "删除失败（可能被占用）"
        }.getOrElse { false to ("删除失败：" + (it.message ?: "未知错误")) }
    }

    /** 写回文本；返回是否成功 */
    fun write(file: File, text: String): Boolean {
        return runCatching {
            if (file.length() > MAX_FILE_BYTES) {
                Log.w(TAG, "文件过大，拒绝写入：" + file.absolutePath)
                return false
            }
            file.writeText(text, Charsets.UTF_8)
            Log.i(TAG, "已保存：" + file.absolutePath + "（" + text.length + " 字）")
            true
        }.onFailure { Log.w(TAG, "保存失败：" + it.message, it) }.getOrDefault(false)
    }
}
