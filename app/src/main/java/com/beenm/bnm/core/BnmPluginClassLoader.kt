package com.beenm.bnm.core

import android.content.Context
import android.util.Log
import com.beenm.bnm.core.kernel.BnmHotReloadPolicy
import dalvik.system.DexClassLoader
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * 插件 dex 的类加载器：**对插件自己的包做 child-first**，其余一律 parent-first。
 *
 * 为什么必须 child-first：内置插件类（com.beenm.bnm.plugins.*）也在 APK 的 dex 里，
 * 标准 DexClassLoader 是 parent-first，会先把 APK 里的那份返回，外部 dex 永远覆盖不了。
 * 为什么其余要 parent-first：契约（core.*）、UI kit、框架类必须与宿主同一份，
 * 否则同一类名出现两个 Class 对象 → ClassCastException / 类型判断失效。
 */
private class PluginDexClassLoader(
    dexPath: String,
    optimizedDirectory: String?,
    parent: ClassLoader,
    private val selfFirstPrefixes: List<String>,
    private val alwaysParentPrefixes: List<String>
) : DexClassLoader(dexPath, optimizedDirectory, null, parent) {

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        val selfFirst = selfFirstPrefixes.any { name.startsWith(it) } &&
            alwaysParentPrefixes.none { name.startsWith(it) }
        if (selfFirst) {
            synchronized(this) {
                findLoadedClass(name)?.let { if (resolve) resolveClass(it); return it }
                val own = runCatching { findClass(name) }.getOrNull()
                if (own != null) { if (resolve) resolveClass(own); return own }
            }
        }
        return super.loadClass(name, resolve)
    }
}

/**
 * BNM 的唯一类加载器 —— 整个软件由它驱动装载。
 *
 * 三类插件走**同一条加载路径**：
 *   1. 内置插件：组合表里写 `entry`（类名，如 com.beenm.bnm.plugins.home.BnmHomePlugin），
 *      从 App 自己的 ClassLoader 取；
 *   2. 外部代码插件：插件目录里放 classes.dex（或 .bnmpkg 解压后），用 DexClassLoader 取；
 *   3. 声明式插件：只有 plugin.json（+ commands/bct/themes/prompts/scripts），由加载器直接构造
 *      [BnmDeclarativePlugin]，不需要任何代码。
 *
 * 加载器还负责：
 *   - 扫描插件目录（含 .bnmpkg 自动解压）；
 *   - 缓存每个插件目录对应的 DexClassLoader；
 *   - 把加载结果（插件实例 + manifest）交给宿主。
 */
class BnmPluginClassLoader(private val host: BnmHost) {

    private val dexLoaders = LinkedHashMap<String, DexClassLoader>()

    /** 外部插件 id → 目录（目录名可以不是 id，例如"我的演示插件"） */
    private val discoveredDirs = LinkedHashMap<String, File>()

    /** 被外部实现覆盖的插件：id → 覆盖信息（供管理页展示"当前生效的是哪一份实现"） */
    private val overriddenDirs = LinkedHashMap<String, OverrideInfo>()

    /** 覆盖来源信息 */
    data class OverrideInfo(
        val dir: String,
        val fromSource: Boolean,
        val dexBytes: Long,
        val dexModifiedAt: Long
    ) {
        val label: String get() = if (fromSource) "设备端编译的源码" else "外部 dex"
    }

    /** 当前生效的外部覆盖；未覆盖的条目不在其中 */
    fun overridden(): Map<String, OverrideInfo> = LinkedHashMap(overriddenDirs)

    /** 外部插件 id → 真实目录（目录名不一定等于 id），供 HMR 把文件路径归到插件。 */
    fun pluginDirs(): Map<String, File> = LinkedHashMap(discoveredDirs)

    fun pluginDirOf(pluginId: String): File? = externalDirOf(pluginId)?.let { File(it) }

    /** 文件变更路径 → 插件 id；只认已发现的外部插件目录。 */
    fun pluginIdAt(path: String): String? = BnmHotReloadPolicy.pluginIdForPath(path, discoveredDirs)

    /**
     * 只丢掉某个插件的装载缓存：dex 快照 / 覆盖来源。
     *
     * 不能用 [clear] 代替：clear 会把 discoveredDirs 一起清掉，HMR 之后就再也无法
     * 把“改了哪个文件”映射回插件 id，下一次变更只能靠全量重载。
     */
    fun invalidate(pluginId: String) {
        val dirs = LinkedHashSet<String>()
        externalDirOf(pluginId)?.let { dirs += it }
        File(host.pluginRoot(), pluginId).absolutePath.let { dirs += it }
        dexLoaders.keys.removeAll { key -> dirs.any { dir -> key.startsWith(dir + "#") } }
        overriddenDirs.remove(pluginId)
    }

