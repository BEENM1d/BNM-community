package com.beenm.bnm.core

import android.content.Context
import android.os.Build
import android.util.Log
import dalvik.system.DexClassLoader
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * 设备端 Java 源码编译：BNM/插件/<插件id>/src 目录下的 .java 到 classes.dex。
 *
 * 链路（全部在设备上跑，不需要电脑）：
 *   1. ECJ（assets/compiler/ecj.dex，javac 兼容的纯 Java 编译器）把 .java 编成 .class；
 *   2. D8（assets/compiler/dexer.dex）把 .class 编成 classes.dex；
 *   3. 产物交给 [BnmPluginClassLoader] 走"外部覆盖 dex"这条既有装载路径，
 *      因此内置插件与外部插件一视同仁：改源码 -> 重载 -> 生效。
 *
 * 编译期依赖（用户可放）：
 *   - BNM/编译依赖/android.jar：写用到 Android API 的插件必需（SDK 里那个文件直接拷过来）；
 *   - BNM/编译依赖 目录下的其它 jar：第三方依赖；
 *   - 契约 com.beenm.bnm.core.* 由随包自带的 assets/compiler/bnm-api.jar 提供。
 */
object BnmSourceCompiler {

    private const val TAG = "BNM_Compile"
    private const val ASSET_DIR = "compiler"
    private const val ECJ_DEX = "ecj.dex"
    private const val DEXER_DEX = "dexer.dex"
    private const val API_JAR = "bnm-api.jar"

    /** 随包的裁剪版 Android API 签名（android/java/javax/org/dalvik），省掉手动拷 android.jar */
    private const val ANDROID_STUB = "android-stub.jar"

    /** 构建期生成的全量 App 类索引：让设备端能编译引用任意 App 内部类的源码 */
    private const val APP_API_JAR = "bnm-app-api.jar"

    /** 编译器工具版本：随包的 jar / dex 变化时必须递增，旧的 code_cache 直编译工具会被重新展开。 */
    private const val TOOLS_VERSION = 2
    private const val TOOLS_VERSION_FILE = ".tools-version"

    /** 设备端编译要求 API 26+（D8 用到 java.nio.file） */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 26 && BnmBuildPolicy.allowOnDeviceCompile

    /** 最近一次编译结果 / 报错（管理页展示用）：插件 id → 文案 */
    private val lastResults = LinkedHashMap<String, String>()
    private val lastErrors = LinkedHashMap<String, String>()

    fun lastResult(pluginId: String): String? = lastResults[pluginId]
    fun lastError(pluginId: String): String? = lastErrors[pluginId]

    /** 立刻重编某个插件的源码（管理页按钮用），返回结果文案 */
    fun compileNow(context: Context, pluginId: String, pluginDir: File, depsRoot: File): String {
        val files = sourceFiles(pluginDir)
        if (files.isEmpty()) return "没有源码（" + sourceDir(pluginDir).absolutePath + "）"
        val dex = ensureCompiled(context, pluginId, pluginDir, depsRoot, force = true)
        return lastResults[pluginId] ?: if (dex != null) "编译成功" else (lastErrors[pluginId] ?: "编译失败")
    }

