package com.beenm.bnm.core

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * 外部插件的"目录约定"与"声明式插件"实现。
 *
 * 真正的装载流程在唯一的类加载器 [BnmPluginClassLoader] 里；这里只保留：
 *   - 目录约定常量与说明文件/压缩包处理；
 *   - 声明式插件（纯 JSON）实现；
 *   - plugin.json / manifest 解析（中英文键都收）。
 */
object BnmExternalPlugins {
    const val PLUGIN_JSON = "plugin.json"
    const val PACKAGE_EXT = ".bnmpkg"

    private const val README_VERSION = 2
    private const val MAX_PACKAGE_ENTRIES = 4096
    private const val MAX_PACKAGE_FILE_BYTES = 64L * 1024L * 1024L
    private const val MAX_PACKAGE_TOTAL_BYTES = 128L * 1024L * 1024L

    /** 把 <id>.bnmpkg 解压成同名目录（已存在则跳过） */
    fun unpackPackages(root: File) {
        root.listFiles()?.filter { it.isFile && it.name.endsWith(PACKAGE_EXT, ignoreCase = true) }?.forEach { pkg ->
            val targetName = pkg.name.substringBeforeLast('.')
            val target = File(root, targetName)
            if (target.exists()) return@forEach
            runCatching {
                val rootCanonical = root.canonicalFile
                val targetCanonical = target.canonicalFile
                if (targetCanonical.parentFile != rootCanonical) error("非法插件包目录名")
                ZipFile(pkg).use { zip ->
                    var entryCount = 0
                    var totalBytes = 0L
                    val seenPaths = HashSet<String>()
                    target.mkdirs()
                    zip.entries().asSequence().forEach { entry ->
                        entryCount += 1
                        if (entryCount > MAX_PACKAGE_ENTRIES) error("插件包条目过多")
                        val rawName = entry.name.replace('\\', '/').let {
                            if (entry.isDirectory) it.trimEnd('/') else it
                        }
                        if (
                            rawName.isEmpty() ||
                            rawName.startsWith("/") ||
                            rawName.contains(':') ||
                            rawName.split('/').any { it.isEmpty() || it == "." || it == ".." }
                        ) {
                            error("压缩包里有非法路径：" + rawName)
                        }
                        val outFile = File(target, rawName).canonicalFile
                        if (outFile != targetCanonical && !outFile.path.startsWith(targetCanonical.path + File.separator)) {
                            error("压缩包路径越界：" + rawName)
                        }
                        if (!seenPaths.add(outFile.path)) error("压缩包包含重复条目：" + rawName)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                            return@forEach
                        }
                        val parentCanonical = outFile.parentFile?.canonicalFile
                        if (parentCanonical != targetCanonical &&
                            (parentCanonical == null || !parentCanonical.path.startsWith(targetCanonical.path + File.separator))
                        ) {
                            error("压缩包父目录越界：" + rawName)
                        }
                        outFile.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input ->
                            outFile.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var fileBytes = 0L
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    fileBytes += read
                                    totalBytes += read
                                    if (fileBytes > MAX_PACKAGE_FILE_BYTES || totalBytes > MAX_PACKAGE_TOTAL_BYTES) {
                                        error("插件包解压超过大小限制")
                                    }
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                }
                Log.i(BnmHost.TAG, "插件包已解压: " + pkg.name + " -> " + targetName)
            }.onFailure {
                runCatching { target.deleteRecursively() }
                Log.w(BnmHost.TAG, "插件包解压失败 " + pkg.name + ": " + it.message)
            }
        }
    }

