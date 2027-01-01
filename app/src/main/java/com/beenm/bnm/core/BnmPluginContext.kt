package com.beenm.bnm.core

import android.content.Context
import com.beenm.bnm.core.kernel.BnmContext
import com.beenm.bnm.core.kernel.BnmEffectScope
import com.beenm.bnm.core.kernel.BnmFiber
import com.beenm.bnm.core.kernel.BnmRealm
import com.beenm.bnm.core.kernel.BnmRegistryService
import kotlin.reflect.KClass
import org.json.JSONObject

/**
 * 插件上下文：插件与宿主之间唯一的接口面。
 *
 * 内核能力（服务表 / 事件总线 / 可逆副作用 / inject 依赖驱动）都在
 * [com.beenm.bnm.core.kernel.BnmContext]；这里补上 BNM 自己的资源：
 * 扩展点注册表 [reg]、偏好存储 [prefs]、能力探针 [capabilities]、插件私有存储 [store]。
 */
class BnmPluginContext(
    pluginId: String,
    manifest: BnmPluginManifest,
    hostContext: Context,
    val host: BnmHost,
    config: JSONObject,
    private val logSink: (String) -> Unit,
    effects: BnmEffectScope = BnmEffectScope(pluginId),
    realm: BnmRealm = BnmRealm.ROOT,
    parent: BnmContext? = null,
    intercepts: Map<String, JSONObject> = emptyMap()
) : BnmContext(
    pluginId = pluginId,
    manifest = manifest,
    hostContext = hostContext,
    config = config,
    services = host.services,
    events = host.events,
    effects = effects,
    logSink = logSink,
    realm = realm,
    parent = parent,
    intercepts = intercepts
) {
    val reg: BnmHost.Registries get() = host.registries
    val prefs: BnmPrefs get() = host.prefs
    val capabilities: BnmHost.Capabilities get() = host.capabilities

    /** 该插件自己的命名空间存储：plugin.<id>.* */
    val store: BnmPrefStore by lazy { prefs.of(BnmPrefs.pluginNamespace(pluginId)) }

    override fun deriveChild(
        scope: BnmEffectScope,
        realm: BnmRealm,
        intercepts: Map<String, JSONObject>,
        parent: BnmContext?
    ): BnmPluginContext =
        BnmPluginContext(pluginId, manifest, hostContext, host, config, logSink, scope, realm, parent, intercepts)

    /**
     * 挂一个"宿主插件"（BnmPlugin）到当前 ctx 下：install → start，卸载时 stop。
     * 与 [com.beenm.bnm.core.kernel.BnmRegistryService.plugin] 的三形态插件不同，
     * 这个走的是宿主那张表（manifest / 扩展点 / 日志前缀都是它自己的）。
     */
    fun plugin(plugin: BnmPlugin, config: JSONObject = JSONObject()): BnmFiber {
        val id = plugin.manifest.id
        val sub = BnmRegistryService.BnmSubPlugin(
            name = id,
            body = { child, cfg ->
                val childCtx = child as? BnmPluginContext
                    ?: throw IllegalStateException("子插件 " + id + " 需要 BnmPluginContext")
                plugin.install(childCtx)
                childCtx.onDispose("plugin.stop:" + id) { runCatching { plugin.stop() } }
                plugin.start(childCtx)
                cfg
            }
        )
        return registry.plugin(sub, config, id, this)
    }

    // ── 旧写法（按类型）保留兼容：内部统一落到 key = 类型全名 ────────────────

    fun <T : Any> provide(type: KClass<T>, instance: T) {
        provide(type.qualifiedName ?: type.toString(), instance)
    }

    fun <T : Any> service(type: KClass<T>): T? = service(type.qualifiedName ?: type.toString())

    fun listener(event: String, handler: (Any?) -> Unit) {
        on(event, handler)
    }

    // ── 旧写法（单键 + 默认值）保留兼容 ──────────────────────────────────────

    fun configString(key: String, def: String = ""): String = configStringOr(def, key)

    fun configBool(key: String, def: Boolean = false): Boolean = configBool(def, key)

    fun configInt(key: String, def: Int = 0): Int = configInt(def, key)
}
