package com.beenm.bnm.plugins.tools

import android.content.Context
import android.os.Environment
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 配置包：把"你改过的东西"打成一个 zip，换机/备份/分享都能用。
 *
 * 包含：
 *   - BNM/资源 下全部        图标、素材、文案覆盖
 *   - BNM/插件 下全部        plugin.json / commands / bct / themes / prompts / scripts（跳过 src 与 dex，避免包很大）
 *   - BNM/命令库 下全部      你自己的命令库
 *   - prefs.json             界面相关偏好（主题、UI 自定义、语言、悬浮窗等，全量导出）
 *
 * 导出到 BNM/导出/<时间戳>.zip；要导入的包放进 BNM/导入/ 后在管理页点导入。
 * 导入是"覆盖式"的：包里有什么就覆盖什么，没提到的保持不动；导入后建议重启 App。
 */
object BnmConfigPack {

    private const val TAG = "BNM_ConfigPack"
    private const val DIR_EXPORT = "BNM/导出"
    private const val DIR_IMPORT = "BNM/导入"
    private const val PREFS_FILE = "bnm_prefs"
    private const val META_NAME = "bnm-config.json"
    private const val PREFS_ENTRY = "prefs.json"

    data class PackInfo(val file: File, val name: String, val sizeKb: Long, val meta: String?)

    private fun publicRoot(context: Context): File {
        val external = Environment.getExternalStorageDirectory()
        return if (external != null && (external.isDirectory || external.mkdirs())) external
        else context.getExternalFilesDir(null) ?: context.filesDir
    }

    fun exportDir(context: Context): File = File(publicRoot(context), DIR_EXPORT)
    fun importDir(context: Context): File = File(publicRoot(context), DIR_IMPORT)

    /** 导出：返回生成的 zip；失败返回 null（原因写日志） */
    fun export(context: Context): File? {
        return runCatching {
            val dir = exportDir(context).apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val out = File(dir, "bnm-config-" + stamp + ".zip")
            ZipOutputStream(out.outputStream().buffered()).use { zip ->
                var count = 0
                count += zipDir(zip, File(publicRoot(context), "BNM/资源"), "BNM/资源", { true })
                count += zipDir(zip, File(publicRoot(context), "BNM/插件"), "BNM/插件") { f ->
                    shouldIncludePluginFile(f)
                }
                count += zipDir(zip, File(publicRoot(context), "BNM/命令库"), "BNM/命令库", { true })
                zip.putNextEntry(ZipEntry(PREFS_ENTRY))
                zip.write(exportPrefs(context).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(META_NAME))
                zip.write(
                    JSONObject()
                        .put("version", 1)
                        .put("createdAt", System.currentTimeMillis())
                        .put("entries", count)
                        .toString(2).toByteArray(Charsets.UTF_8)
                )
                zip.closeEntry()
                Log.i(TAG, "配置包已导出：" + out.absolutePath + "（" + count + " 个文件）")
            }
            out
        }.onFailure { Log.w(TAG, "导出配置包失败：" + it.message, it) }.getOrNull()
    }

    /**
     * 打包时是否带上这个插件文件：
     *   - 带上：plugin.json、scripts 下的 js、commands、themes、bct、prompts、说明.txt，以及 src 下的 java 源码
     *     （都是纯文本、很小；带上才能真正把"自己写的插件"分享给别人）
     *   - 跳过：dex、apk、zip 这类二进制（体积大，且导入别人的编译产物有风险，请自行拷贝）
     */
    fun shouldIncludePluginFile(file: File): Boolean {
        val name = file.name.lowercase()
        if (name.endsWith(".dex") || name.endsWith(".apk") || name.endsWith(".zip")) return false
        val textish = setOf(
            "json", "js", "md", "txt", "bct", "java", "kt", "xml", "csv", "properties"
        )
        return file.extension.lowercase() in textish
    }