    /** 自动生成中文说明，方便小白照抄 */
    fun ensureReadme(root: File) {
        val readme = File(root, "说明.txt")
        val header = "#BNM_PLUGIN_README_VERSION=" + README_VERSION
        if (readme.exists()) {
            val text = runCatching { readme.readText(Charsets.UTF_8) }.getOrDefault("")
            if (text.contains(header)) return
        }
        val content = buildString {
            appendLine(header)
            appendLine("BNM 插件目录说明")
            appendLine()
            appendLine("1. 每个插件一个文件夹：")
            appendLine("   BNM/插件/我的插件/plugin.json")
            appendLine()
            appendLine("2. plugin.json 最小例子（复制下面这段改成你自己的）：")
            appendLine("   {")
            appendLine("     \"id\": \"user.myplugin\",")
            appendLine("     \"name\": \"我的插件\",")
            appendLine("     \"version\": \"1.0.0\",")
            appendLine("     \"apiVersion\": 1,")
            appendLine("     \"贡献\": {")
            appendLine("       \"首页入口\": { \"标题\": \"我的入口\", \"分组\": \"我的插件\" },")
            appendLine("       \"命令库\": [\"commands/*.json\"]")
            appendLine("     }")
            appendLine("   }")
            appendLine()
            appendLine("3. 可选目录：")
            appendLine("   commands/  命令库增量（结构同 BNM/命令库/命令.json）")
            appendLine("   themes/    主题（.json）")
            appendLine("   prompts/   AI 提示词（.md）")
            appendLine("   scripts/   可直接运行的 JS 代码（.js）")
            appendLine("   classes.dex 代码插件（需要在设置→插件→高级里允许）")
            appendLine()
            appendLine("4. plugins.json 是组合文件：控制每个插件是否启用、顺序、配置。")
            appendLine("   在 App 的 设置 → 插件 里改，会自动写回这里。")
            appendLine()
            appendLine("5. 编辑完回到 App 的 设置 → 插件 点“重新加载”，或重启 App。")
            appendLine()
            appendLine("详细教程：docs/plugin-authoring-tutorial.md")
        }
        runCatching { readme.writeText(content, Charsets.UTF_8) }
            .onFailure { Log.w(BnmHost.TAG, "写入插件说明失败: " + it.message) }
    }
}

