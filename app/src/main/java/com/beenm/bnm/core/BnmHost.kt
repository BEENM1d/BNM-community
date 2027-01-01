package com.beenm.bnm.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
import com.beenm.bnm.core.kernel.BnmLayer
import com.beenm.bnm.core.kernel.BnmLayers
import com.beenm.bnm.core.kernel.BnmRow
import com.beenm.bnm.core.kernel.BnmBundlePath
import com.beenm.bnm.core.kernel.BnmEffectScope
import com.beenm.bnm.core.kernel.BnmProfile
import com.beenm.bnm.core.kernel.BnmProfiles
import com.beenm.bnm.core.kernel.BnmFiber
import com.beenm.bnm.core.kernel.BnmEventJournal
import com.beenm.bnm.core.kernel.BnmHotReloadPolicy
import com.beenm.bnm.core.engines.BnmEngines
import com.beenm.bnm.core.handles.BnmAppRuntime
import com.beenm.bnm.core.handles.BnmMount
import com.beenm.bnm.core.kernel.BnmEventBus
import com.beenm.bnm.core.kernel.BnmServices
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.beenm.bnm.R

/**
 * BNM 的唯一宿主类。
 *
 * 设计目标（极致插件化）：
 *   - **只有一个宿主类**：扩展点注册表、服务表、事件总线、能力探针、组合文件读写、
 *     插件生命周期、日志全部在这里，不再有第二个"内核类"；
 *   - **只有一个类加载器**：所有插件都由 [BnmPluginClassLoader] 按组合表装载
 *     （内置按类名从 APK 拿、外部按 DEX 从 BNM/插件 拿、声明式按 JSON 构造）；
 *   - **加载器驱动整个软件**：assets/plugins/composition.json 里写插件类名与顺序，
 *     boot() 一律按组合表装载，App 代码里不再有任何插件清单。
 *
 * 生命周期：boot() → 读内置组合 → 合并用户组合 → 拓扑排序 → install → start。
 * 单个插件失败只影响它自己（状态 FAILED），其余继续。
 */
class BnmHost private constructor(private val appContext: Context) {

    // ── 扩展点（插件往这里注册贡献） ────────────────────────────────────────

    inner class Registries {
        val routes = BnmRegistry<BnmRoute>("routes") { it.id }
        val homeTiles = BnmRegistry<BnmHomeTile>("home.tiles") { it.id }
        val settingsSections = BnmRegistry<BnmSettingsSection>("settings.sections") { it.id }
        val overlayPanels = BnmRegistry<BnmOverlayPanel>("overlay.panels") { it.id }
        val overlayShellRenderers = BnmRegistry<BnmOverlayShellRenderer>("overlay.shell-renderers") { it.id }
        val overlayContentFactories = BnmRegistry<BnmOverlayContentFactory>("overlay.content-factories") { it.id }
        val overlayImeControllers = BnmRegistry<BnmOverlayImeControllerFactory>("overlay.ime-controllers") { it.id }
        val overlayWindowControllers = BnmRegistry<BnmOverlayWindowControllerFactory>("overlay.window-controllers") { it.id }
        val overlayPanelRoutingControllers = BnmRegistry<BnmOverlayPanelRoutingFactory>("overlay.panel-routing-controllers") { it.id }
        val overlayBubbles = BnmRegistry<BnmOverlayBubble>("overlay.bubbles") { it.id }
        val overlaySecondaryWindows = BnmRegistry<BnmOverlaySecondaryWindow>("overlay.secondary-windows") { it.id }
        val overlayMenuActions = BnmRegistry<BnmOverlayMenuAction>("overlay.menu-actions") { it.id }
        val commandCatalogs = BnmRegistry<BnmCommandCatalog>("command.catalogs") { it.id }
        val commandSources = BnmRegistry<BnmCommandSource>("commands.sources") { it.id }
        val bctSources = BnmRegistry<BnmBctSource>("bct.sources") { it.id }
        val themes = BnmRegistry<BnmThemeContribution>("themes") { it.id }
        val backends = BnmRegistry<BnmBackendContribution>("backends") { it.id }
        val keyAuthProviders = BnmRegistry<BnmKeyAuthProviderContribution>("keyauth.providers") { it.id }
        val aiTools = BnmRegistry<BnmAiToolContribution>("ai.tools") { it.name }
        val aiPromptPacks = BnmRegistry<BnmAiPromptPackContribution>("ai.prompts") { it.id }
        val actionHandlers = BnmRegistry<BnmActionHandlerContribution>("action.handlers") { it.name }
        val bctTransforms = BnmRegistry<BnmBctTransformContribution>("bct.transforms") { it.id }
        val intentEntries = BnmRegistry<BnmIntentEntry>("intent.entries") { it.id }

        /** B8：只读运行时检查 provider；具体 provider 全部由插件贡献。 */
        val inspectProviders = BnmRegistry<BnmInspectProviderContribution>("inspect.providers") { it.id }

        /** Client 侧只读检查 provider；由 UI 运行时插件贡献，和 Host 目录相互独立。 */
        val inspectClientProviders = BnmRegistry<BnmInspectProviderContribution>("inspect.client.providers") { it.id }

        /** 可替换的 Activity 根组件：MainActivity 只渲染这里的第一项。 */
        val activityRoots = BnmRegistry<BnmActivityRootContribution>("app.activity-roots") { it.id }

        /** D4 挂载点：插件把"任意 View / Surface / Compose"挂到宿主给的容器里。 */
        val mounts = BnmRegistry<BnmMount>("render.mounts") { it.id }

        fun all(): List<Pair<String, BnmRegistry<*>>> = listOf(
            "page.routes" to routes,
            "home.tiles" to homeTiles,
            "settings.sections" to settingsSections,
            "overlay.panels" to overlayPanels,
            "overlay.shell-renderers" to overlayShellRenderers,
            "overlay.content-factories" to overlayContentFactories,
            "overlay.ime-controllers" to overlayImeControllers,
            "overlay.window-controllers" to overlayWindowControllers,
            "overlay.panel-routing-controllers" to overlayPanelRoutingControllers,
            "overlay.bubbles" to overlayBubbles,
            "overlay.secondary-windows" to overlaySecondaryWindows,
            "overlay.menu-actions" to overlayMenuActions,
            "command.catalogs" to commandCatalogs,
            "commands.sources" to commandSources,
            "bct.sources" to bctSources,
            "themes" to themes,
            "backends" to backends,
            "keyauth.providers" to keyAuthProviders,
            "ai.tools" to aiTools,
            "ai.prompts" to aiPromptPacks,
            "action.handlers" to actionHandlers,
            "bct.transforms" to bctTransforms,
            "intent.entries" to intentEntries,
            "inspect.providers" to inspectProviders,
            "inspect.client.providers" to inspectClientProviders,
            "app.activity-roots" to activityRoots,
            "render.mounts" to mounts
        )

        fun summaryOf(providerId: String): List<String> = all().mapNotNull { (point, registry) ->
            val count = registry.entriesOf(providerId).size
            if (count > 0) point + " x" + count else null
        }

        fun removeByProvider(providerId: String) {
            all().forEach { (_, registry) -> registry.removeByProvider(providerId) }
        }

        fun clear() {
            all().forEach { (_, registry) -> registry.clear() }
        }
    }

