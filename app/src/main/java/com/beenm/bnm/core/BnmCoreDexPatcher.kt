package com.beenm.bnm.core

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.Log
import java.io.File

/**
 * 软件包（宿主）热更新：把 BNM/核心/classes.dex 插到 App 自己的类加载器最前面。
 *
 * 原理与 Tinker 相同：在 Application.attachBaseContext（越早越好）里，把补丁 dex 的
 * dexElements 插到宿主 PathClassLoader 的 dexElements **之前**。此后任何**尚未加载**的类
 * 都会优先从补丁 dex 取——包括 BnmHost、OverlayService、MainActivity 以及全部内置插件类。
 *
 * 因此：改宿主/内置插件的源码 -> 重新编出补丁 dex -> 放进 BNM/核心/ -> 重启 App，
 * 新逻辑就生效了，**不需要重新安装 APK**。
 *
 * 安全与兜底：
 *   - 受「允许代码插件」开关约束（默认关闭）；
 *   - 补丁 dex 会先拷到 code_cache 并置只读（ART 拒绝加载可写 dex）；
 *   - 任何一步失败都只是"不生效"，绝不影响启动（全程 try/catch + 日志）；
 *   - 删掉 BNM/核心/ 目录即可回到 APK 自带实现（天然回滚）。
 */
object BnmCoreDexPatcher {

    private const val TAG = "BNM_CorePatch"
    private const val PATCH_DIR = "BNM/核心"
    private const val PREF_FILE = "bnm_prefs"
    private const val KEY_ALLOW_CODE = "core.allow_code_plugins"

    /** 补丁是否已装（供诊断页/日志用） */
    @Volatile
    var applied: Boolean = false
        private set

    @Volatile
    var appliedInfo: String = ""
        private set

    /** 用户可放补丁的目录 */
    fun patchDir(context: Context): File {
        val external = File(Environment.getExternalStorageDirectory(), PATCH_DIR)
        if (external.isDirectory) return external
        return File(context.getExternalFilesDir(null) ?: context.filesDir, PATCH_DIR)
    }

    /** 补丁现状（管理页展示用） */
    data class PatchInfo(
        val dir: String,
        val files: List<String>,
        val version: String?,
        val md5Ok: Boolean?,
        val applied: Boolean,
        val detail: String
    )

    fun info(context: Context): PatchInfo {
        val dir = patchDir(context)
        val files = listOf("classes.dex", "classes2.dex", "classes3.dex")
            .map { File(dir, it) }.filter { it.isFile && it.length() > 0L }
            .map { it.name + " (" + it.length() + "B)" }
        val meta = readMeta(dir)
        return PatchInfo(
            dir = dir.absolutePath,
            files = files,
            version = meta?.optString("version")?.takeIf { it.isNotBlank() },
            md5Ok = meta?.optString("md5")?.takeIf { it.isNotBlank() }?.let { verifyMd5(File(dir, "classes.dex"), it) },
            applied = applied,
            detail = appliedInfo
        )
    }

    /** 删除补丁（回滚到 APK 自带实现），需要冷启动才完全生效 */
    fun clear(context: Context): Boolean {
        val dir = patchDir(context)
        var removed = 0
        dir.listFiles()?.forEach { if (it.isFile && it.name.endsWith(".dex")) { if (it.delete()) removed++ } }
        File(dir, "patch.json").takeIf { it.exists() }?.delete()
        File(context.codeCacheDir, "bnm_core_patch").deleteRecursively()
        applied = false
        appliedInfo = ""
        Log.i(TAG, "已删除核心补丁：" + removed + " 个 dex（重启后回到 APK 自带实现）")
        return removed > 0
    }

    private fun readMeta(dir: File): org.json.JSONObject? = runCatching {
        val f = File(dir, "patch.json")
        if (!f.isFile) null else org.json.JSONObject(f.readText(Charsets.UTF_8))
    }.getOrNull()