/** 声明式插件：全部贡献都来自目录里的文件，不需要写代码 */
class BnmDeclarativePlugin(
    override val manifest: BnmPluginManifest,
    private val dir: File
) : BnmPlugin {

    private val scriptEngines = mutableListOf<com.beenm.bnm.core.script.BnmScriptEngine>()

    override fun stop() {
        scriptEngines.forEach { runCatching { it.dispose() } }
        scriptEngines.clear()
    }

    override fun install(ctx: BnmPluginContext) {
        val contributes = BnmManifestParser.contributes(manifest.config)

        // 声明式页面（不写代码也能加界面 + 加逻辑）
        val pages = BnmDeclarativeUiParser.parsePages(manifest.config)
        if (pages.isNotEmpty()) BnmDeclarativePages.register(ctx, pages)

        // 文字样式覆盖（key = 屏幕上的原话）：不改 APK 就能给任意界面文字上色 / 加粗
        val styleRules = LinkedHashMap<String, BnmTextStyle>()
        styleRules.putAll(BnmManifestParser.textStyles(contributes))
        runCatching {
            val styleFile = File(dir, BnmTextStyles.FILE_NAME)
            if (styleFile.isFile) {
                styleRules.putAll(BnmTextStyles.parseRules(JSONObject(styleFile.readText(Charsets.UTF_8))))
            }
        }
        if (styleRules.isNotEmpty()) {
            BnmTextStyles.provide(ctx.pluginId, styleRules)
            ctx.onDispose("text-styles") { BnmTextStyles.revoke(ctx.pluginId) }
            ctx.log("文字样式覆盖 " + styleRules.size + " 条")
        }

        // 首页入口
        BnmManifestParser.homeTiles(contributes).forEachIndexed { index, tile ->
            ctx.reg.homeTiles.add(
                ctx.pluginId,
                BnmHomeTile(
                    id = ctx.pluginId + ".tile." + index,
                    title = tile.first,
                    subtitle = tile.third,
                    group = tile.second,
                    order = 500 + index,
                    routeId = null
                )
            )
        }

        // 命令库增量
        fileList(contributes, "命令库", "commands", "commandSources").forEach { pattern ->
            resolveAll(pattern).forEachIndexed { index, file ->
                ctx.reg.commandSources.add(
                    ctx.pluginId,
                    BnmCommandSource(
                        id = ctx.pluginId + ".commands." + file.nameWithoutExtension,
                        title = manifest.name + " 命令库",
                        order = 500 + index,
                        load = { runCatching { file.readText(Charsets.UTF_8) }.getOrNull() }
                    ),
                    order = 500 + index
                )
            }
        }

        // 主题
        fileList(contributes, "主题", "themes").forEach { pattern ->
            resolveAll(pattern).forEachIndexed { index, file ->
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEachIndexed
                val id = ctx.pluginId + ".theme." + file.nameWithoutExtension
                ctx.reg.themes.add(
                    ctx.pluginId,
                    BnmThemeContribution(
                        id = id,
                        title = BnmManifestParser.themeTitle(text) ?: file.nameWithoutExtension,
                        json = text,
                        order = 500 + index
                    ),
                    order = 500 + index
                )
            }
        }

        // AI 提示词
        fileList(contributes, "AI提示词", "prompts").forEach { pattern ->
            resolveAll(pattern).forEachIndexed { index, file ->
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEachIndexed
                ctx.reg.aiPromptPacks.add(
                    ctx.pluginId,
                    BnmAiPromptPackContribution(
                        id = ctx.pluginId + ".prompt." + file.nameWithoutExtension,
                        title = manifest.name + " / " + file.nameWithoutExtension,
                        text = text,
                        order = 500 + index
                    ),
                    order = 500 + index
                )
            }
        }

        // 外部启动入口（声明式）：adb / 别的 App 用 intent extra 拉起 App 时触发
        BnmManifestParser.intentEntries(contributes).forEachIndexed { index, spec ->
            ctx.reg.intentEntries.add(
                ctx.pluginId,
                BnmDeclarativeIntentEntry(
                    id = ctx.pluginId + ".intent." + index,
                    spec = spec,
                    envProvider = { scriptActionEnv(ctx.pluginId) },
                    log = { message -> ctx.log(message) }
                ),
                order = 500 + index
            )
        }

        // 脚本：直接写可执行代码（scripts 目录里的 .js）
        val scriptPatterns = fileList(manifest.config, "脚本", "scripts", "script")
        if (scriptPatterns.isNotEmpty()) {
            val engine = com.beenm.bnm.core.script.BnmScriptEngine(
                pluginId = ctx.pluginId,
                logSink = { message -> ctx.log(message) },
                actionEnvProvider = { scriptActionEnv(ctx.pluginId) }
            )
            scriptEngines += engine
            scriptPatterns.forEach { pattern ->
                resolveAll(pattern).forEach { file ->
                    val code = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                    if (code.isNullOrBlank()) return@forEach
                    val error = engine.eval(file.name, code)
                    if (error == null) ctx.log("脚本已加载：" + file.name) else ctx.log(error)
                }
            }
            engine.registeredHandlerNames().forEach { name ->
                ctx.reg.actionHandlers.add(
                    ctx.pluginId,
                    BnmActionHandlerContribution(name, "脚本动作 " + name) { args -> engine.callAction(name, args) ?: "" }
                )
                ctx.reg.actionHandlers.add(
                    ctx.pluginId,
                    BnmActionHandlerContribution(ctx.pluginId + ":" + name, "脚本动作 " + name) { args ->
                        engine.callAction(name, args) ?: ""
                    }
                )
            }
            val scriptPages = engine.definedPages.toList()
            if (scriptPages.isNotEmpty()) BnmDeclarativePages.register(ctx, scriptPages)
            listOf(
                BnmHost.EVENT_MUSIC_RECORDS_CHANGED,
                BnmHost.EVENT_THEME_CHANGED,
                BnmHost.EVENT_PLUGINS_RELOADED
            ).forEach { event ->
                ctx.listener(event) { payload -> engine.dispatchEvent(event, payload) }
            }
        }

        ctx.log("声明式插件已装载：" + manifest.name + "（贡献见管理页）")
    }

    /** 脚本用的动作环境：宿主注册了工厂才能用（拿不到就只记日志） */
    private fun scriptActionEnv(pluginId: String): BnmActionEnvironment? {
        val host = BnmHost.instanceOrNull() ?: return null
        val factory = host.services.get(BnmActionEnvironmentFactory::class) ?: return null
        return runCatching { factory.forNamespace(BnmPrefs.pluginNamespace(pluginId)) }.getOrNull()
    }

    private fun fileList(obj: JSONObject, vararg keys: String): List<String> {
        keys.forEach { key ->
            val array = obj.optJSONArray(key) ?: return@forEach
            val list = ArrayList<String>()
            for (i in 0 until array.length()) {
                val value = array.optString(i, "")
                if (value.isNotBlank()) list += value
            }
            return list
        }
        return emptyList()
    }

    private fun resolveAll(pattern: String): List<File> {
        if (!pattern.contains('*')) {
            val file = File(dir, pattern)
            return if (file.exists()) listOf(file) else emptyList()
        }
        val parent = File(dir, pattern.substringBeforeLast('/'))
        val namePattern = pattern.substringAfterLast('/')
        val regex = Regex("^" + namePattern.split("*").joinToString(".*") { Regex.escape(it) } + "$")
        return parent.listFiles()?.filter { it.isFile && regex.matches(it.name) }?.sortedBy { it.name }.orEmpty()
    }
}