    /**
     * 服务表：插件之间只通过它交互。
     * 内核能力在 [com.beenm.bnm.core.kernel.BnmServices]，这里只补上"按类型"的旧写法。
     */
    inner class Services : BnmServices() {
        fun <T : Any> provide(
            providerId: String,
            type: kotlin.reflect.KClass<T>,
            instance: T,
            override: Boolean = false
        ) {
            provide(providerId, type.qualifiedName ?: type.toString(), instance, override)
        }

        fun <T : Any> get(type: kotlin.reflect.KClass<T>): T? =
            getAs(type.qualifiedName ?: type.toString())
    }

    /**
     * 事件总线：内核能力在 [com.beenm.bnm.core.kernel.BnmEventBus]（五种分发模式），
     * 这里只补上"订阅/广播"的旧写法。
     */
    inner class EventBus : BnmEventBus() {
        fun subscribe(ownerId: String, event: String, handler: (Any?) -> Unit): () -> Unit {
            val disposable = on(ownerId, event, handler)
            return { disposable.dispose() }
        }

        fun publish(event: String, payload: Any? = null) = emit(event, payload)
    }

    /** 能力探针：插件在 manifest 的 需要 里声明，宿主把探针注册进来 */
    inner class Capabilities {
        private val probes = LinkedHashMap<String, Pair<String, () -> Boolean>>()
        private val fallback = HashMap<String, Boolean>()

        @Synchronized
        fun provide(ownerId: String, capability: String, probe: () -> Boolean) {
            probes[capability] = ownerId to probe
        }

        @Synchronized
        fun setDirect(capability: String, ready: Boolean) {
            fallback[capability] = ready
        }

        @Synchronized
        fun isReady(capability: String): Boolean {
            probes[capability]?.let { probe -> return runCatching { probe.second() }.getOrDefault(false) }
            return fallback[capability] ?: false
        }

        /** 与其它注册一样可逆：插件重载 / 卸载时只清它自己的探针。 */
        @Synchronized
        fun removeByOwner(ownerId: String): Int {
            val victims = probes.filterValues { it.first == ownerId }.keys.toList()
            victims.forEach { probes.remove(it) }
            return victims.size
        }

        @Synchronized
        fun clear() {
            probes.clear()
            fallback.clear()
        }
    }

    // ── 组合文件 ───────────────────────────────────────────────────────────

    /** 组合文件里的一个插件条目；[entry] 是插件类名（内置）或 null（外部/声明式） */
    data class CompositionEntry(
        val id: String,
        val name: String? = null,
        val enabled: Boolean = true,
        val order: Int = 0,
        val orderSpecified: Boolean = false,
        val entry: String? = null,
        val version: String? = null,
        val config: JSONObject = JSONObject(),
        val source: BnmPluginSource = BnmPluginSource.ASSET
    )

    /** 组合表：决定装载哪些插件、顺序、配置 */
    class Composition(val entries: List<CompositionEntry>) {
        fun find(id: String): CompositionEntry? = entries.firstOrNull { it.id == id }

        fun isEnabled(id: String, default: Boolean = true): Boolean = find(id)?.enabled ?: default

        fun configOf(id: String): JSONObject = find(id)?.config ?: JSONObject()

        fun orderOf(id: String, default: Int = Int.MAX_VALUE): Int = find(id)?.order ?: default

        fun ids(): List<String> = entries.map { it.id }

        fun mergedWith(user: Composition?): Composition {
            if (user == null || user.entries.isEmpty()) return this
            val result = LinkedHashMap<String, CompositionEntry>()
            entries.forEach { result[it.id] = it }
            user.entries.forEach { entry ->
                val existing = result[entry.id]
                result[entry.id] = if (existing == null) {
                    entry
                } else {
                    existing.copy(
                        name = entry.name ?: existing.name,
                        enabled = entry.enabled,
                        order = if (entry.orderSpecified) entry.order else existing.order,
                        entry = entry.entry ?: existing.entry,
                        version = entry.version ?: existing.version,
                        config = mergeJson(existing.config, entry.config),
                        source = existing.source
                    )
                }
            }
            return Composition(result.values.sortedBy { it.order })
        }

        fun toJson(): JSONObject {
            val root = JSONObject()
            root.put("apiVersion", BNM_PLUGIN_API_VERSION)
            val array = JSONArray()
            entries.forEach { entry ->
                val item = JSONObject()
                item.put("id", entry.id)
                if (!entry.name.isNullOrBlank()) item.put("name", entry.name)
                item.put("启用", entry.enabled)
                if (entry.orderSpecified) item.put("顺序", entry.order)
                if (!entry.entry.isNullOrBlank()) item.put("entry", entry.entry)
                if (entry.config.length() > 0) item.put("配置", entry.config)
                array.put(item)
            }
            root.put("插件", array)
            return root
        }

        companion object {
            const val ASSET_PATH = "plugins/composition.json"
            const val USER_FILE_NAME = "plugins.json"

            val EMPTY = Composition(emptyList())

            fun mergeJson(base: JSONObject, patch: JSONObject): JSONObject {
                val out = JSONObject(base.toString())
                patch.keys().forEach { key -> out.put(key, patch.opt(key)) }
                return out
            }

            fun parse(text: String?, source: BnmPluginSource = BnmPluginSource.ASSET): Composition {
                if (text.isNullOrBlank()) return EMPTY
                return runCatching { fromJson(JSONObject(text), source) }.getOrDefault(EMPTY)
            }

            fun fromJson(root: JSONObject, source: BnmPluginSource = BnmPluginSource.ASSET): Composition {
                val array = firstArray(root, "插件", "plugins", "列表", "list") ?: JSONArray()
                val entries = ArrayList<CompositionEntry>(array.length())
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = firstString(item, "id", "标识", "插件", "名称")
                    if (id.isBlank()) continue
                    val orderSpecified = item.has("顺序") || item.has("order") || item.has("排序")
                    entries += CompositionEntry(
                        id = id,
                        name = firstString(item, "name", "标题", "显示名").ifBlank { null },
                        enabled = firstBoolean(item, true, "启用", "enabled", "开启"),
                        order = if (orderSpecified) firstInt(item, i, "顺序", "order", "排序") else 1000 + i,
                        orderSpecified = orderSpecified,
                        entry = firstString(item, "entry", "类名", "入口").ifBlank { null },
                        version = firstString(item, "version", "版本").ifBlank { null },
                        config = firstObject(item, "配置", "config", "参数") ?: JSONObject(),
                        source = source
                    )
                }
                return Composition(entries)
            }

            fun readAsset(context: Context, path: String = ASSET_PATH): Composition {
                val text = runCatching {
                    context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrNull()
                return parse(text, BnmPluginSource.ASSET)
            }

            fun firstString(obj: JSONObject, vararg keys: String): String {
                keys.forEach { key -> if (obj.has(key)) return obj.optString(key, "") }
                return ""
            }

            fun firstBoolean(obj: JSONObject, default: Boolean, vararg keys: String): Boolean {
                keys.forEach { key -> if (obj.has(key)) return obj.optBoolean(key, default) }
                return default
            }

            fun firstInt(obj: JSONObject, default: Int, vararg keys: String): Int {
                keys.forEach { key -> if (obj.has(key)) return obj.optInt(key, default) }
                return default
            }

            fun firstObject(obj: JSONObject, vararg keys: String): JSONObject? {
                keys.forEach { key -> obj.optJSONObject(key)?.let { return it } }
                return null
            }

            fun firstArray(obj: JSONObject, vararg keys: String): JSONArray? {
                keys.forEach { key -> obj.optJSONArray(key)?.let { return it } }
                return null
            }
        }
    }