    private fun verifyMd5(file: File, expected: String): Boolean = runCatching {
        if (!file.isFile) return false
        val md = java.security.MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }.equals(expected.trim().lowercase(), ignoreCase = true)
    }.getOrDefault(false)

    /** 在 attachBaseContext 里调用；返回是否装载了补丁 */
    fun installIfPresent(context: Context): Boolean {
        if (!BnmBuildPolicy.allowCorePatch) {
            if (patchDir(context).isDirectory) Log.i(TAG, "正式版忽略核心补丁：" + patchDir(context).absolutePath)
            return false
        }
        return runCatching { install(context) }
            .onFailure { Log.w(TAG, "装载核心补丁失败：" + (it.message ?: it.javaClass.simpleName)) }
            .getOrDefault(false)
    }

    private fun install(context: Context): Boolean {
        if (!allowCode(context)) {
            if (patchDir(context).isDirectory) Log.i(TAG, "发现 " + PATCH_DIR + " 但未开启「允许代码插件」，跳过")
            return false
        }
        val dir = patchDir(context)
        val dexFiles = listOf("classes.dex", "classes2.dex", "classes3.dex").map { File(dir, it) }
            .filter { it.isFile && it.length() > 0L }
        if (dexFiles.isEmpty()) return false

        // 可选校验：BNM/核心/patch.json 里写 md5 时，先核对 classes.dex 再装
        val meta = readMeta(dir)
        val expectedMd5 = meta?.optString("md5")?.trim().orEmpty()
        if (expectedMd5.isNotBlank()) {
            val first = dexFiles.first()
            if (!verifyMd5(first, expectedMd5)) {
                Log.w(TAG, "核心补丁校验失败（md5 不匹配），已拒绝装载：" + first.absolutePath)
                return false
            }
            Log.i(TAG, "核心补丁 md5 校验通过，版本=" + (meta?.optString("version") ?: "未标注"))
        }

        val sig = dexFiles.joinToString("_") { it.length().toString() + "-" + it.lastModified().toString() }
        val work = File(context.codeCacheDir, "bnm_core_patch")
        val out = ArrayList<File>()
        work.mkdirs()
        dexFiles.forEachIndexed { index, src ->
            // 关键：按"内容签名"命名快照。ART 会按路径缓存 DexFile，固定路径会让"装了新补丁却仍读旧 dex"。
            val itemSig = src.length().toString() + "-" + src.lastModified().toString()
            val target = File(work, "patch" + index + "-" + itemSig + ".dex")
            if (!target.exists() || target.length() != src.length()) {
                target.delete()
                src.copyTo(target, overwrite = true)
            }
            target.setReadOnly()
            out += target
        }

        val ok = insertIntoAppClassLoader(context.classLoader, out)
        if (ok) {
            applied = true
            appliedInfo = out.joinToString(", ") { it.name + "(" + it.length() + "B)" } + " sig=" + sig
            Log.i(TAG, "核心补丁已装载，宿主逻辑以补丁为准：" + appliedInfo)
        } else {
            Log.w(TAG, "核心补丁未能插入类加载器（可能被系统限制），保持 APK 自带实现")
        }
        return ok
    }

    private fun allowCode(context: Context): Boolean =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_ALLOW_CODE, false)

    /**
     * 反射把补丁 dex 的 dexElements 插到原 dexElements 前面。
     * 各版本 DexPathList.makePathElements 签名不同，逐个尝试。
     */
    private fun insertIntoAppClassLoader(loader: ClassLoader, dexFiles: List<File>): Boolean {
        val baseDexCls = Class.forName("dalvik.system.BaseDexClassLoader")
        val pathListField = baseDexCls.getDeclaredField("pathList").apply { isAccessible = true }
        val pathList = pathListField.get(loader) ?: return false
        val dexElementsField = pathList.javaClass.getDeclaredField("dexElements").apply { isAccessible = true }
        val original = dexElementsField.get(pathList) as Array<*>
        if (original.isEmpty()) return false

        val elementCls = original[0]!!.javaClass
        val patchElements = makeElements(pathList.javaClass, elementCls, dexFiles) ?: return false

        val total = patchElements.size + original.size
        val merged = java.lang.reflect.Array.newInstance(elementCls, total)
        patchElements.forEachIndexed { i, e -> java.lang.reflect.Array.set(merged, i, e) }
        original.forEachIndexed { i, e -> java.lang.reflect.Array.set(merged, patchElements.size + i, e) }
        dexElementsField.set(pathList, merged)
        return true
    }

    /** 造 Element[]：不同 Android 版本 DexPathList 的工厂方法签名不同，按运行时真实签名自适应 */
    private fun makeElements(pathListCls: Class<*>, elementCls: Class<*>, dexFiles: List<File>): Array<Any>? {
        val files: List<File> = dexFiles
        val factories = pathListCls.declaredMethods.filter {
            java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                (it.name.startsWith("makePathElements") || it.name.startsWith("makeDexElements")) &&
                Array::class.java.isAssignableFrom(it.returnType)
        }
        Log.i(
            TAG,
            "候选工厂方法：" + factories.joinToString(" | ") {
                it.name + "(" + it.parameterTypes.joinToString(",") { p -> p.simpleName } + ")"
            }
        )
        for (m in factories) {
            m.isAccessible = true
            val args = arrayOfNulls<Any?>(m.parameterTypes.size)
            var ok = true
            val suppressed = ArrayList<Any>()
            var listIndex = 0
            m.parameterTypes.forEachIndexed { i, p ->
                when {
                    List::class.java.isAssignableFrom(p) -> {
                        // 只有第一个 List 参数是输入文件；其余（如抑制异常列表）必须是空列表，
                        // 否则会被当成输入，dex 打开失败也会被静默吞掉。
                        args[i] = if (listIndex == 0) files else suppressed
                        listIndex++
                    }
                    p == File::class.java -> args[i] = null
                    p == ClassLoader::class.java -> args[i] = pathListCls.classLoader
                    p == Boolean::class.javaPrimitiveType -> args[i] = false
                    else -> ok = false
                }
            }
            if (!ok) continue
            val result = runCatching { m.invoke(null, *args) }
                .onFailure { Log.w(TAG, m.name + " 调用失败：" + (it.cause?.message ?: it.message)) }
                .getOrNull() ?: continue
            if (suppressed.isNotEmpty()) {
                Log.w(TAG, "补丁 dex 打开时的抑制异常：" + suppressed.joinToString(" ; ") { it.toString() })
            }
            if (result is Array<*> && result.isNotEmpty()) {
                Log.i(TAG, "使用工厂方法：" + m.name + "（元素数=" + result.size + "）")
                @Suppress("UNCHECKED_CAST")
                return result as Array<Any>
            }
        }
        return null
    }
}