    /** 组合表条目 → 插件实例；返回 null 表示找不到/加载失败 */
    fun load(entry: BnmHost.CompositionEntry): Pair<BnmPlugin, BnmPluginManifest>? {
        val declaredEntry = entry.entry?.trim().orEmpty()
        // Official release: built-in plugin IDs are resolved only from the APK.
        // Debug builds keep the external DEX/source override workflow.
        val builtinLocked = !BnmBuildPolicy.allowBuiltinOverride && host.isBuiltinPluginId(entry.id)
        val dir = if (builtinLocked) null else externalDirOf(entry.id)
        if (dir != null && BnmBuildPolicy.requirePluginSignature) {
            val signature = BnmPluginSignature.verifyDirectory(host.appContext(), File(dir))
            if (!signature.ok) {
                host.log("正式版拒绝未签名/无效插件 " + entry.id + "：" + signature.message)
                return null
            }
        }

        // 0) 源码插件优先：BNM/插件/<id>/src 目录下的 .java 在设备端现场编译成 dex。
        //    内置插件与外部插件都走这一条，因此"改源码 -> 重载 -> 生效"对两者一致。
        val pluginDir = dir?.let { File(it) }
        val sourceDex = pluginDir?.let {
            BnmSourceCompiler.ensureCompiled(host.appContext(), entry.id, it, depsRootOf(it))
        }

        // 1) 外部目录里的「覆盖 dex」：类名与内置插件相同 → 外部实现优先（内置插件也能热更新）
        //    约定：BNM/插件/<插件id>/classes.dex（或 src 源码）里放同名入口类（实现 BnmPlugin 契约）即可覆盖。
        if (declaredEntry.isNotBlank() && dir != null) {
            val fromSource = sourceDex
            val overrideDex = fromSource ?: File(dir, OVERRIDE_DEX).takeIf { it.exists() }
            if (overrideDex != null) {
                if (BnmCorePrefs.allowCodePlugins(host.appContext())) {
                    val loader = dexLoaderFor(dir, overrideDex)
                    val clazz = loader?.let { runCatching { it.loadClass(declaredEntry) }.getOrNull() }
                    if (clazz != null && clazz.classLoader === loader) {
                        newInstance(clazz)?.let { plugin ->
                            val info = OverrideInfo(dir, fromSource != null, overrideDex.length(), overrideDex.lastModified())
                            overriddenDirs[entry.id] = info
                            val how = info.label
                            host.log(
                                "插件实现已被替换（" + how + "）：" + entry.id + " ← " + dir +
                                    "（" + overrideDex.length() + "B/" + overrideDex.lastModified() + "）"
                            )
                            return plugin to plugin.manifest
                        }
                    }
                    if (clazz != null) {
                        host.log(
                            "覆盖 dex 里的 " + declaredEntry + " 被上层加载器抢先解析，覆盖无效" +
                                "（该 dex 里只应放这个插件自己的类）：" + entry.id
                        )
                    } else {
                        host.log("覆盖 dex 装载失败，回退内置实现：" + entry.id)
                    }
                } else {
                    host.log("发现覆盖 dex 但未开启「允许代码插件」，本条目按内置实现装载：" + entry.id)
                }
            }
        }

        // 2) 组合表里给了类名 → 按类名找内置实现（外部 dex 已在第 1 步处理，这里不再回看目录）
        if (declaredEntry.isNotBlank()) {
            instantiate(declaredEntry, searchDirs = emptyList())?.let { plugin ->
                return plugin to plugin.manifest
            }
        }

        // 3) 插件目录里有 plugin.json → 声明式 / 外部 DEX 插件
        if (dir != null && File(dir, BnmExternalPlugins.PLUGIN_JSON).exists()) {
            val json = runCatching {
                JSONObject(File(dir, BnmExternalPlugins.PLUGIN_JSON).readText(Charsets.UTF_8))
            }.getOrNull()
            if (json != null) {
                val manifest = BnmManifestParser.parse(
                    json = json,
                    source = BnmPluginSource.EXTERNAL,
                    defaultKind = BnmPluginKind.DECLARATIVE,
                    dir = File(dir)
                )
                // 外部插件同样支持"放 src 源码，设备端编译"：源码产物优先于 classes.dex
                val dex = sourceDex ?: File(dir, OVERRIDE_DEX).takeIf { it.exists() }
                if (dex != null && BnmCorePrefs.allowCodePlugins(host.appContext())) {
                    val entryClass = manifest.entry.orEmpty()
                    val how = if (sourceDex != null) "设备端编译的源码" else "dex"
                    instantiateFromDex(dir, dex, entryClass)?.let { plugin ->
                        host.log("外部代码插件已装载（" + how + "）：" + manifest.id)
                        return plugin to plugin.manifest
                    }
                    host.log("代码插件装载失败，按声明式处理：" + manifest.id)
                } else if (dex != null) {
                    host.log("外部插件含代码（" + OVERRIDE_DEX + " 或 src）但未开启「允许代码插件」，按声明式装载：" + manifest.id)
                }
                val declarative = BnmDeclarativePlugin(manifest, File(dir))
                return declarative to manifest
            }
        }

        // 3) 兜底：按 id 当作内置类名（bnm.home → com.beenm.bnm.plugins.home.BnmHomePlugin）试一次
        builtinClassNameFor(entry.id)?.let { guess ->
            instantiate(guess, searchDirs = emptyList())?.let { plugin -> return plugin to plugin.manifest }
        }
        return null
    }