/** plugin.json / manifest 解析（中英文键都收） */
object BnmManifestParser {

    fun parse(
        json: JSONObject,
        source: BnmPluginSource,
        defaultKind: BnmPluginKind,
        dir: File?
    ): BnmPluginManifest {
        val id = BnmHost.Composition.firstString(json, "id", "标识", "插件id", "插件")
        val name = BnmHost.Composition.firstString(json, "name", "名称", "标题").ifBlank { id }
        val kindRaw = BnmHost.Composition.firstString(json, "kind", "类型").lowercase()
        val kind = when {
            kindRaw.contains("code") || kindRaw.contains("代码") -> BnmPluginKind.CODE
            kindRaw.contains("declarative") || kindRaw.contains("声明") -> BnmPluginKind.DECLARATIVE
            else -> defaultKind
        }
        return BnmPluginManifest(
            id = id,
            name = name,
            version = BnmHost.Composition.firstString(json, "version", "版本").ifBlank { "1.0.0" },
            apiVersion = BnmHost.Composition.firstInt(json, BNM_PLUGIN_API_VERSION, "apiVersion", "接口版本", "api版本"),
            kind = kind,
            description = BnmHost.Composition.firstString(json, "description", "描述", "说明"),
            author = BnmHost.Composition.firstString(json, "author", "作者"),
            entry = BnmHost.Composition.firstString(json, "entry", "入口").ifBlank { null },
            dependsOn = stringList(json, "依赖", "dependsOn", "dependencies"),
            requires = stringList(json, "需要", "requires", "能力"),
            settings = settings(json),
            source = source,
            directory = dir?.absolutePath,
            config = json,
            bundlePatch = bundlePatchOf(json)
        )
    }

    /**
     * 读 `dsh.bundle.patch` 的等价声明（对标 dsh bundle 包的 `package.json` 字段）：
     * `bnm.bundle.patch` / `dsh.bundle.patch` / `bundle.patch` / `bundlePatch` / `组合补丁`。
     */
    fun bundlePatchOf(json: JSONObject): String? {
        listOf("bnm", "dsh").forEach { wrapper ->
            json.optJSONObject(wrapper)?.optJSONObject("bundle")?.let { bundle ->
                val value = BnmHost.Composition.firstString(bundle, "patch", "补丁")
                if (value.isNotBlank()) return value
            }
        }
        json.optJSONObject("bundle")?.let { bundle ->
            val value = BnmHost.Composition.firstString(bundle, "patch", "补丁")
            if (value.isNotBlank()) return value
        }
        return BnmHost.Composition.firstString(json, "bundlePatch", "组合补丁").takeIf { it.isNotBlank() }
    }

    fun contributes(json: JSONObject): JSONObject =
        BnmHost.Composition.firstObject(json, "贡献", "contributes") ?: JSONObject()

