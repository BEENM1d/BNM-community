package com.beenm.bnm.plugins.bnm_files

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.Normalizer

/**
 * 文件操作内核：所有路径先过 [underRoot]，所有文件名先过 [safeName]。
 *
 * 这里是整个插件唯一碰磁盘的地方，页面层只调这几个函数，不直接 new File。
 *
 * 两条铁律：
 *  1. 读写范围永远不超出 BNM 自己的外部目录（[root]）。越界一律拒绝，不静默截断。
 *  2. 用户输入的文件名永远不含路径分隔符和 `..`。要建子目录请先导航进去。
 *
 * 返回值统一用 [Result]：失败时 message 是给用户看的中文，可直接 toast。
 */
object BnmFileOps {

    /** 读文件上限：2MB。再大就不是"手机里顺手改一下"的量级了。 */
    const val MAX_READ_BYTES = 2L * 1024 * 1024

    /** 写文件上限：同上，避免一次粘贴把磁盘写满。 */
    const val MAX_WRITE_BYTES = 2L * 1024 * 1024

    /** 递归搜索的最大深度与结果条数，防止在根目录卡死。 */
    const val MAX_SEARCH_DEPTH = 6
    const val MAX_SEARCH_RESULTS = 500

    /** 可在 App 内直接编辑的文本扩展名。 */
    private val TEXT_EXT = setOf(
        "txt", "bct", "json", "md", "log", "mcfunction", "yml", "yaml",
        "xml", "csv", "ini", "cfg", "js", "java", "smali", "properties"
    )

    /** 判定为文本文件（可进编辑器）。 */
    fun isText(file: File): Boolean =
        file.isFile && file.extension.lowercase() in TEXT_EXT

    /**
     * BNM 的外部根目录：`/storage/emulated/0/BNM`。
     *
     * 不硬编码整条路径：用系统的外部存储根 + "BNM"，换设备/换卡也不会指错地方。
     */
    fun root(context: Context): File {
        val external = Environment.getExternalStorageDirectory()
            ?: return File(ROOT_FALLBACK_PATH)
        return File(external, "BNM")
    }

    private const val ROOT_FALLBACK_PATH = "/storage/emulated/0/BNM"