    // ── 宿主状态 ───────────────────────────────────────────────────────────

    val registries = Registries()
    val services = Services()
    /** B8：插件按只读契约查询 Host / Client 运行时；provider 本身仍由插件注册。 */
    val inspect = BnmInspectRegistry(
        hostProviderSource = { registries.inspectProviders.all() },
        clientProviderSource = { registries.inspectClientProviders.all() }
    )
    val events = EventBus()
    /** P3：引擎 seam 的统一门面（只做 key → 服务表解析，不含实现）。 */
    val engines: BnmEngines = BnmEngines(this)
    val capabilities = Capabilities()
    val prefs: BnmPrefs = BnmPrefs(appContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE))
    val loader = BnmPluginClassLoader(this)

    /** P2 句柄运行时：app/activity/window/无障碍/权限/通知/shell/io/挂载点 + 生命周期事件。 */
    val runtime: BnmAppRuntime by lazy { BnmAppRuntime.create(this) }

    /** P5：append-only 事件/日志（`BNM/日志/events.jsonl`），异步写盘不挡事件线程。 */
    private val journal: BnmEventJournal by lazy {
        BnmEventJournal(File(File(publicRoot(), "日志"), "events.jsonl"))
    }

    /** P5：外部插件目录 HMR（FileObserver + 去抖）。 */
    private val pluginWatcher: BnmPluginWatcher by lazy {
        BnmPluginWatcher(rootProvider = { pluginRoot() }, onChanged = { paths -> onPluginFilesChanged(paths) })
    }

    @Volatile
    private var hotReloadQuietUntil = 0L

    private class Loaded(
        val plugin: BnmPlugin,
        var state: BnmPluginState,
        var error: String?,
        var enabled: Boolean,
        var order: Int,
        var startedAtMs: Long,
        val effects: BnmEffectScope
    )

    private val loaded = LinkedHashMap<String, Loaded>()

    init {
        // inspect 是宿主机制，不包含任何具体 provider；Provider 由插件贡献并可随卸载撤销。
        services.provide(PROVIDER_HOST, BnmInspectRegistry.SERVICE_KEY, inspect)
        // 严格读服务（reflect.get(name, strict) / inject 刷新）用：
        // 提供方不处于 ACTIVE 就不算数（对标 Cordis `_getImpl(name, true)` 的 fiber 状态判断）
        services.providerActiveProbe = { providerId ->
            synchronized(this) { loaded[providerId] }?.effects?.isActive ?: true
        }
        // 挂载点增删 → 广播 render.mounts.changed，渲染点（页面槽位 / 覆盖层）据此重绘
        registries.mounts.addChangeListener {
            events.emit(EVENT_MOUNTS_CHANGED, null)
        }
        // C1：所有事件都进同一条 append-only 轨迹（普通事件与 ctx.log 共用文件）。
        events.observeAll { event, payload, mode ->
            journal.appendQueued(
                source = eventSource(event),
                kind = "event",
                event = event,
                detail = payloadDetail(payload, mode)
            )
        }
    }
    private val logLines = ArrayDeque<String>()
    private var booted = false
    private var composition: Composition = Composition.EMPTY
    /** 分层组合解析后的最终行，供 dump-config 自省。 */
    private var resolvedRows: List<BnmRow> = emptyList()

    /** 这一轮实际叠了哪些层（顺序即生效顺序），供 dump-config 自省。 */
    private var layerNames: List<String> = emptyList()

    @Synchronized
    fun log(message: String) {
        val stamp = (System.currentTimeMillis() % 1000000L).toString()
        Log.i(TAG, message)
        if (logLines.size > 400) logLines.removeFirst()
        logLines.addLast("[" + stamp + "] " + message)
        journal.appendQueued(source = logSource(message), kind = "log", event = "host.log", detail = message.take(1200))
    }

    fun logs(): List<String> = synchronized(this) { logLines.toList() }

    // ── P5 可观测性：append-only 事件日志 / 来源 / 回放 ─────────────────────

    /** 事件日志文件（`BNM/日志/events.jsonl`）；没有存储权限时在应用外部目录下。 */
    fun journalPath(): String? = journal.path

    /** 读最近事件；[source] 支持插件 id / 事件命名空间，空表示全部。 */
    fun journalEntries(source: String? = null, limit: Int = 200): List<BnmEventJournal.Entry> {
        journal.flush(500L)
        return journal.read(source = source, limit = limit)
    }

    fun journalSources(): List<String> {
        journal.flush(500L)
        return journal.sources()
    }

    /** 回放只把记录交给调用方查看，不重新派发事件（避免轨迹回放产生真实副作用）。 */
    fun replayJournal(source: String? = null, limit: Int = 200, sink: (BnmEventJournal.Entry) -> Unit): Int {
        journal.flush(1_000L)
        return journal.replay(source = source, limit = limit, sink = sink)
    }

    private fun eventSource(event: String): String =
        event.substringBefore('.').trim().ifBlank { "host" }

    private fun logSource(message: String): String {
        val text = message.trim()
        if (!text.startsWith("[")) return "host"
        val end = text.indexOf(']')
        if (end <= 1) return "host"
        return text.substring(1, end).trim().ifBlank { "host" }
    }

    private fun payloadDetail(payload: Any?, mode: com.beenm.bnm.core.kernel.BnmEventMode): String {
        val text = when (payload) {
            null -> ""
            is String -> payload
            is Number, is Boolean -> payload.toString()
            else -> payload.toString()
        }
        return ("[" + mode.name + "] " + text).take(1200)
    }

    fun compositionSnapshot(): Composition = composition

    /** IDs shipped in the APK's base composition (immutable in official release builds). */
    fun builtinPluginIds(): Set<String> = runCatching {
        readAssetLayer("plugins/composition.json", "base（随包）").rows.map { it.id }.toSet()
    }.getOrDefault(emptySet())

    fun isBuiltinPluginId(id: String): Boolean = id in builtinPluginIds()

    // ── 目录 ───────────────────────────────────────────────────────────────

    fun hasPublicStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            appContext.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    fun pluginRoot(): File {
        if (hasPublicStorageAccess()) return File(Environment.getExternalStorageDirectory(), "BNM/插件")
        val fallback = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        return File(fallback, "插件")
    }

    /** 公共目录（`/sdcard/BNM`）：命令库 / 插件 / 日志 / 资源 的上一层。 */
    fun publicRoot(): File = if (hasPublicStorageAccess()) {
        File(Environment.getExternalStorageDirectory(), "BNM")
    } else {
        pluginRoot().parentFile ?: pluginRoot()
    }

    fun userCompositionFile(): File = File(pluginRoot(), Composition.USER_FILE_NAME)

    /** 用户 patch 文件：按 id 替换整行配置 / 停用 / 插行（对标 dsh 的 cordis.patch.yml）。 */
    fun userPatchFile(): File = File(pluginRoot(), "patch.json")

    fun ensurePluginRoot(): File {
        val dir = pluginRoot()
        if (!dir.exists()) runCatching { dir.mkdirs() }
        return dir
    }

    fun readUserComposition(): Composition {
        val file = userCompositionFile()
        if (!file.exists()) return Composition.EMPTY
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        return Composition.parse(text, BnmPluginSource.EXTERNAL)
    }

    // ── 分层组合：读层 / 落行 ─────────────────────────────────────────────

    /** 生效的全部层（bundles → profile patch → 用户/home patch → --patch 覆盖）。 */
    private fun allLayers(): List<BnmLayer> = buildList {
        add(readAssetLayer("plugins/composition.json", "base（随包）"))
        activeProfile().bundles.forEach { id -> readBundleLayer(id)?.let { add(it) } }
        val profile = activeProfile()
        profilePatchFile()?.takeIf { it.exists() }?.let { file ->
            add(readLayerFile(file, "profile patch（" + profile.name + "）"))
        }
        add(BnmLayers.parseLayer(readUserLayerText(), "用户", source = "用户"))
        add(BnmLayers.parseLayer(readUserPatchText(), "用户补丁", source = "用户"))
        overlayPatchFile().takeIf { it.exists() }?.let { file ->
            add(readLayerFile(file, "--patch 覆盖层"))
        }
    }

    /** 只叠"默认层"（随包基础 bundle + profile 的 bundles）——对标 `dsh --dump-default-config`。 */
    private fun defaultLayers(): List<BnmLayer> = buildList {
        add(readAssetLayer("plugins/composition.json", "base（随包）"))
        activeProfile().bundles.forEach { id -> readBundleLayer(id)?.let { add(it) } }
    }

    /** `dsh --dump-default-config` 的等价物：不叠用户/profile patch/覆盖层。 */
    fun dumpDefaultConfig(): JSONObject = BnmLayers.dump(BnmLayers.apply(defaultLayers()))

    // ── profile / bundle（对标 dsh 的 profile + bundle + patch） ──────────

    /** `BNM/组合`：profile 与外部 bundle 放这儿（等价 `$DSH_HOME/profiles`）。 */
    fun compositionDir(): File {
        val root = if (hasPublicStorageAccess()) File(Environment.getExternalStorageDirectory(), "BNM")
        else (appContext.getExternalFilesDir(null) ?: appContext.filesDir)
        return File(root, "组合")
    }

    fun profiles(): List<String> {
        val names = LinkedHashSet<String>()
        runCatching {
            compositionDir().listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".json") && file.name != CURRENT_FILE_NAME) {
                    names += file.name.removeSuffix(".json")
                }
            }
        }
        names += BnmProfiles.DEFAULT_NAME
        return names.toList()
    }

    /** 当前 profile 名（`组合/当前.json` 里写，等价 `dsh --profile <名字>`）。 */
    fun profileName(): String {
        val file = File(compositionDir(), CURRENT_FILE_NAME)
        val text = runCatching { file.takeIf { it.exists() }?.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (text.isNotBlank()) {
            val parsed = runCatching { JSONObject(text).optString("profile", "") }.getOrNull().orEmpty()
            if (parsed.isNotBlank()) return parsed
            val plain = text.trim()
            if (plain.isNotBlank() && !plain.startsWith("{")) return plain
        }
        return BnmProfiles.DEFAULT_NAME
    }

    /** 切 profile（写 `组合/当前.json`，下次 boot / 立刻 reload 生效）。 */
    fun setProfile(name: String) {
        runCatching {
            val dir = compositionDir()
            if (!dir.exists()) dir.mkdirs()
            File(dir, CURRENT_FILE_NAME).writeText(JSONObject().put("profile", name).toString(2), Charsets.UTF_8)
        }
        reload()
    }

    /** 当前 profile（外部 `组合/<名字>.json` → 随包 `plugins/profiles/<名字>.json` → 内置默认）。 */
    fun activeProfile(): BnmProfile {
        val name = profileName()
        runCatching {
            val file = File(compositionDir(), name + ".json")
            if (file.exists()) return BnmProfiles.parse(file.readText(Charsets.UTF_8), name)
        }
        runCatching {
            val text = appContext.assets.open("plugins/profiles/" + name + ".json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            return BnmProfiles.parse(text, name)
        }
        if (name == BnmProfiles.DEFAULT_NAME) {
            runCatching {
                val text = appContext.assets.open("plugins/profiles/default.json")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() }
                return BnmProfiles.parse(text, name)
            }
        }
        return BnmProfile(name)
    }

    /** profile 自己的 patch 文件（存在才叠），路径也走包内相对路径校验。 */
    private fun profilePatchFile(): File? {
        val profile = activeProfile()
        val declared = profile.patch ?: (profile.name + ".patch.json")
        return BnmBundlePath.resolve(compositionDir(), declared)
    }

    /** `--patch` 等价物：`组合/覆盖.json`（存在才叠，等价 dsh 命令行 `--patch`）。 */
    fun overlayPatchFile(): File = File(compositionDir(), OVERLAY_FILE_NAME)

    fun ensureCompositionDir(): File {
        val dir = compositionDir()
        if (!dir.exists()) runCatching { dir.mkdirs() }
        return dir
    }

    /**
     * 解析一个 bundle：随包 `plugins/bundles/<id>.json` → 外部 `组合/bundles/<id>.json`
     * → 插件包目录里 `plugin.json` 的 `bundle.patch` 声明（等价 dsh 的 `dsh.bundle.patch`）。
     */
    private fun readBundleLayer(id: String, logMissing: Boolean = true): BnmLayer? {
        val asset = "plugins/bundles/" + id + ".json"
        readAssetText(asset)?.let { return BnmLayers.parseLayer(it, "bundle:" + id, source = "内置") }
        runCatching {
            val external = File(File(compositionDir(), "bundles"), id + ".json")
            if (external.exists()) return BnmLayers.parseLayer(external.readText(Charsets.UTF_8), "bundle:" + id)
        }
        val packageDir = pluginPackageDir(id)
        if (packageDir != null) {
            val declared = packageDir.manifest.bundlePatch
            val file = BnmBundlePath.resolve(packageDir.dir, declared)
            if (declared.isNullOrBlank()) {
                if (logMissing) log("bundle 未找到：" + id + "（插件包没声明 bundle.patch）")
                return null
            }
            if (file == null || !file.exists()) {
                if (logMissing) log("bundle 声明路径不安全或不存在：" + id + " → " + declared)
                return null
            }
            return BnmLayers.parseLayer(file.readText(Charsets.UTF_8), "bundle:" + id)
        }
        if (logMissing) log("bundle 未找到：" + id)
        return null
    }

    /**
     * 只读 bundle 投影：返回当前能解析到的 bundle 层，找不到时返回 null 且不写日志。
     * 供创造模式 / 插件管理器枚举 rows 与 overrides，不参与装载。
     */
    fun bundleLayerSnapshot(id: String): BnmLayer? = readBundleLayer(id, logMissing = false)

    /**
     * 当前可管理的 bundle id：profile 已选、随包 `plugins/bundles/`、
     * `组合/bundles/`、以及插件包里声明了 `bundle.patch` 的目录。
     */
    fun bundleIds(): List<String> {
        val result = LinkedHashSet<String>()
        activeProfile().bundles.forEach { id -> id.takeIf { it.isNotBlank() }?.let { result += it } }
        runCatching {
            appContext.assets.list("plugins/bundles")?.forEach { name ->
                if (name.endsWith(".json")) result += name.removeSuffix(".json")
            }
        }
        runCatching {
            File(compositionDir(), "bundles").listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".json")) result += file.name.removeSuffix(".json")
            }
        }
        runCatching {
            ensurePluginRoot().listFiles()?.forEach { dir ->
                if (!dir.isDirectory || dir.name.startsWith(".")) return@forEach
                val manifestFile = File(dir, BnmExternalPlugins.PLUGIN_JSON)
                if (!manifestFile.isFile) return@forEach
                val manifest = runCatching {
                    BnmManifestParser.parse(
                        JSONObject(manifestFile.readText(Charsets.UTF_8)),
                        BnmPluginSource.EXTERNAL,
                        BnmPluginKind.CODE,
                        dir
                    )
                }.getOrNull() ?: return@forEach
                if (!manifest.bundlePatch.isNullOrBlank()) result += manifest.id
            }
        }
        return result.toList()
    }

    private class ExternalBundlePackage(val dir: File, val manifest: BnmPluginManifest)

    /** 插件包目录（`插件/<目录>/plugin.json`）：目录名或 manifest.id 命中就算。 */
    private fun pluginPackageDir(bundleId: String): ExternalBundlePackage? {
        val root = ensurePluginRoot()
        root.listFiles()?.sortedBy { it.name }?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val manifestFile = File(dir, BnmExternalPlugins.PLUGIN_JSON)
            if (!manifestFile.exists()) return@forEach
            val manifest = runCatching {
                BnmManifestParser.parse(
                    JSONObject(manifestFile.readText(Charsets.UTF_8)),
                    BnmPluginSource.EXTERNAL,
                    BnmPluginKind.CODE,
                    dir
                )
            }.getOrNull() ?: return@forEach
            if (manifest.id == bundleId || dir.name == bundleId) return ExternalBundlePackage(dir, manifest)
        }
        return null
    }

    private fun readAssetText(path: String): String? = runCatching {
        appContext.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrNull()

    private fun readLayerFile(file: File, name: String): BnmLayer =
        BnmLayers.parseLayer(runCatching { file.readText(Charsets.UTF_8) }.getOrNull(), name)

    /**
     * 对标 `dsh plugin --profile <p> add <包>`：把一个 bundle 加进当前 profile 的列表。
     * 同时把外部插件目录当 bundle 用（装了插件再挂一行配置）。
     */
    fun profileAddBundle(id: String): Boolean {
        val profile = activeProfile()
        if (id.isBlank() || profile.bundles.contains(id)) return false
        val next = BnmProfile(profile.name, profile.bundles + id, profile.patch, profile.raw)
        return writeProfile(next)
    }

    /** 对标 `dsh plugin --profile <p> remove <包>`：从 profile 列表里移除。 */
    fun profileRemoveBundle(id: String): Boolean {
        val profile = activeProfile()
        if (!profile.bundles.contains(id)) return false
        val next = BnmProfile(profile.name, profile.bundles.filter { it != id }, profile.patch, profile.raw)
        return writeProfile(next)
    }

    private fun writeProfile(profile: BnmProfile): Boolean = runCatching {
        ensureCompositionDir()
        File(compositionDir(), profile.name + ".json")
            .writeText(profile.toJson().toString(2), Charsets.UTF_8)
        true
    }.getOrElse { error ->
        log("写 profile 失败：" + (error.message ?: error.javaClass.simpleName))
        false
    }

    private fun readAssetLayer(path: String, name: String): BnmLayer {
        val text = runCatching {
            appContext.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
        return BnmLayers.parseLayer(text, name, source = "内置")
    }

    private fun readUserLayerText(): String = runCatching {
        userCompositionFile().takeIf { it.exists() }?.readText(Charsets.UTF_8)
    }.getOrNull().orEmpty()

    private fun readUserPatchText(): String = runCatching {
        userPatchFile().takeIf { it.exists() }?.readText(Charsets.UTF_8)
    }.getOrNull().orEmpty()

    private fun BnmRow.toCompositionEntry(): CompositionEntry = CompositionEntry(
        id = id,
        name = name,
        enabled = enabled,
        order = order,
        orderSpecified = orderSpecified,
        entry = entry,
        version = version,
        config = config,
        source = if (source == "用户") BnmPluginSource.EXTERNAL else BnmPluginSource.ASSET
    )

    /** 最终插件树（分层结果），插件管理页可查看并一键复制。 */
    fun dumpLayers(): JSONObject = BnmLayers.dump(resolvedRows)

    fun writeUserComposition(value: Composition): Boolean = runCatching {
        ensurePluginRoot()
        userCompositionFile().writeText(value.toJson().toString(2), Charsets.UTF_8)
        true
    }.getOrElse {
        log("写入用户组合文件失败：" + it.message)
        false
    }

    fun updateUserEntry(id: String, enabled: Boolean? = null, order: Int? = null, config: JSONObject? = null) {
        val current = readUserComposition().entries.associateBy { it.id }.toMutableMap()
        val existing = current[id]
        current[id] = CompositionEntry(
            id = id,
            name = existing?.name,
            enabled = enabled ?: existing?.enabled ?: true,
            order = order ?: existing?.order ?: composition.orderOf(id, 500),
            orderSpecified = true,
            entry = existing?.entry,
            version = existing?.version,
            config = config ?: existing?.config ?: JSONObject(),
            source = BnmPluginSource.EXTERNAL
        )
        writeUserComposition(Composition(current.values.sortedBy { it.order }))
    }

    // ── 加载器驱动的启动 ───────────────────────────────────────────────────

    /** 唯一的启动入口：读组合表 → 通过类加载器装载 → install → start */
    fun boot() {
        synchronized(this) {
            if (booted) return
            booted = true
        }
        loadAll()
        // P2：把平台句柄登记成服务（插件按 key 取 app.context / app.activity / android.* / render.mounts）
        runCatching { runtime.install() }.onFailure {
            log("平台句柄登记失败：" + (it.message ?: it.javaClass.simpleName))
        }
        runCatching { pluginWatcher.start() }.onFailure {
            log("插件目录热重载监听启动失败：" + (it.message ?: it.javaClass.simpleName))
        }
    }

    fun reload() {
        log("开始重载插件组合")
        hotReloadQuietUntil = System.currentTimeMillis() + 2_500L
        synchronized(this) {
            loaded.values.reversed().forEach { entry ->
                unloadLoaded(entry)
            }
            loaded.clear()
            registries.clear()
            events.clear()
        }
        // 丢掉旧的 DexClassLoader 缓存：外部目录里替换过的 classes.dex 才会被重新读取
        // （加载器按"内容签名"生成新快照，因此原地覆盖也能生效）
        loader.clear()
        loadAll()
        BnmCorePrefs.markReloaded(appContext())
        events.publish(EVENT_PLUGINS_RELOADED, null)
        pluginWatcher.refresh()
    }

    private fun loadAll() {
        // 分层组合（对标 dsh：bundles → profile patch → home patch → --patch overlay）：
        //   1 随包基础 bundle（composition.json，等价 dsh-base）
        //   2 profile 的 bundles 列表（按列表顺序，等价 dsh.profile.bundles）
        //   3 profile 自己的 patch（等价 profile 的 cordis.patch.yml）
        //   4 用户层 + 用户补丁（等价 home 级 cordis.patch.yml）
        //   5 --patch 覆盖层（组合/覆盖.json）
        // 越靠后的层优先级越高，可以覆盖 / 停用 / 插行前面的层；
        // patch 按 id **整行替换** config，不做深合并（dsh 语义）。
        val layers = allLayers()
        layerNames = layers.map { it.name }
        val baseRows = readAssetLayer("plugins/composition.json", "base（随包）").rows.associateBy { it.id }
        val appliedRows = BnmLayers.apply(layers)
        // Official release: users may enable/disable/reorder/configure built-in
        // plugins, but may not replace their entry class or turn them into an
        // external implementation. Debug builds keep the override workflow.
        val rows = if (BnmBuildPolicy.allowBuiltinOverride) {
            appliedRows
        } else {
            appliedRows.map { row ->
                val base = baseRows[row.id] ?: return@map row
                if (row.entry != base.entry || row.source != base.source) {
                    log("正式版锁定内置插件实现，忽略外部覆盖：" + row.id)
                }
                row.copy(entry = base.entry, source = base.source)
            }
        }
        resolvedRows = rows
        composition = Composition(rows.map { it.toCompositionEntry() })

        // 外部目录里的插件（声明式 / DEX / 压缩包）也进同一个加载器
        val discovered = loader.discoverExternal()
        val declaredIds = composition.ids().toSet()
        discovered.filter {
            it.manifest.id !in declaredIds && (BnmBuildPolicy.allowBuiltinOverride || !isBuiltinPluginId(it.manifest.id))
        }.forEach { plugin ->
            log("发现外部插件 " + plugin.manifest.id + "（未在组合表里，按默认顺序装载）")
            composition = Composition(
                composition.entries + CompositionEntry(
                    id = plugin.manifest.id,
                    order = 2000,
                    source = BnmPluginSource.EXTERNAL
                )
            )
        }

        val installed = HashSet<String>()
        val ordered = topological(composition.entries)

        ordered.forEach { entry ->
            val enabled = composition.isEnabled(entry.id, true)
            if (!enabled) {
                log("跳过已停用插件 " + entry.id)
                return@forEach
            }
            val resolved = loader.load(entry)
            val plugin = resolved?.first
            if (plugin == null) {
                log("插件未找到或加载失败：" + entry.id)
                return@forEach
            }
            mountPlugin(entry, plugin, installed)
        }

        ensurePluginRoot()
        if (!userCompositionFile().exists()) writeUserComposition(Composition.EMPTY)
    }

    /** 一个插件的完整挂载：建 fiber → 校验 → install → start；失败时把注册全部撤干净。 */
    private fun mountPlugin(
        entry: CompositionEntry,
        plugin: BnmPlugin,
        installed: MutableSet<String>
    ): Loaded? {
        val manifest = plugin.manifest
        val loadedEntry = Loaded(
            plugin = plugin,
            state = BnmPluginState.LOADED,
            error = null,
            enabled = true,
            order = composition.orderOf(entry.id, Int.MAX_VALUE),
            startedAtMs = 0L,
            effects = BnmFiber(manifest.id)
        )
        synchronized(this) { loaded[manifest.id] = loadedEntry }

        if (manifest.apiVersion != BNM_PLUGIN_API_VERSION) {
            loadedEntry.state = BnmPluginState.INCOMPATIBLE
            loadedEntry.error = "需要 apiVersion=" + manifest.apiVersion + "，当前内核 " + BNM_PLUGIN_API_VERSION
            log("插件不兼容 " + manifest.id + "：" + loadedEntry.error)
            return loadedEntry
        }
        val missing = manifest.dependsOn.filter { dep -> !installed.contains(dep) }
        if (missing.isNotEmpty()) {
            loadedEntry.state = BnmPluginState.BROKEN
            loadedEntry.error = "缺少依赖：" + missing.joinToString()
            log("插件依赖缺失 " + manifest.id + "：" + loadedEntry.error)
            return loadedEntry
        }

        val ctx = BnmPluginContext(
            pluginId = manifest.id,
            manifest = manifest,
            hostContext = appContext,
            host = this,
            config = composition.configOf(manifest.id),
            logSink = { message -> log("[" + manifest.id + "] " + message) },
            effects = loadedEntry.effects
        )
        loadedEntry.effects.markLoading()
        runCatching { plugin.install(ctx) }.onFailure { error ->
            loadedEntry.state = BnmPluginState.FAILED
            loadedEntry.error = error.message ?: error.javaClass.simpleName
            runCatching { loadedEntry.effects.unload() }
            loadedEntry.effects.markFailed(loadedEntry.error)
            registries.removeByProvider(manifest.id)
            services.removeByProvider(manifest.id)
            events.removeOwner(manifest.id)
            capabilities.removeByOwner(manifest.id)
            log("插件装载失败 " + manifest.id + "：" + loadedEntry.error)
        }
        if (loadedEntry.state == BnmPluginState.FAILED) return loadedEntry

        runCatching { plugin.start(ctx) }.onFailure { error ->
            loadedEntry.error = "start 失败：" + (error.message ?: error.javaClass.simpleName)
            log("插件启动失败 " + manifest.id + "：" + loadedEntry.error)
        }
        loadedEntry.state = BnmPluginState.STARTED
        loadedEntry.startedAtMs = System.currentTimeMillis()
        loadedEntry.effects.markActive()
        installed.add(manifest.id)
        val summary = registries.summaryOf(manifest.id)
        log("插件已启动 " + manifest.id + (if (summary.isEmpty()) "" else " → " + summary.joinToString()))
        return loadedEntry
    }

    /** 逆序卸载一个插件的全部注册（stop → fiber unwind → 服务 / 扩展点 / 事件 / 探针）。 */
    private fun unloadLoaded(entry: Loaded) {
        val id = entry.plugin.manifest.id
        runCatching { entry.plugin.stop() }
        runCatching { entry.effects.unload() }
        registries.removeByProvider(id)
        services.removeByProvider(id)
        events.removeOwner(id)
        capabilities.removeByOwner(id)
    }

    /**
     * 单插件热重载（A17）：只卸载 / 重装这一棵插件，不影响其它插件的运行状态。
     *
     * 顺序：安全策略 → 卸载旧实例 → 丢掉该插件的 dex 缓存 → 重新解析 manifest / 装载 → install → start。
     * 返回 true 表示这次重载最终处于 STARTED。
     */
    fun reloadPlugin(pluginId: String): Boolean {
        val id = pluginId.trim()
        if (id.isBlank()) return false

        val knownEntryClass = synchronized(this) { loaded[id]?.plugin?.manifest?.entry }.orEmpty()
        val entry = composition.find(id) ?: CompositionEntry(
            id = id,
            order = 2000,
            source = BnmPluginSource.EXTERNAL
        )
        val entryClass = knownEntryClass.ifBlank { entry.entry.orEmpty() }
        BnmHotReloadPolicy.blockReason(id, entryClass)?.let { reason ->
            log("拒绝热重载 " + id + "：" + reason)
            events.publish(EVENT_PLUGIN_RELOAD_FAILED, id + "：" + reason)
            return false
        }

        hotReloadQuietUntil = System.currentTimeMillis() + 2_000L
        pluginWatcher.suppress(id)
        log("HMR：开始重载插件 " + id)

        val old = synchronized(this) { loaded.remove(id) }
        old?.let { unloadLoaded(it) }
        loader.invalidate(id)

        if (!composition.isEnabled(id, true)) {
            log("HMR：插件已停用，仅卸载 " + id)
            events.publish(EVENT_PLUGIN_RELOADED, id)
            return false
        }

        if (composition.find(id) == null) {
            composition = Composition(composition.entries + entry)
        }
        val plugin = loader.load(entry)?.first
        if (plugin == null) {
            log("HMR：插件未找到或加载失败 " + id)
            events.publish(EVENT_PLUGIN_RELOAD_FAILED, id + "：未找到或加载失败")
            return false
        }
        val installed = synchronized(this) { loaded.keys.toMutableSet() }
        val result = mountPlugin(entry, plugin, installed)
        val ok = result != null && result.state == BnmPluginState.STARTED
        BnmCorePrefs.markReloaded(appContext())
        if (ok) {
            events.publish(EVENT_PLUGIN_RELOADED, plugin.manifest.id)
        } else {
            events.publish(EVENT_PLUGIN_RELOAD_FAILED, id + "：" + (result?.error ?: "装载失败"))
        }
        return ok
    }

    /** 文件监听的去抖结果：改组合文件重载整树，改插件目录只重载对应插件。 */
    private fun onPluginFilesChanged(paths: Set<String>) {
        if (paths.isEmpty()) return
        if (System.currentTimeMillis() < hotReloadQuietUntil) return
        val root = runCatching { pluginRoot().canonicalFile }.getOrNull() ?: return

        val configChanged = paths.any { raw ->
            val file = runCatching { File(raw).canonicalFile }.getOrNull() ?: return@any false
            file.parentFile == root && file.name in setOf(
                Composition.USER_FILE_NAME,
                userPatchFile().name
            )
        }
        if (configChanged) {
            log("HMR：组合文件变化，开始整树重载")
            reload()
            return
        }

        var ids = paths.mapNotNull { path -> loader.pluginIdAt(path) }.toMutableSet()
        if (ids.isEmpty()) {
            runCatching { loader.discoverExternal() }
            ids = paths.mapNotNull { path -> loader.pluginIdAt(path) }.toMutableSet()
        }
        if (ids.isEmpty()) {
            paths.forEach { raw ->
                val file = runCatching { File(raw).canonicalFile }.getOrNull() ?: return@forEach
                val relative = runCatching { file.relativeTo(root) }.getOrNull()?.path ?: return@forEach
                val first = relative.replace(File.separatorChar, '/').substringBefore('/')
                if (first.isBlank() || first == relative) return@forEach
                if (composition.find(first) != null || synchronized(this) { loaded.containsKey(first) }) {
                    ids += first
                }
            }
        }
        ids.asSequence()
            .filter { !pluginWatcher.isSuppressed(it) }
            .sortedBy { composition.orderOf(it, Int.MAX_VALUE) }
            .forEach { id -> reloadPlugin(id) }
        pluginWatcher.refresh()
    }

    /** 依赖拓扑排序：被依赖者排前面；成环时保持原顺序 */
    private fun topological(entries: List<CompositionEntry>): List<CompositionEntry> {
        val byId = entries.associateBy { it.id }
        val result = ArrayList<CompositionEntry>(entries.size)
        val visiting = HashSet<String>()
        val done = HashSet<String>()

        fun visit(entry: CompositionEntry) {
            val id = entry.id
            if (done.contains(id)) return
            if (!visiting.add(id)) {
                log("检测到插件依赖成环：" + id + "，跳过排序")
                return
            }
            val deps = loaded[id]?.plugin?.manifest?.dependsOn.orEmpty()
            deps.forEach { dep -> byId[dep]?.let { visit(it) } }
            visiting.remove(id)
            done.add(id)
            result += entry
        }

        entries.forEach { visit(it) }
        return if (result.size == entries.size) result else entries
    }

    // ── 查询 ───────────────────────────────────────────────────────────────

    /** 插件"当前生效来源"：内置 / 外部目录 / 被外部 dex 覆盖 / 被设备端编译的源码覆盖 */
    fun effectiveOrigin(pluginId: String): String {
        loader.overridden()[pluginId]?.let { return "覆盖 · " + it.label }
        val status = statuses().firstOrNull { it.id == pluginId } ?: return "未知"
        return when (status.manifest.source) {
            BnmPluginSource.EXTERNAL -> "外部目录"
            BnmPluginSource.ASSET -> "随包声明"
            else -> "内置"
        }
    }

    /** 当前被外部实现覆盖的插件（id → 覆盖信息） */
    fun overriddenPlugins(): Map<String, BnmPluginClassLoader.OverrideInfo> = loader.overridden()

    fun statuses(): List<BnmPluginStatus> = synchronized(this) {
        loaded.values.map { entry ->
            BnmPluginStatus(
                manifest = entry.plugin.manifest,
                state = entry.state,
                enabled = entry.enabled,
                order = entry.order,
                lastError = entry.error,
                contributions = registries.summaryOf(entry.plugin.manifest.id),
                startedAtMs = entry.startedAtMs
            )
        }.sortedWith(compareBy({ it.order }, { it.manifest.name }))
    }

    fun status(id: String): BnmPluginStatus? = statuses().firstOrNull { it.id == id }

    /** 该插件当前登记了多少条可撤销副作用（卸载能不能拆干净，看它）。 */
    fun effectsOf(pluginId: String): Int =
        synchronized(this) { loaded[pluginId]?.effects?.size() ?: 0 }

    /** 该插件的 fiber（状态机 + 卸载清单）。 */
    fun fiberOf(pluginId: String): BnmFiber? = synchronized(this) { loaded[pluginId]?.effects }

    /** fiber 状态文案（待加载 / 加载中 / 已激活 / 卸载中 / 已卸载 / 加载失败）。 */
    fun fiberStateOf(pluginId: String): String =
        synchronized(this) { loaded[pluginId]?.effects?.state?.label } ?: "未装载"

    /**
     * 打印最终插件树（对标 `dsh --profile web --dump-config`）。
     * 插件管理页可查看并一键复制：这里列出的每一行都可以被上层 patch 覆盖。
     */
    fun dumpConfig(): JSONObject {
        val root = JSONObject()
        val profile = activeProfile()
        root.put("apiVersion", BNM_PLUGIN_API_VERSION)
        root.put("profile", profile.name)
        root.put("bundles", JSONArray(profile.bundles))
        root.put("layers", JSONArray(layerNames))
        val plugins = JSONArray()
        statuses().forEach { status ->
            val item = JSONObject()
            item.put("id", status.id)
            item.put("name", status.name)
            item.put("version", status.manifest.version)
            item.put("source", status.manifest.source.label)
            item.put("state", status.state.label)
            item.put("enabled", status.enabled)
            item.put("order", status.order)
            if (status.manifest.dependsOn.isNotEmpty()) {
                item.put("dependsOn", JSONArray(status.manifest.dependsOn))
            }
            if (status.manifest.requires.isNotEmpty()) {
                item.put("requires", JSONArray(status.manifest.requires))
            }
            if (status.contributions.isNotEmpty()) {
                item.put("contributions", JSONArray(status.contributions))
            }
            item.put("effects", effectsOf(status.id))
            item.put("fiber", fiberStateOf(status.id))
            resolvedRows.firstOrNull { it.id == status.id }?.layer?.takeIf { it.isNotBlank() }?.let { layer ->
                item.put("layer", layer)
            }
            plugins.put(item)
        }
        root.put("plugins", plugins)
        val servicesJson = JSONArray()
        services.snapshot().forEach { entry ->
            servicesJson.put(
                JSONObject()
                    .put("key", entry.first)
                    .put("provider", entry.second)
                    .put("impl", entry.third)
            )
        }
        root.put("services", servicesJson)
        root.put("engines", engines.describe())
        val eventsJson = JSONArray()
        events.snapshot().forEach { entry ->
            eventsJson.put(
                JSONObject()
                    .put("event", entry.first)
                    .put("mode", entry.second.label)
                    .put("listeners", entry.third)
            )
        }
        root.put("events", eventsJson)
        val symbolsJson = JSONArray()
        services.symbols().forEach { row ->
            symbolsJson.put(
                JSONObject()
                    .put("slot", row.getOrNull(0).orEmpty())
                    .put("service", row.getOrNull(1).orEmpty())
                    .put("provider", row.getOrNull(2).orEmpty())
                    .put("impl", row.getOrNull(3).orEmpty())
            )
        }
        root.put("symbols", symbolsJson)
        val declaredJson = JSONArray()
        events.declarations().forEach { (event, mode) ->
            declaredJson.put(JSONObject().put("event", event).put("mode", mode.name))
        }
        root.put("declaredEvents", declaredJson)
        val mountsJson = JSONArray()
        registries.mounts.all().forEach { mount ->
            mountsJson.put(
                JSONObject()
                    .put("id", mount.id)
                    .put("slot", mount.slot)
                    .put("label", mount.label)
                    .put("order", mount.order)
            )
        }
        root.put("mounts", mountsJson)
        return root
    }

    fun isCapabilityReady(capability: String): Boolean = capabilities.isReady(capability)

    fun route(id: String): BnmRoute? = registries.routes.find(id)

    fun routes(): List<BnmRoute> = registries.routes.all()

    fun homeTiles(): List<BnmHomeTile> = registries.homeTiles.all().filter { tile ->
        tile.onClick != null || tile.routeId.isNullOrBlank() || registries.routes.contains(tile.routeId)
    }

    fun settingsSections(): List<BnmSettingsSection> = registries.settingsSections.all()

    /** D4：当前登记的挂载（按槽位取用见 BnmMountsHost.attachments）。 */
    fun mounts(): List<BnmMount> = registries.mounts.all()

    fun setEnabled(id: String, enabled: Boolean) {
        updateUserEntry(id, enabled = enabled)
        reload()
    }

    fun move(id: String, delta: Int) {
        val ordered = statuses().filter { it.enabled }
        val index = ordered.indexOfFirst { it.id == id }
        if (index < 0) return
        val targetIndex = (index + delta).coerceIn(0, ordered.size - 1)
        if (targetIndex == index) return
        val list = ordered.toMutableList()
        val item = list.removeAt(index)
        list.add(targetIndex, item)
        list.forEachIndexed { i, status -> updateUserEntry(status.id, order = i) }
        reload()
    }

    fun appContext(): Context = appContext

    companion object {
        const val TAG = "BNM_Plugin"
        const val PREF_FILE = "bnm_prefs"

        const val EVENT_BCT_PRESETS_CHANGED = "bct.presets.changed"
        const val EVENT_MUSIC_RECORDS_CHANGED = "music.records.changed"
        const val EVENT_THEME_CHANGED = "theme.changed"
        const val EVENT_PLUGINS_RELOADED = "plugins.reloaded"
        /** P5：单个插件热重载完成（payload = 插件 id）。 */
        const val EVENT_PLUGIN_RELOADED = "plugins.plugin.reloaded"
        /** P5：单个插件热重载失败（payload = "插件 id：原因"）。 */
        const val EVENT_PLUGIN_RELOAD_FAILED = "plugins.plugin.reload-failed"

        /** D4：挂载点增删（渲染点据此重绘）。 */
        const val EVENT_MOUNTS_CHANGED = "render.mounts.changed"

        // ── D5：8 个生命周期转发点（全部广播模式） ──────────────────────────
        /** 进程启动：Application.onCreate 走完、插件树已装载。 */
        const val EVENT_APP_START = "app.start"
        /** 设备开机 / 本包被替换（BootReceiver）。 */
        const val EVENT_APP_BOOT = "app.boot"
        /** 首帧绘制完成（每次冷启动只发一次）。 */
        const val EVENT_APP_FIRST_FRAME = "app.first-frame"
        /** 进入前台（第一个 Activity started）。 */
        const val EVENT_APP_FOREGROUND = "app.foreground"
        /** 退回后台（最后一个 Activity stopped）。 */
        const val EVENT_APP_BACKGROUND = "app.background"
        /** 退出（最后一个 Activity 正在结束）。 */
        const val EVENT_APP_EXIT = "app.exit"
        /** 悬浮窗挂上 / 摘下。 */
        const val EVENT_OVERLAY_ATTACH = "overlay.attach"
        /** 无障碍事件流。 */
        const val EVENT_ACCESSIBILITY_EVENT = "accessibility.event"

        /** 宿主自己那些服务的提供方 id（bnm.host 的动作环境 / bnm.overlay 的命令执行 / P2 句柄）。 */
        const val PROVIDER_HOST = "bnm.host"

        /** `BNM/组合/当前.json`：写当前 profile 名（等价 `dsh --profile <名字>`）。 */
        const val CURRENT_FILE_NAME = "当前.json"

        /** `BNM/组合/覆盖.json`：临时覆盖层（等价 dsh 命令行 `--patch`）。 */
        const val OVERLAY_FILE_NAME = "覆盖.json"

        @Volatile
        private var instance: BnmHost? = null

        fun isReady(): Boolean = instance != null

        fun instanceOrNull(): BnmHost? = instance

        /** 唯一的启动入口：App.onCreate 调它，之后一切都由加载器驱动 */
        fun boot(context: Context): BnmHost {
            val host = instance ?: synchronized(this) {
                instance ?: BnmHost(context.applicationContext).also { instance = it }
            }
            host.boot()
            return host
        }

        fun require(): BnmHost = instance
            ?: throw IllegalStateException("BNM 宿主尚未启动：请先调用 BnmHost.boot()")
    }
}