    /** 「启动入口」：单个对象或数组都收（中英键都认） */
    fun intentEntries(contributes: JSONObject): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        BnmHost.Composition.firstObject(contributes, "启动入口", "intentEntries", "intentEntry")?.let { out += it }
        BnmHost.Composition.firstArray(contributes, "启动入口", "intentEntries", "intentEntry")?.let { array ->
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { out += it }
            }
        }
        return out
    }

    /**
     * 「文字样式」：不改 APK 给界面上的字上色 / 加粗。
     * key = 屏幕上的原话，值可以是颜色字符串，也可以是 `{ "颜色": "#E53935", "加粗": true }`。
     */
    fun textStyles(contributes: JSONObject): Map<String, BnmTextStyle> {
        val obj = BnmHost.Composition.firstObject(contributes, "文字样式", "textStyles", "文字颜色")
            ?: return emptyMap()
        return BnmTextStyles.parseRules(obj)
    }

    fun homeTiles(contributes: JSONObject): List<Triple<String, String, String>> {
        val result = ArrayList<Triple<String, String, String>>()
        val single = BnmHost.Composition.firstObject(contributes, "首页入口", "homeTile", "homeTiles")
        if (single != null) {
            result += Triple(
                BnmHost.Composition.firstString(single, "标题", "title", "名称"),
                BnmHost.Composition.firstString(single, "分组", "group").ifBlank { "我的插件" },
                BnmHost.Composition.firstString(single, "说明", "subtitle", "副标题")
            )
        }
        val array = BnmHost.Composition.firstArray(contributes, "首页入口", "homeTile", "homeTiles")
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                result += Triple(
                    BnmHost.Composition.firstString(item, "标题", "title", "名称"),
                    BnmHost.Composition.firstString(item, "分组", "group").ifBlank { "我的插件" },
                    BnmHost.Composition.firstString(item, "说明", "subtitle", "副标题")
                )
            }
        }
        return result.filter { it.first.isNotBlank() }
    }

    fun themeTitle(jsonText: String): String? = runCatching {
        val json = JSONObject(jsonText)
        BnmHost.Composition.firstString(json, "title", "名称", "标题").ifBlank { null }
    }.getOrNull()

    private fun settings(json: JSONObject): List<BnmSettingSpec> {
        val array = BnmHost.Composition.firstArray(json, "设置", "settings") ?: return emptyList()
        val list = ArrayList<BnmSettingSpec>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val key = BnmHost.Composition.firstString(item, "键", "key", "id")
            if (key.isBlank()) continue
            list += BnmSettingSpec(
                key = key,
                title = BnmHost.Composition.firstString(item, "标题", "title", "名称").ifBlank { key },
                type = BnmSettingType.from(BnmHost.Composition.firstString(item, "类型", "type")),
                defaultValue = BnmHost.Composition.firstString(item, "默认", "default", "默认值"),
                description = BnmHost.Composition.firstString(item, "说明", "description"),
                options = stringList(item, "选项", "options"),
                order = BnmHost.Composition.firstInt(item, i, "顺序", "order")
            )
        }
        return list.sortedBy { it.order }
    }

    private fun stringList(json: JSONObject, vararg keys: String): List<String> {
        keys.forEach { key ->
            val array = json.optJSONArray(key)
            if (array != null) {
                val list = ArrayList<String>()
                for (i in 0 until array.length()) {
                    val value = array.optString(i, "")
                    if (value.isNotBlank()) list += value
                }
                return list
            }
            val single = json.optString(key, "")
            if (single.isNotBlank()) return listOf(single)
        }
        return emptyList()
    }
}

/**
 * 声明式「启动入口」：不写代码就能让插件认领一个 adb / 外部拉起的 extra。
 *
 * plugin.json 里这样写（中英键等价）：
 * ```json
 * "贡献": {
 *   "启动入口": {
 *     "参数": "extra_open_music",
 *     "打开页面": "music",
 *     "提示": "已从命令行打开音符区",
 *     "动作": [ { "复制文本": "hello" } ]
 *   }
 * }
 * ```
 * - `参数`（extra）：要认领的 intent extra 名字，必填；
 * - `值`（value）：可选，写了就要求 extra 的值完全相等；
 * - `提示` / `打开页面` / `动作`：命中了就按顺序执行，动作语法与声明式页面完全一致。
 */
class BnmDeclarativeIntentEntry(
    override val id: String,
    private val spec: JSONObject,
    private val envProvider: () -> BnmActionEnvironment?,
    private val log: (String) -> Unit
) : BnmIntentEntry {

    private val extraKey = BnmHost.Composition.firstString(spec, "参数", "extra")
    private val expected = BnmHost.Composition.firstString(spec, "值", "value")
    private val route = BnmHost.Composition.firstString(spec, "打开页面", "route", "页面")
    private val toastText = BnmHost.Composition.firstString(spec, "提示", "toast")
    private val actions: List<BnmAction> = BnmDeclarativeUiParser.parseActions(
        BnmHost.Composition.firstArray(spec, "动作", "actions")
    )

    override fun handle(context: Context, intent: Intent, prefs: SharedPreferences): Boolean {
        if (extraKey.isBlank()) return false
        if (!matches(intent)) return false
        val chain = ArrayList<BnmAction>()
        chain += actions
        if (toastText.isNotBlank()) chain += BnmAction.Toast(toastText)
        if (route.isNotBlank()) chain += BnmAction.Navigate(route)
        if (chain.isEmpty()) {
            log("启动入口已命中：" + extraKey + "（没有配置动作）")
            return true
        }
        val env = envProvider()
        if (env == null) {
            log("启动入口已命中，但动作环境还没准备好：" + extraKey)
            return true
        }
        BnmActionRunner(env).run(chain)
        return true
    }

    private fun matches(intent: Intent): Boolean {
        val raw = intent.getStringExtra(extraKey)
        if (raw != null) return expected.isEmpty() || raw == expected
        return expected.isEmpty() && intent.getBooleanExtra(extraKey, false)
    }
}
