package com.beenm.bnm.core.kernel

import android.content.Context
import com.beenm.bnm.core.BnmPluginManifest
import kotlin.reflect.KClass
import org.json.JSONObject

/**
 * 插件上下文（对标 Cordis 的 ctx）：插件与内核之间**唯一**的接口面。
 *
 * 一个 ctx 就是"一个插件的世界"：
 *   - [services] 服务仓库 —— 插件之间只通过 key 交互，不认具体实现
 *   - [events]   事件总线 —— 五种分发模式，松耦合通信
 *   - [effects]  副作用作用域（= [BnmFiber]）—— 卸载时逆序撤销，注册不残留
 *
 * 与 Cordis `Context` 逐条对应：
 *   - **读服务**：`ctx.get(key)` / `ctx["key"]`（Cordis 用 Proxy 读属性，Kotlin 用 get）
 *   - **写服务**：`ctx.set(key, value)`（就地换值）/ `ctx.provide(key, value)`（新注册，可逆）
 *   - **计算型**：`ctx.accessor(key) { … }`；**挂方法**：`ctx.mixin(source, keys)`
 *   - **派生**：`ctx.extend()`（同物派生）/ `ctx.isolate(name)`（按服务名分域）/ `ctx.intercept(name, cfg)`（叠配置层）
 *   - **依赖驱动**：`ctx.inject(keys) { … }`（= `ctx.using`，服务到齐才激活、走了自动回滚）
 *   - **挂子插件**：`ctx.plugin(plugin, config)`
 *   - **内省**：`ctx.root` / `ctx.fiber` / `ctx.registry` / `ctx.reflect` / `ctx.events` / `ctx.logger`
 */