    /** 列出可导入的配置包（BNM/导入 下的 zip，最新在前） */
    fun listImportable(context: Context): List<PackInfo> {
        val dir = importDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".zip", true) } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.map { f ->
            PackInfo(
                file = f,
                name = f.name,
                sizeKb = f.length() / 1024,
                meta = runCatching {
                    ZipInputStream(f.inputStream().buffered()).use { zin ->
                        var e = zin.nextEntry
                        while (e != null) {
                            if (e.name == META_NAME) {
                                val text = zin.readBytes().toString(Charsets.UTF_8)
                                val o = JSONObject(text)
                                return@runCatching "导出条目 " + o.optInt("entries") + " 个"
                            }
                            e = zin.nextEntry
                        }
                        null
                    }
                }.getOrNull()
            )
        }
    }

    /**
     * 导入：覆盖式恢复，返回可展示的结果文案。
     * 也支持从系统文件选择器拿到的 Uri（用户自己拷进来的 zip 常常不属于本应用 uid，
     * 直接按路径读会 EACCES，走 SAF 就一定能读）。
     */
    fun importFromUri(context: Context, uri: android.net.Uri): String {
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: return "导入失败：读不到这个文件（换用系统文件选择器再选一次）"
        return importStream(context, stream, uri.toString())
    }

    fun import(context: Context, zipFile: File): String =
        importStream(context, zipFile.inputStream().buffered(), zipFile.absolutePath)

    /** 导入前先自动备份一份，改坏了可以用它一键回到导入前 */
    fun autoBackupBeforeImport(context: Context): File? {
        return runCatching {
            val src = export(context) ?: return null
            val dir = importDir(context).apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val target = File(dir, "自动备份-导入前-" + stamp + ".zip")
            src.copyTo(target, overwrite = true)
            Log.i(TAG, "导入前已自动备份：" + target.absolutePath)
            target
        }.onFailure { Log.w(TAG, "自动备份失败：" + it.message) }.getOrNull()
    }

    private fun importStream(context: Context, input: java.io.InputStream, label: String): String {
        return runCatching {
            val backup = autoBackupBeforeImport(context)
            val root = publicRoot(context)
            var files = 0
            var prefs = 0
            ZipInputStream(input.buffered()).use { zin ->
                var entry = zin.nextEntry
                // 先读进内存再写盘：避免 zip 流被目录创建打断
                while (entry != null) {
                    val name = entry.name
                    if (!entry.isDirectory) {
                        val bytes = zin.readBytes()
                        if (name == PREFS_ENTRY) {
                            prefs = restorePrefs(context, bytes.toString(Charsets.UTF_8))
                        } else if (name == META_NAME) {
                            // 元信息不用落盘
                        } else if (name.startsWith("BNM/")) {
                            val target = File(root, name)
                            target.parentFile?.mkdirs()
                            target.writeBytes(bytes)
                            files++
                        }
                    }
                    entry = zin.nextEntry
                }
            }
            val msg = "导入完成：文件 " + files + " 个，偏好 " + prefs + " 项（重启 App 后全部生效）" +
                (backup?.let { "；导入前已自动备份：" + it.name + "（在 BNM/导入 里可一键恢复）" } ?: "；自动备份未生成")
            Log.i(TAG, msg + " ← " + label)
            msg
        }.onFailure { Log.w(TAG, "导入配置包失败：" + it.message, it) }
            .getOrElse { "导入失败：" + (it.message ?: it.javaClass.simpleName) }
    }

    // ── 内部 ────────────────────────────────────────────────────────────────

    private fun zipDir(
        zip: ZipOutputStream,
        dir: File,
        entryPrefix: String,
        filter: (File) -> Boolean
    ): Int {
        if (!dir.isDirectory) return 0
        var count = 0
        dir.walkTopDown().forEach { f ->
            if (!f.isFile) return@forEach
            if (!filter(f)) return@forEach
            val rel = f.absolutePath.substring(dir.absolutePath.length).trimStart(File.separatorChar)
            val entryName = (entryPrefix + "/" + rel).replace('\\', '/')
            runCatching {
                zip.putNextEntry(ZipEntry(entryName))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    private fun exportPrefs(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val json = JSONObject()
        prefs.all.forEach { (k, v) ->
            if (v != null) json.put(k, v.toString())
        }
        return json.toString(2)
    }

    private fun restorePrefs(context: Context, text: String): Int {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return 0
        val editor = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit()
        var n = 0
        json.keys().forEach { k ->
            val raw = json.optString(k)
            when {
                raw == "true" || raw == "false" -> editor.putBoolean(k, raw == "true")
                raw.toIntOrNull() != null -> editor.putInt(k, raw.toInt())
                raw.toLongOrNull() != null -> editor.putLong(k, raw.toLong())
                else -> editor.putString(k, raw)
            }
            n++
        }
        editor.commit()
        return n
    }
}