    /** 扫描外部插件目录，构造插件实例（供宿主做"未在组合表里的插件"发现） */
    fun discoverExternal(): List<BnmPlugin> {
        val root = host.ensurePluginRoot()
        BnmExternalPlugins.ensureReadme(root)
        BnmExternalPlugins.unpackPackages(root)
        val result = ArrayList<BnmPlugin>()
        val foundDirs = LinkedHashMap<String, File>()
        root.listFiles()?.sortedBy { it.name }?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val manifestFile = File(dir, BnmExternalPlugins.PLUGIN_JSON)
            if (!manifestFile.exists()) return@forEach
            val json = runCatching { JSONObject(manifestFile.readText(Charsets.UTF_8)) }.getOrNull() ?: run {
                host.log("外部插件 plugin.json 解析失败：" + dir.name)
                return@forEach
            }
            val manifest = BnmManifestParser.parse(json, BnmPluginSource.EXTERNAL, BnmPluginKind.DECLARATIVE, dir)
            if (manifest.id.isBlank()) return@forEach
            if (!BnmBuildPolicy.allowBuiltinOverride && host.isBuiltinPluginId(manifest.id)) {
                host.log("正式版跳过外部覆盖内置插件：" + manifest.id + " ← " + dir.name)
                return@forEach
            }
            if (BnmBuildPolicy.requirePluginSignature) {
                val signature = BnmPluginSignature.verifyDirectory(host.appContext(), dir)
                if (!signature.ok) {
                    host.log("正式版拒绝未签名/无效插件 " + manifest.id + "：" + signature.message)
                    return@forEach
                }
            }
            foundDirs[manifest.id] = dir
            val dex = File(dir, "classes.dex")
            val plugin = if (dex.exists() && BnmCorePrefs.allowCodePlugins(host.appContext())) {
                val entryClass = manifest.entry.orEmpty()
                instantiateFromDex(dir.absolutePath, dex, entryClass) ?: BnmDeclarativePlugin(manifest, dir)
            } else {
                BnmDeclarativePlugin(manifest, dir)
            }
            result += plugin
        }
        // 每次发现都整体刷新：插件被删除 / 改了 id 时，旧目录不能继续留在映射里，
        // 否则 HMR 会把新目录的变更归到旧插件上。
        discoveredDirs.clear()
        discoveredDirs.putAll(foundDirs)
        if (result.isNotEmpty()) host.log("发现外部插件 " + result.size + " 个")
        return result
    }

    /** 按类名实例化：先在给定目录的 DexClassLoader 里找，再从 App 自己的 ClassLoader 找 */
    private fun instantiate(className: String, searchDirs: List<String>): BnmPlugin? {
        for (dir in searchDirs) {
            val loader = dexLoaderFor(dir) ?: continue
            runCatching { newInstance(loader.loadClass(className)) }.getOrNull()?.let { return it }
        }
        return runCatching { newInstance(Class.forName(className, true, javaClass.classLoader)) }.getOrNull()
    }

    private fun instantiateFromDex(dir: String, dexFile: File, className: String): BnmPlugin? {
        if (className.isBlank()) return null
        val loader = dexLoaderFor(dir, dexFile) ?: return null
        return runCatching { newInstance(loader.loadClass(className)) }.getOrElse { error ->
            host.log("DEX 插件装载失败 " + className + "：" + (error.message ?: error.javaClass.simpleName))
            null
        }
    }

    private fun newInstance(clazz: Class<*>): BnmPlugin? {
        // Kotlin object 用 INSTANCE 单例；普通类走无参构造
        val instance = runCatching { clazz.getField("INSTANCE").get(null) }.getOrNull()
            ?: clazz.getDeclaredConstructor().newInstance()
        return instance as? BnmPlugin
    }

    private fun dexLoaderFor(dir: String, dexFile: File? = null): DexClassLoader? {
        val dex = dexFile ?: File(dir, OVERRIDE_DEX)
        if (!dex.exists()) return null
        // 关键：按「内容签名」把 dex 复制成快照再加载。
        // 用户原地覆盖 classes.dex 时，Android 不会重新读同一路径的已映射文件；
        // 换路径快照后新内容一定生效，旧快照留着（体积很小，进程内可继续持有旧类）。
        val sig = dex.length().toString() + "-" + dex.lastModified().toString()
        val key = dir + "#" + sig
        dexLoaders[key]?.let { return it }
        val optimized = File(host.appContext().codeCacheDir, "bnm_plugins").apply { mkdirs() }
        val snapshot = File(optimized, File(dir).name.replace(Regex("[^A-Za-z0-9_.-]"), "_") + "-" + sig + ".dex")
        if (!snapshot.exists()) {
            runCatching { dex.copyTo(snapshot, overwrite = true) }.onFailure {
                Log.w(BnmHost.TAG, "复制插件 dex 失败：" + it.message)
                return null
            }
        }
        // ART 拒绝打开"可写"的 dex（Writable dex file ... is not allowed），
        // 快照必须只读；内容变了会换新签名文件名，因此不影响后续热更。
        snapshot.setReadOnly()
        return runCatching {
            PluginDexClassLoader(
                snapshot.absolutePath,
                optimized.absolutePath,
                BnmPluginClassLoader::class.java.classLoader,
                selfFirstPrefixes = SELF_FIRST_PREFIXES,
                alwaysParentPrefixes = ALWAYS_PARENT_PREFIXES
            )
        }.onFailure { Log.w(BnmHost.TAG, "创建插件类加载器失败：" + it.message) }
            .getOrNull()
            ?.also { dexLoaders[key] = it }
    }

    /** 编译期依赖目录：BNM/编译依赖（放 android.jar / 其它 jar） */
    private fun depsRootOf(pluginDir: File): File =
        File(host.pluginRoot().parentFile ?: host.pluginRoot(), "编译依赖")

    private fun externalDirOf(pluginId: String): String? {
        discoveredDirs[pluginId]?.let { return it.absolutePath }
        val dir = File(host.pluginRoot(), pluginId)
        return if (dir.exists()) dir.absolutePath else null
    }

    /** bnm.home → com.beenm.bnm.plugins.home.BnmHomePlugin 这种兜底猜测 */
    private fun builtinClassNameFor(pluginId: String): String? {
        if (!pluginId.startsWith("bnm.")) return null
        val tail = pluginId.removePrefix("bnm.").split('.', '-', '_')
            .filter { it.isNotBlank() }
            .joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        return "com.beenm.bnm.plugins." + tail.lowercase() + ".Bnm" + tail + "Plugin"
    }

    fun clear() {
        dexLoaders.clear()
        overriddenDirs.clear()
        discoveredDirs.clear()
    }

    companion object {
        /** 外部目录里的插件 dex 文件名；与内置插件同名入口类即形成"覆盖" */
        const val OVERRIDE_DEX = "classes.dex"

        /** 这些包在插件 dex 里优先用 dex 自己的那份（因此可以覆盖内置插件实现） */
        private val SELF_FIRST_PREFIXES = listOf("com.beenm.bnm.plugins.")

        /** 这些包永远走上层加载器：契约/宿主自有运行时/框架，保证类型同一 */
        private val ALWAYS_PARENT_PREFIXES = listOf(
            "com.beenm.bnm.core.",
            "com.beenm.bnm.ui.",
            "com.beenm.bnm.plugins.overlayruntime.",
            "java.", "javax.", "android.", "androidx.", "kotlin.", "kotlinx.",
            "dalvik.", "org.json.", "org.xml.", "org.w3c."
        )
    }
}