open class BnmContext(
    val pluginId: String,
    val manifest: BnmPluginManifest,
    val hostContext: Context,
    val config: JSONObject,
    val services: BnmServices,
    val events: BnmEventBus,
    val effects: BnmEffectScope,
    private val logSink: (String) -> Unit,
    /** 本 ctx 所在的域（对标 Cordis 的 `ctx[isolate]`）。 */
    val realm: BnmRealm = BnmRealm.ROOT,
    /** 派生来源（对标 Cordis 的原型链）：配置拦截层、mixin、root 都靠它往上找。 */
    val parent: BnmContext? = null,
    /** 本层自己叠的配置拦截（对标 `ctx.intercept`）。 */
    private val intercepts: Map<String, JSONObject> = emptyMap()
) {
    // ── 内省句柄（对标 ctx.root / fiber / registry / reflect） ───────────────

    /** 这一支 ctx 的根。 */
    open val root: BnmContext get() = parent?.root ?: this

    /** 本插件实例的载体（状态机 + 逆序撤销清单）。 */
    val fiber: BnmFiber get() = effects

    private val ownRegistry: BnmRegistryService by lazy { BnmRegistryService(this) }

    /** 插件注册表（全树共用一份，对标 Cordis 的 `ctx.registry`）。 */
    val registry: BnmRegistryService get() = if (parent == null) ownRegistry else root.ownRegistry

    val reflect: BnmReflect by lazy { BnmReflect(this) }

    private val ownMixins = HashMap<String, () -> Any?>()
    private val mixins: MutableMap<String, () -> Any?> get() = if (parent == null) ownMixins else root.ownMixins

    private val ownLoggers = HashMap<String, BnmLogger>()
    private val loggers: MutableMap<String, BnmLogger> get() = if (parent == null) ownLoggers else root.ownLoggers

    fun log(message: String) = logSink(message)

    // ── 注册（全部可撤销，对标 ctx.effect） ─────────────────────────────────

    /**
     * 注册一样可撤销的东西。块可以返回：
     *   - [BnmDisposable]：卸载时撤销它；
     *   - `() -> Unit` / [Runnable]：卸载时调它；
     *   - null：什么也不用撤销。
     * （对标 Cordis `ctx.effect(execute, label)` 允许返回 `Disposable | () => void | void`。）
     */
    fun effect(label: String = "", block: () -> Any?): BnmDisposable {
        val produced = try {
            block()
        } catch (error: Throwable) {
            log("注册失败 " + label + "：" + (error.message ?: error.javaClass.simpleName))
            null
        }
        val disposable = when (produced) {
            null -> BNM_NOOP
            is BnmDisposable -> produced
            is Runnable -> disposableOf { produced.run() }
            is Function0<*> -> disposableOf {
                @Suppress("UNCHECKED_CAST")
                (produced as () -> Unit)()
            }
            else -> BNM_NOOP
        }
        return effects.track(label, disposable)
    }

    /** 只登记一个撤销动作（没有句柄的注册用它）。 */
    fun onDispose(label: String = "", block: () -> Unit): BnmDisposable =
        effects.track(label, disposableOf(block))

    // ── 服务：读 / 写 / 提供 / 计算型 / mixin（A1、A2） ─────────────────────

    /**
     * 读服务：mixin 挂上来的名字优先，其次走服务仓库（本域 → 父域 → 根域）。
     * 标成 operator，所以 `ctx["tools"]` 与 `ctx.get("tools")` 是同一个入口。
     */
    open operator fun get(key: String): Any? {
        mixins[key]?.let { reader -> return runCatching { reader() }.getOrNull() }
        return services.getIn(realm, key)
    }

    fun <T : Any> getAs(key: String): T? = get(key) as? T

    fun <T : Any> get(key: String, type: KClass<T>): T? = get(key) as? T

    /** 就地替换本 ctx 自己提供的那项服务（对标 `ctx.set`）。 */
    open fun set(key: String, instance: Any): Any {
        val owner = services.providerIn(realm, key)
            ?: throw IllegalStateException("没有 provide 过 \"" + key + "\"，不能 set（对齐 Cordis）")
        if (owner != pluginId) {
            throw IllegalStateException("服务 \"" + key + "\" 由 " + owner + " 提供，不能在 " + pluginId + " 的 ctx 上 set")
        }
        services.setIn(realm, key, instance)
        return instance
    }

    /**
     * 提供一项服务：别的插件按 key 取，不认实现。
     *
     * 槽位被占了会**直接抛**（对齐 Cordis；不吞异常，让插件当场 FAILED 而不是静默降级）；
     * 要顶掉旧实现用 [provideOrOverride]（撤销后旧的自动回来）。
     */
    fun provide(key: String, instance: Any, override: Boolean = false): BnmDisposable {
        val handle = services.provideIn(realm, pluginId, key, instance, override)
        return onDispose("provide:" + key) { handle.dispose() }
    }

    /** 类型安全的提供入口：调用方直接传 [BnmServiceDefinition]，不必手写 key。 */
    fun <T : Any> provide(
        definition: BnmServiceDefinition<T>,
        instance: T,
        override: Boolean = false
    ): BnmDisposable = provide(definition.key, instance, override)

    /** 显式覆盖：顶掉同槽位的旧实现，撤销后旧实现恢复（对齐 Cordis 之外的"覆盖 + 恢复"选项）。 */
    fun provideOrOverride(key: String, instance: Any): BnmDisposable = provide(key, instance, override = true)

    fun <T : Any> provideOrOverride(
        definition: BnmServiceDefinition<T>,
        instance: T
    ): BnmDisposable = provide(definition, instance, override = true)

    /** 计算型服务（对标 `ctx.accessor`）：没有人显式提供时按需算。 */
    fun accessor(key: String, override: Boolean = false, reader: () -> Any?): BnmDisposable {
        val handle = services.accessor(realm, pluginId, key, override, reader)
        return onDispose("accessor:" + key) { handle.dispose() }
    }

    /**
     * 把 [source] 服务上的成员挂到 ctx 上（对标 `ctx.mixin(source, keys)`）。
     * Kotlin 没法真的长出方法，所以调的时候用 [call]：`ctx.call("setTimeout", 1000L)`。
     */
    fun mixin(source: String, keys: List<String>): BnmDisposable = mixin(source, keys.associateWith { it })

    fun mixin(source: String, keys: Map<String, String>): BnmDisposable {
        val registered = ArrayList<String>(keys.size)
        keys.forEach { (alias, member) ->
            mixins[alias] = {
                val service = get(source)
                if (service == null) null else BnmMixedMethod(service, member)
            }
            registered += alias
        }
        return onDispose("mixin:" + source) { registered.forEach { alias -> mixins.remove(alias) } }
    }

    /** 调一个 mixin 挂上来的成员。 */
    fun call(alias: String, vararg args: Any?): Any? {
        val target = mixins[alias]?.let { reader -> runCatching { reader() }.getOrNull() }
        if (target !is BnmMixedMethod) throw IllegalStateException("没有 mixin 过成员：" + alias)
        return target.call(*args)
    }

    /** 自省：mixin 挂上来了哪些名字。 */
    fun mixinNames(): List<String> = mixins.keys.toList()

    // ── 旧写法保留兼容 ─────────────────────────────────────────────────────

    fun <T : Any> service(key: String): T? = get(key) as? T

    fun <T : Any> service(definition: BnmServiceDefinition<T>): T? =
        get(definition.key) as? T

    /** 取服务，缺了就抛 —— 让"依赖缺失"当场暴露，而不是静默降级。 */
    fun <T : Any> require(key: String): T =
        get(key) as? T ?: throw IllegalStateException("缺少服务：" + key)

    fun <T : Any> require(definition: BnmServiceDefinition<T>): T =
        get(definition.key) as? T ?: throw IllegalStateException(
            "缺少服务：" + definition.key + "（apiVersion=" + definition.apiVersion + "）"
        )

    fun hasService(key: String): Boolean = mixins.containsKey(key) || services.hasIn(realm, key)

    fun hasService(definition: BnmServiceDefinition<*>): Boolean = hasService(definition.key)

    fun serviceKeys(): List<String> = services.keysIn(realm)

    // ── 派生（A3 / A4 / A5） ────────────────────────────────────────────────

    /** 派生子上下文（对标 `ctx.extend()`）：同样的东西，换一个副作用作用域 / 域 / 配置层。 */
    open fun extend(
        realm: BnmRealm = this.realm,
        intercepts: Map<String, JSONObject> = this.intercepts
    ): BnmContext = deriveChild(effects, realm, intercepts)

    /** 按服务名分域（对标 `ctx.isolate(name, label?)`）：只隔离这一个名字，其它照旧往上找。 */
    open fun isolate(name: String, label: String? = null): BnmContext =
        deriveChild(effects, BnmRealm("isolate(" + name + ")", realm, name, label ?: name), intercepts)

    /** 叠一层配置拦截（对标 `ctx.intercept(name, config)`）；返回派生 ctx，不产生副作用。 */
    open fun intercept(name: String, config: JSONObject): BnmContext =
        deriveChild(effects, realm, LinkedHashMap(this.intercepts).apply { put(name, config) })

    /**
     * 配置解析（对标 Cordis `Service.resolveConfig()`）：
     * 优先级 = 内层拦截 > … > 外层拦截 > [base]（插件自己的配置最低）。
     * 合并方式与 Cordis 的默认 `mergeIntercept` 一致：浅合并（后者覆盖前者）。
     */
    open fun resolveConfig(name: String, base: JSONObject = config): JSONObject {
        val layers = ArrayList<JSONObject>()
        var cursor: BnmContext? = this
        while (cursor != null) {
            cursor.intercepts[name]?.let { layers.add(0, it) }
            cursor = cursor.parent
        }
        val merged = JSONObject()
        assignInto(merged, base)
        layers.forEach { assignInto(merged, it) }
        return merged
    }

    /** 造一个"同插件、不同副作用作用域"的子上下文（[inject] / [registry] 用）。 */
    open fun deriveChild(
        scope: BnmEffectScope,
        realm: BnmRealm = this.realm,
        intercepts: Map<String, JSONObject> = this.intercepts,
        parent: BnmContext? = this
    ): BnmContext =
        BnmContext(pluginId, manifest, hostContext, config, services, events, scope, logSink, realm, parent, intercepts)

    // ── 依赖驱动（A9 / A10） ────────────────────────────────────────────────

    /**
     * 声明依赖并驱动激活。
     *
     * 当 [keys] 里的服务全部就绪时执行 [block]；任一服务消失时，
     * **先撤销上一次 block 注册的东西**，等服务回来再重新执行。
     * 因此加载顺序由"服务依赖"决定，而不是靠手写启动次序。
     */
    fun inject(vararg keys: String, block: (BnmContext) -> Unit): BnmDisposable {
        val injector = BnmInjector(services, realm)
        return effects.track(
            "inject:" + keys.joinToString(","),
            injector.activate(keys.toList()) { scope ->
                try {
                    block(deriveChild(scope))
                } catch (error: Throwable) {
                    log("inject 激活失败 " + keys.joinToString() + "：" + (error.message ?: error.javaClass.simpleName))
                }
            }
        )
    }

    /** [inject] 的别名（对标 `ctx.using(deps, cb)`）。 */
    fun using(vararg keys: String, block: (BnmContext) -> Unit): BnmDisposable = inject(*keys, block = block)

    // ── 子插件（A11） ───────────────────────────────────────────────────────

    /** 运行时挂一个子插件（对标 `ctx.plugin(plugin, config)`），返回它的 fiber。 */
    fun plugin(plugin: Any, config: JSONObject = JSONObject(), label: String? = null): BnmFiber =
        registry.plugin(plugin, config, label, this)

    // ── 事件（A12 / A13） ───────────────────────────────────────────────────

    /** 订阅事件（广播模式）。 */
    fun on(event: String, handler: (Any?) -> Unit): BnmDisposable =
        effect("on:" + event) { events.on(pluginId, event, handler) }

    /** 只收一次（对标 `ctx.once`）。 */
    fun once(event: String, handler: (Any?) -> Unit): BnmDisposable {
        lateinit var handle: BnmDisposable
        handle = on(event) { payload ->
            runCatching { handle.dispose() }
            handler(payload)
        }
        return handle
    }

    /** 订阅事件（抢占模式：第一个返回非空的说了算）。 */
    fun onBail(event: String, prepend: Boolean = false, handler: (Any?) -> Any?): BnmDisposable =
        effect("bail:" + event) { events.onBail(pluginId, event, prepend, handler) }

    /** 订阅事件（环绕模式：可包住下一个监听器的结果）。 */
    fun onWaterfall(
        event: String,
        prepend: Boolean = false,
        handler: (Any?, (Any?) -> Any?) -> Any?
    ): BnmDisposable = effect("waterfall:" + event) { events.onWaterfall(pluginId, event, prepend, handler) }

    /** 订阅事件（串行模式：按顺序等待，可取返回值）。 */
    fun onSerial(event: String, handler: suspend (Any?) -> Any?): BnmDisposable =
        effect("serial:" + event) { events.onSerial(pluginId, event, handler) }

    /** 订阅事件（并行模式：全部并发，等齐）。 */
    fun onParallel(event: String, handler: suspend (Any?) -> Unit): BnmDisposable =
        effect("parallel:" + event) { events.onParallel(pluginId, event, handler) }

    // ── 定时器 / 日志（A14 / A15） ──────────────────────────────────────────

    /** 定时器（对标 `ctx.timer`）：interval / timeout / throttle / debounce，卸载自动取消。 */
    val timer: BnmTimer by lazy { BnmTimer(effects) }

    /** 本插件的日志出口（对标 `ctx.logger`）。 */
    val logger: BnmLogger by lazy { BnmLogger(pluginId, logSink) }

    /** 具名日志出口：一个插件里可以分来源（`ctx.logger("bct")`）。 */
    fun logger(name: String): BnmLogger = synchronized(loggers) {
        loggers.getOrPut(name) { BnmLogger(name, logSink) }
    }

    // ── 配置读取（中英键兼容，小白改 JSON 就能用） ────────────────────────

    fun configString(vararg keys: String): String {
        keys.forEach { key -> if (config.has(key)) return config.optString(key, "") }
        return ""
    }

    fun configStringOr(default: String, vararg keys: String): String =
        configString(*keys).ifBlank { default }

    fun configBool(default: Boolean, vararg keys: String): Boolean {
        keys.forEach { key -> if (config.has(key)) return config.optBoolean(key, default) }
        return default
    }

    fun configInt(default: Int, vararg keys: String): Int {
        keys.forEach { key -> if (config.has(key)) return config.optInt(key, default) }
        return default
    }
}

/** 浅合并（对标 Cordis 默认的 `mergeIntercept`：`Object.assign({}, ...values)`）。 */
internal fun assignInto(target: JSONObject, source: JSONObject) {
    source.keys().forEach { key -> target.put(key, source.get(key)) }
}