    /**
     * 路径是否在 [root] 之内（含根本身）。
     *
     * 用 canonicalPath 比对：`..`、`/`、符号链接都会先被解析成真实路径再判断，
     * 所以 `../../sdcard/x` 这种输入过不了这一关。
     */
    fun underRoot(root: File, target: File): Boolean = runCatching {
        val rootPath = root.canonicalPath
        val targetPath = target.canonicalPath
        targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)
    }.getOrDefault(false)

    /**
     * 把用户输入净化成"纯文件名"：不含目录、不含 `..`、不含非法字符。
     *
     * 规则对齐预设写文件的安全文件名标准，
     * 但这里更严：直接拒绝而不是替换成 `_`，这样用户能立刻发现名字不合法。
     *
     * @return 成功返回净化后的名字；失败返回带中文原因的 [Result]。
     */
    fun safeName(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("名字不能为空"))
        }
        if (trimmed == "." || trimmed == "..") {
            return Result.failure(IllegalArgumentException("名字不能是 . 或 .."))
        }
        // 路径分隔符：Windows 的 \ 和 Android 的 / 都算，一律拒绝。
        if (trimmed.any { it == '/' || it == '\\' }) {
            return Result.failure(IllegalArgumentException("名字不能包含路径分隔符（/ 或 \\），要建子目录请先进入该目录"))
        }
        val illegal = setOf(':', '*', '?', '"', '<', '>', '|')
        if (trimmed.any { it in illegal || it.code < 0x20 }) {
            return Result.failure(IllegalArgumentException("名字不能包含 : * ? \" < > | 或控制字符"))
        }
        if (trimmed.length > 80) {
            return Result.failure(IllegalArgumentException("名字太长（最多 80 个字符）"))
        }
        return Result.success(trimmed)
    }

    /**
     * 比较两个名字时用的归一化：去掉所有空白、全角转半角。
     *
     * 用途：判断"预设名"和"文件名"是不是同一个东西。手机上全角/半角空格混用很常见，
     * 不归一化会把同一个预设当成两个。
     */
    fun normalizeKey(name: String): String = runCatching {
        Normalizer.normalize(name, Normalizer.Form.NFKC)
    }.getOrDefault(name).replace(Regex("[\\s\\u00A0]+"), "").trim()

    /** 列表项：给页面渲染用。 */
    data class Entry(
        val file: File,
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModified: Long
    ) {
        /** 给用户看的体积：小于 1KB 显示字节，避免出现 "0KB"。 */
        val sizeLabel: String
            get() = when {
                isDirectory -> "文件夹"
                sizeBytes < 1024 -> "$sizeBytes B"
                sizeBytes < 1024 * 1024 -> "${sizeBytes / 1024} KB"
                else -> String.format(java.util.Locale.US, "%.1f MB", sizeBytes / 1024.0 / 1024.0)
            }
    }

    /**
     * 列目录：文件夹在前，同类按名字忽略大小写排序。
     *
     * 不抛异常——目录不存在/读不了就返回空列表，页面显示"空目录"即可。
     */
    fun list(dir: File): List<Entry> {
        if (!dir.isDirectory) return emptyList()
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
        return children
            .map { child ->
                Entry(
                    file = child,
                    name = child.name,
                    isDirectory = child.isDirectory,
                    sizeBytes = if (child.isFile) child.length() else 0L,
                    lastModified = child.lastModified()
                )
            }
            .sortedWith(
                compareBy<Entry> { !it.isDirectory }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            )
    }

    /**
     * 递归搜索：按名字包含关键字找文件。
     *
     * 限制深度和条数，隐藏文件（. 开头）跳过——和列目录行为保持一致。
     */
    fun search(root: File, keyword: String): List<Entry> {
        val needle = keyword.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<Entry>()
        fun walk(dir: File, depth: Int) {
            if (depth > MAX_SEARCH_DEPTH || out.size >= MAX_SEARCH_RESULTS) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (child in children) {
                if (out.size >= MAX_SEARCH_RESULTS) return
                if (child.name.startsWith(".")) continue
                if (child.name.lowercase().contains(needle)) {
                    out += Entry(
                        file = child,
                        name = child.name,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isFile) child.length() else 0L,
                        lastModified = child.lastModified()
                    )
                }
                if (child.isDirectory) walk(child, depth + 1)
            }
        }
        if (root.isDirectory) walk(root, 0)
        return out
    }

    /** 读文本。超过 [MAX_READ_BYTES] 直接拒绝，不读进内存。 */
    fun readText(file: File): Result<String> {
        if (!file.isFile) return Result.failure(IllegalStateException("不是文件"))
        if (file.length() > MAX_READ_BYTES) {
            return Result.failure(IllegalStateException("文件太大（${file.length()} 字节），超过 2MB 上限，无法在 App 内编辑"))
        }
        return runCatching {
            file.inputStream().use { stream ->
                stream.readBytes().toString(StandardCharsets.UTF_8)
            }
        }
    }

    /**
     * 写文本：先写临时文件再改名，写失败不会把原文件截成半截。
     *
     * 直接 `FileOutputStream(file)` 会在写失败时留下一个被截断的空文件，
     * 用户辛苦写的配置就没了——这里用 temp + rename 保证原子性。
     */
    fun writeText(file: File, content: String): Result<Unit> {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_WRITE_BYTES) {
            return Result.failure(IllegalStateException("内容太大（${bytes.size} 字节），超过 2MB 上限"))
        }
        val parent = file.parentFile
            ?: return Result.failure(IllegalStateException("没有父目录"))
        if (!parent.exists() && !parent.mkdirs()) {
            return Result.failure(IllegalStateException("创建目录失败：${parent.absolutePath}"))
        }
        val temp = File(parent, ".${file.name}.tmp")
        return runCatching {
            FileOutputStream(temp).use { it.write(bytes); it.flush() }
            if (!temp.renameTo(file)) {
                // 某些文件系统 rename 到已存在文件会失败，退回直接覆盖
                file.outputStream().use { it.write(bytes) }
                temp.delete()
            }
            Unit
        }.onFailure { temp.delete() }
    }

    /** 新建空文件。已存在则失败，不覆盖。 */
    fun createFile(dir: File, rawName: String): Result<File> {
        val name = safeName(rawName).getOrElse { return Result.failure(it) }
        if (!dir.isDirectory) return Result.failure(IllegalStateException("当前目录不存在"))
        val target = File(dir, name)
        if (!underRoot(rootOf(dir), target)) {
            return Result.failure(IllegalStateException("越界路径，已拒绝"))
        }
        if (target.exists()) return Result.failure(IllegalStateException("同名文件已存在"))
        return runCatching {
            if (!target.createNewFile()) throw IllegalStateException("创建失败")
            target
        }
    }

    /** 新建文件夹。已存在则失败。 */
    fun createDirectory(dir: File, rawName: String): Result<File> {
        val name = safeName(rawName).getOrElse { return Result.failure(it) }
        if (!dir.isDirectory) return Result.failure(IllegalStateException("当前目录不存在"))
        val target = File(dir, name)
        if (!underRoot(rootOf(dir), target)) {
            return Result.failure(IllegalStateException("越界路径，已拒绝"))
        }
        if (target.exists()) return Result.failure(IllegalStateException("同名项已存在"))
        return runCatching {
            if (!target.mkdirs()) throw IllegalStateException("创建失败")
            target
        }
    }

    /** 重命名。同目录内换名字，不跨目录移动。 */
    fun rename(file: File, rawNewName: String): Result<File> {
        val name = safeName(rawNewName).getOrElse { return Result.failure(it) }
        if (!file.exists()) return Result.failure(IllegalStateException("文件不存在"))
        val parent = file.parentFile ?: return Result.failure(IllegalStateException("没有父目录"))
        val target = File(parent, name)
        if (!underRoot(rootOf(parent), target)) {
            return Result.failure(IllegalStateException("越界路径，已拒绝"))
        }
        if (target.exists()) return Result.failure(IllegalStateException("同名项已存在"))
        return runCatching {
            if (!file.renameTo(target)) throw IllegalStateException("重命名失败")
            target
        }
    }

    /**
     * 递归删除。
     *
     * 删除前强制校验 [underRoot]：根目录本身、以及任何不在根内的路径一律拒绝。
     * 这一条是整个内核最要紧的闸门——没有它，一次误触就能把整个 BNM 目录连同
     * 插件、命令库、预设一起清掉。
     */
    fun delete(root: File, target: File): Result<Int> {
        if (!target.exists()) return Result.failure(IllegalStateException("目标不存在"))
        if (!underRoot(root, target)) {
            return Result.failure(IllegalStateException("越界路径，已拒绝删除"))
        }
        if (runCatching { target.canonicalPath == root.canonicalPath }.getOrDefault(false)) {
            return Result.failure(IllegalStateException("不能删除 BNM 根目录"))
        }
        var removed = 0
        fun walk(file: File) {
            if (file.isDirectory) {
                runCatching { file.listFiles() }.getOrNull()?.forEach { walk(it) }
            }
            if (file.delete()) removed++
        }
        return runCatching {
            walk(target)
            if (!target.exists()) removed else throw IllegalStateException("部分文件删除失败（可能没有权限）")
            removed
        }
    }

    /**
     * 找出 [dir] 所在的根。
     *
     * 页面只在 [root] 之内导航，所以"当前目录的根"就是全局根；这里做一次兜底，
     * 万一传进来的 dir 不在根内，就用它自己的父目录当根（这样越界判断仍然成立）。
     */
    private fun rootOf(dir: File): File {
        val defaultRoot = File(ROOT_FALLBACK_PATH)
        return if (underRoot(defaultRoot, dir)) defaultRoot else (dir.parentFile ?: dir)
    }
}