    /** 把所有插件目录下的源码都编一遍（管理页按钮用）：返回 成功 / 失败 数 */
    fun compileAll(context: Context, pluginRoot: File, depsRoot: File): Pair<Int, Int> {
        var ok = 0
        var bad = 0
        pluginRoot.listFiles()?.sortedBy { it.name }?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            if (sourceFiles(dir).isEmpty()) return@forEach
            val id = dir.name
            val dex = ensureCompiled(context, id, dir, depsRoot, force = true)
            if (dex != null) ok++ else bad++
        }
        return ok to bad
    }

    /**
     * 设备端编译"宿主/内置插件替换"源码：BNM/核心/src 目录下的 .java → 就地生成 BNM/核心/classes.dex。
     * 配合 BnmCoreDexPatcher（启动最早期注入），改宿主代码也能在手机上完成，冷启动生效。
     */
    fun compileCorePatch(context: Context, patchDir: File, depsRoot: File): String {
        if (!BnmBuildPolicy.allowCorePatch || !BnmBuildPolicy.allowOnDeviceCompile) {
            return "正式版已禁用核心补丁与设备端编译"
        }
        if (!supported) return "设备端编译需要 Android 8.0+"
        val srcDir = File(patchDir, "src")
        val sources = srcDir.listFiles { f -> f.isFile && f.name.endsWith(".java", ignoreCase = true) }
            ?.sortedBy { it.name } ?: emptyList()
        if (sources.isEmpty()) return "没有源码：" + srcDir.absolutePath
        return runCatching {
            val cacheDir = File(context.codeCacheDir, "bnm_core_src_build")
            cacheDir.deleteRecursively()
            cacheDir.mkdirs()
            val outDex = File(cacheDir, "classes.dex")
            compile(context, "core", sources, cacheDir, depsRoot, outDex)
            val target = File(patchDir, "classes.dex")
            outDex.copyTo(target, overwrite = true)
            val md5 = md5Of(target)
            val version = java.text.SimpleDateFormat("yyyyMMdd.HHmm", java.util.Locale.US).format(java.util.Date())
            File(patchDir, "patch.json").writeText(
                "{\"version\":\"" + version + "\",\"md5\":\"" + md5 + "\"}", Charsets.UTF_8
            )
            val msg = "编译成功：" + sources.size + " 个源文件 → " + target.length() + "B（md5 " + md5.take(8) +
                "），重启 App 生效"
            Log.i(TAG, "核心补丁源码编译完成：" + msg)
            lastResults["core"] = msg
            lastErrors.remove("core")
            msg
        }.getOrElse {
            val reason = describe(it)
            lastErrors["core"] = reason
            Log.w(TAG, "核心补丁源码编译失败：" + reason)
            "编译失败：" + reason
        }
    }

    /**
     * 启动时自动检查：BNM/核心/src 的源码比 BNM/核心/classes.dex 新就自动编译。
     * 这样"改源码 → 重启"两步就能生效，不需要手动点按钮（本次编译结果下次冷启动生效）。
     */
    fun autoCompileCorePatchIfNeeded(context: Context, patchDir: File, depsRoot: File): String? {
        if (!BnmBuildPolicy.allowCorePatch || !BnmBuildPolicy.allowOnDeviceCompile) {
            Log.i(TAG, "核心补丁源码：正式版已禁用")
            return null
        }
        if (!supported) {
            Log.i(TAG, "核心补丁源码：设备不支持（需 Android 8+）")
            return null
        }
        val allow = context.getSharedPreferences("bnm_prefs", Context.MODE_PRIVATE)
            .getBoolean("core.allow_code_plugins", false)
        if (!allow) {
            Log.i(TAG, "核心补丁源码：未开启「允许代码插件」，跳过")
            return null
        }
        val sources = File(patchDir, "src")
            .listFiles { f -> f.isFile && f.name.endsWith(".java", ignoreCase = true) } ?: emptyArray()
        if (sources.isEmpty()) {
            Log.i(TAG, "核心补丁源码：目录里没有 .java（" + File(patchDir, "src").absolutePath + "）")
            return null
        }
        val dex = File(patchDir, "classes.dex")
        val newest = sources.maxOf { it.lastModified() }
        if (dex.isFile && dex.lastModified() >= newest) {
            Log.i(TAG, "核心补丁源码：已是最新，跳过（" + dex.absolutePath + "）")
            return null
        }
        val msg = compileCorePatch(context, patchDir, depsRoot)
        Log.i(TAG, "核心补丁源码自动编译：" + msg)
        return msg
    }

    private fun md5Of(file: File): String = runCatching {
        val md = java.security.MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    /** 源码目录：BNM/插件/<id>/src */
    fun sourceDir(pluginDir: File): File = File(pluginDir, "src")

    fun sourceFiles(pluginDir: File): List<File> =
        sourceDir(pluginDir).listFiles { f -> f.isFile && f.name.endsWith(".java", ignoreCase = true) }
            ?.sortedBy { it.name } ?: emptyList()

    /**
     * 需要时编译源码，返回可加载的 classes.dex；没有源码 / 编译失败 / 设备不支持时返回 null。
     * 结果缓存在 code_cache，源码没变就直接复用。
     */
    fun ensureCompiled(
        context: Context,
        pluginId: String,
        pluginDir: File,
        depsRoot: File,
        force: Boolean = false
    ): File? {
        if (!supported) {
            Log.w(TAG, "设备端编译已关闭或系统版本不支持，跳过：" + pluginId)
            return null
        }
        val sources = sourceFiles(pluginDir)
        if (sources.isEmpty()) return null

        val safeId = pluginId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val cacheDir = File(context.codeCacheDir, "bnm_src_build/" + safeId)
        val outDex = File(cacheDir, "classes.dex")
        val newestSource = sources.maxOf { it.lastModified() }
        if (!force && outDex.exists() && outDex.lastModified() >= newestSource) {
            Log.i(TAG, "复用已编译的插件 dex：" + pluginId)
            lastResults[pluginId] = "复用缓存（" + outDex.length() + "B，" + sources.size + " 个源文件）"
            lastErrors.remove(pluginId)
            return outDex
        }

        return runCatching { compile(context, pluginId, sources, cacheDir, depsRoot, outDex) }
            .onSuccess {
                lastResults[pluginId] = "编译成功（" + sources.size + " 个源文件 → " + (it?.length() ?: 0L) + "B）"
                lastErrors.remove(pluginId)
            }
            .onFailure {
                val reason = describe(it)
                Log.w(TAG, "编译失败 " + pluginId + "：" + reason)
                lastErrors[pluginId] = reason
            }
            .getOrNull()
    }

    private fun compile(
        context: Context,
        pluginId: String,
        sources: List<File>,
        cacheDir: File,
        depsRoot: File,
        outDex: File
    ): File? {
        cacheDir.mkdirs()
        val toolsDir = extractTools(context)
        val ecjDex = File(toolsDir, ECJ_DEX)
        val dexerDex = File(toolsDir, DEXER_DEX)
        val apiJar = File(toolsDir, API_JAR)
        val stubJar = File(toolsDir, ANDROID_STUB)

        // 编译期 classpath：用户放的 jar（可覆盖）→ 契约 → 随包 Android API stub
        val cp = ArrayList<String>()
        if (depsRoot.isDirectory) {
            depsRoot.listFiles { f -> f.isFile && f.name.endsWith(".jar", true) }?.sortedBy { it.name }?.forEach {
                cp += it.absolutePath
            }
        }
        // 全量 App 类索引（构建期生成，已包含 core 契约）：有它才能编译引用 App 内部类的源码。
        // 注意不能再单独加一份 bnm-api.jar——两者都定义 core.* 时 D8 会报 "Classpath type already present"。
        val appApiJar = File(toolsDir, APP_API_JAR)
        cp += if (appApiJar.isFile && appApiJar.length() > 0L) appApiJar.absolutePath else apiJar.absolutePath
        if (stubJar.isFile && stubJar.length() > 0L) cp += stubJar.absolutePath

        val classesDir = File(cacheDir, "classes").apply { deleteRecursively(); mkdirs() }
        val ecjLoader = DexClassLoader(ecjDex.absolutePath, toolsDir.absolutePath, null, javaClass.classLoader)
        runEcj(ecjLoader, sources, cp, classesDir)

        val dexOut = File(cacheDir, "dex").apply { deleteRecursively(); mkdirs() }
        val dexerLoader = DexClassLoader(dexerDex.absolutePath, toolsDir.absolutePath, null, javaClass.classLoader)
        runD8(dexerLoader, classesDir, cp, dexOut)

        val produced = File(dexOut, "classes.dex")
        if (!produced.exists()) {
            Log.w(TAG, "D8 没有产出 dex：" + pluginId)
            return null
        }
        outDex.parentFile?.mkdirs()
        produced.copyTo(outDex, overwrite = true)
        outDex.setReadOnly()
        val extra = dexOut.listFiles { f -> f.name.endsWith(".dex") && f.name != "classes.dex" }?.size ?: 0
        val extraNote = if (extra > 0) "，另有 " + extra + " 个副 dex 未被加载" else ""
        Log.i(TAG, "源码编译成功：" + pluginId + "（" + sources.size + " 个 .java → " + outDex.length() + "B" + extraNote + "）")
        return outDex
    }

    /** 展开异常链，方便把真正原因打出来（反射调用常被 InvocationTargetException 包住） */
    private fun describe(t: Throwable): String {
        val sb = StringBuilder()
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            if (depth > 0) sb.append(" <- ")
            sb.append(cur.javaClass.simpleName).append(": ").append(cur.message ?: "")
            cur = cur.cause
            depth++
        }
        return sb.toString().take(1500)
    }

    /** 把 assets/compiler 里的工具解到 code_cache（dex 需只读，否则 ART 拒绝加载） */
    private fun extractTools(context: Context): File {
        val dir = File(context.codeCacheDir, "bnm_compiler").apply { mkdirs() }
        val tools = listOf(ECJ_DEX, DEXER_DEX, API_JAR, ANDROID_STUB, APP_API_JAR)
        val marker = File(dir, TOOLS_VERSION_FILE)
        val version = TOOLS_VERSION.toString()
        if (runCatching { marker.readText(Charsets.UTF_8).trim() }.getOrNull() != version) {
            tools.forEach { File(dir, it).delete() }
        }
        tools.forEach { name ->
            val target = File(dir, name)
            if (!target.exists() || target.length() == 0L) {
                context.assets.open(ASSET_DIR + "/" + name).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (name.endsWith(".dex")) target.setReadOnly()
        }
        marker.writeText(version, Charsets.UTF_8)
        return dir
    }

    /** 反射调用 ECJ：org.eclipse.jdt.internal.compiler.batch.Main#compile(String[]) */
    private fun runEcj(loader: ClassLoader, sources: List<File>, cp: List<String>, outDir: File) {
        val mainCls = Class.forName("org.eclipse.jdt.internal.compiler.batch.Main", true, loader)
        val errBuf = StringWriter()
        val main = mainCls.getConstructor(
            PrintWriter::class.java, PrintWriter::class.java, Boolean::class.javaPrimitiveType
        ).newInstance(PrintWriter(errBuf), PrintWriter(errBuf), false)
        val args = ArrayList<String>()
        // 用 Java 8 合规级别：只有 8 及以下才允许 -bootclasspath 指定 android.jar
        // （9+ 要求 --release/ct.sym，Android 上没有 jrt，做不到）
        args += listOf("-nowarn", "-proc:none", "-encoding", "UTF-8", "-source", "8", "-target", "8")
        // Android 上没有 jrt/bootclasspath 概念，必须显式给一份含 java.* 的 API 签名：
        // 优先用用户放在 BNM/编译依赖 里的完整 android.jar，没有就用随包的裁剪 stub
        val androidJar = cp.firstOrNull { it.endsWith("android.jar", true) }
            ?: cp.firstOrNull { it.endsWith(ANDROID_STUB, true) }
        if (androidJar != null) {
            args += "-bootclasspath"
            args += androidJar
        }
        args += "-classpath"
        args += cp.joinToString(File.pathSeparator)
        args += "-d"
        args += outDir.absolutePath
        sources.forEach { args += it.absolutePath }
        val ok = try {
            mainCls.getMethod("compile", Array<String>::class.java).invoke(main, args.toTypedArray()) as Boolean
        } catch (e: Throwable) {
            Log.w(TAG, "ECJ 抛异常：" + describe(e) + " / 输出：" + errBuf.toString().trim().take(800))
            error("ECJ 抛异常")
        }
        if (!ok) {
            Log.w(TAG, "ECJ 报错：" + errBuf.toString().trim().take(1500))
            error("ECJ 编译失败")
        }
        Log.i(TAG, "ECJ 完成：" + sources.size + " 个源文件")
    }

    /** 反射调用 D8：D8Command.Builder -> D8.run */
    private fun runD8(loader: ClassLoader, classesDir: File, cp: List<String>, outDir: File) {
        val d8Cls = Class.forName("com.android.tools.r8.D8", true, loader)
        val cmdCls = Class.forName("com.android.tools.r8.D8Command", true, loader)
        val builder = cmdCls.getMethod("builder").invoke(null)
        val builderCls = builder.javaClass

        val pathCls = java.nio.file.Path::class.java
        // Class.arrayType() 是 Java 12 / Android 13 (API 33) 才有的 API；
        // 本机 Android 11 (API 30) 上会直接 NoSuchMethodError，必须用反射造数组类。
        val pathArrCls0 = java.lang.reflect.Array.newInstance(pathCls, 0).javaClass
        // classpath 的接口名各版本不同：addClasspathFiles(varargs/Collection) / addClasspathEntry(Path)
        val cpVarargs = runCatching { builderCls.getMethod("addClasspathFiles", pathArrCls0) }.getOrNull()
        val cpCollection = runCatching { builderCls.getMethod("addClasspathFiles", Collection::class.java) }.getOrNull()
        val cpEntry = runCatching { builderCls.getMethod("addClasspathEntry", pathCls) }.getOrNull()
        val setMinApi = runCatching { builderCls.getMethod("setMinApiLevel", Int::class.javaPrimitiveType) }.getOrNull()
        val outputModeCls = Class.forName("com.android.tools.r8.OutputMode", true, loader)
        val setOutput = builderCls.getMethod("setOutput", java.nio.file.Path::class.java, outputModeCls)
        // OutputMode 常量名各版本不同（新版 Dex / 旧版 DexIndexed）
        var outputMode: Any? = null
        for (name in listOf("DexIndexed", "Dex", "DexFilePerClassFile")) {
            outputMode = runCatching { outputModeCls.getField(name).get(null) }.getOrNull()
            if (outputMode != null) break
        }

        val programFiles = classesDir.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }
            .map { java.nio.file.Paths.get(it.absolutePath) }.toList()
        if (programFiles.isEmpty()) error("没有生成 class 文件")
        // D8 各版本的 addProgram* 重载不同（Iterable / varargs Path[] / 单个文件），逐个试
        val pathArrayCls = java.lang.reflect.Array.newInstance(java.nio.file.Path::class.java, 0).javaClass
        val iterableAdd = runCatching { builderCls.getMethod("addProgramFiles", Iterable::class.java) }.getOrNull()
        val varargsAdd = runCatching { builderCls.getMethod("addProgramFiles", pathArrayCls) }.getOrNull()
        val singleAdd = runCatching { builderCls.getMethod("addProgramFile", java.nio.file.Path::class.java) }.getOrNull()
        when {
            iterableAdd != null -> iterableAdd.invoke(builder, programFiles)
            varargsAdd != null -> {
                val arr = java.lang.reflect.Array.newInstance(java.nio.file.Path::class.java, programFiles.size)
                programFiles.forEachIndexed { i, p -> java.lang.reflect.Array.set(arr, i, p) }
                varargsAdd.invoke(builder, arr)
            }
            singleAdd != null -> programFiles.forEach { singleAdd.invoke(builder, it) }
            else -> error("这个 D8 版本没有可用的 addProgramFiles 接口")
        }
        val cpPaths = cp.map { java.nio.file.Paths.get(it) }
        when {
            cpVarargs != null -> {
                val arr = java.lang.reflect.Array.newInstance(pathCls, cpPaths.size)
                cpPaths.forEachIndexed { i, p -> java.lang.reflect.Array.set(arr, i, p) }
                cpVarargs.invoke(builder, arr)
            }
            cpCollection != null -> cpCollection.invoke(builder, cpPaths)
            cpEntry != null -> cpPaths.forEach { cpEntry.invoke(builder, it) }
            else -> Log.w(TAG, "该 D8 版本无法设置 classpath，跳过")
        }
        if (setMinApi != null) setMinApi.invoke(builder, 24) else Log.w(TAG, "该 D8 版本没有 setMinApiLevel，按默认值编译")
        setOutput.invoke(builder, java.nio.file.Paths.get(outDir.absolutePath), outputMode)
        val command = builderCls.getMethod("build").invoke(builder)
        d8Cls.getMethod("run", cmdCls).invoke(null, command)
        Log.i(TAG, "D8 完成：" + programFiles.size + " 个 class")
    }
}
