package com.beenm.bnm.core.kernel

import kotlin.reflect.KClass
import org.json.JSONObject

/**
 * 插件注册表（对标 Cordis `RegistryService`）：内核里"插件三形态 + 依赖驱动激活"。
 *
 * 三形态（对标 `Plugin.Function / Plugin.Constructor / Plugin.Object`）：
 *   - 函数：`(ctx, config) -> Unit`（Kotlin lambda / 方法引用）
 *   - 类：构造 `(ctx, config)` 或 `(ctx)` 的类
 *   - 对象：带 `apply(ctx, config)` 的对象
 *   另外给了一个不靠反射的显式形态 [BnmSubPlugin]（给外部 DEX / 声明式插件用）。
 *
 * `Inject.resolve` 的等价物是 [BnmSubPlugin.inject]：声明了的服务**到齐才激活**，
 * 服务走了就挂起（撤销它注册过的一切），服务回来再激活；承载它的是 [BnmFiber]。
 * 因此"谁先谁后"由依赖决定，而不是靠手写启动次序（对标 Cordis 的 fiber epoch/refresh）。
 *
 * 所有子插件都挂在父 ctx 的 fiber 上：父插件卸载 → 子插件跟着卸载（DisposableList 嵌套）。
 */
class BnmRegistryService(private val ctx: BnmContext) {

    /** 显式形态：不靠反射，直接给内核一段 `(ctx, config)` 回调。 */
    class BnmSubPlugin(
        val body: (BnmContext, JSONObject) -> Unit,
        val name: String? = null,
        val inject: List<String> = emptyList(),
        val schema: BnmConfigSchema? = null
    ) {
        override fun toString(): String = "subplugin(" + (name ?: "anonymous") + ")"
    }

    private class Runtime(
        val key: Any,
        val name: String?,
        val inject: List<String>,
        val body: (BnmContext, JSONObject) -> Unit,
        val schema: BnmConfigSchema?
    ) {
        val fibers = ArrayList<BnmFiber>()
    }

    private class Resolved(
        val key: Any,
        val name: String?,
        val inject: List<String>,
        val body: (BnmContext, JSONObject) -> Unit,
        val schema: BnmConfigSchema?
    )

    private val runtimes = LinkedHashMap<Any, Runtime>()
    private var counter = 0

    val size: Int get() = synchronized(this) { runtimes.size }

    /** 注册表计数器（对标 `registry.counter`）：每挂一次插件 +1。 */
    val counterValue: Int get() = synchronized(this) { counter }

    // ── 查询 / 注销 ────────────────────────────────────────────────────────

    fun get(plugin: Any): BnmFiber? =
        resolveKey(plugin)?.let { key -> synchronized(this) { runtimes[key]?.fibers?.lastOrNull() } }

    fun has(plugin: Any): Boolean = resolveKey(plugin)?.let { synchronized(this) { runtimes.containsKey(it) } } ?: false

    fun keys(): List<Any> = synchronized(this) { runtimes.keys.toList() }

    fun values(): List<List<BnmFiber>> = synchronized(this) { runtimes.values.map { it.fibers.toList() } }

    fun entries(): List<Pair<Any, List<BnmFiber>>> = synchronized(this) {
        runtimes.entries.map { it.key to it.value.fibers.toList() }
    }

    fun forEach(callback: (List<BnmFiber>, Any) -> Unit) = synchronized(this) {
        runtimes.forEach { (key, runtime) -> callback(runtime.fibers.toList(), key) }
    }

    /** 注销一个插件：把它所有 fiber 卸载掉（对标 `registry.delete`）。 */
    fun delete(plugin: Any): Int {
        val key = resolveKey(plugin) ?: return 0
        val runtime = synchronized(this) { runtimes.remove(key) } ?: return 0
        runtime.fibers.forEach { fiber -> runCatching { fiber.unload() } }
        return runtime.fibers.size
    }

    fun clear() {
        val all = synchronized(this) {
            val copy = runtimes.values.toList()
            runtimes.clear()
            copy
        }
        all.forEach { runtime -> runtime.fibers.forEach { runCatching { it.unload() } } }
    }

    // ── 挂插件 ─────────────────────────────────────────────────────────────

    /** 对标 `ctx.inject(deps, callback)`。 */
    fun inject(
        inject: List<String>,
        name: String? = null,
        body: (BnmContext, JSONObject) -> Unit,
        base: BnmContext = ctx
    ): BnmFiber = plugin(BnmSubPlugin(body, name, inject), base = base)

    /**
     * 对标 `ctx.plugin(plugin, config)`：运行时挂一个子插件，返回它的 fiber。
     * 返回的 fiber 状态就是插件的状态（PENDING=等依赖 / ACTIVE=在跑 / DISPOSED=已卸载）。
     */
    fun plugin(
        plugin: Any,
        config: JSONObject = JSONObject(),
        label: String? = null,
        base: BnmContext = ctx
    ): BnmFiber {
        val resolved = resolve(plugin)
            ?: throw IllegalArgumentException(
                "不是合法插件：需要 (ctx, config) 函数 / (ctx[, config]) 构造类 / 带 apply(ctx, config) 的对象 / BnmSubPlugin"
            )
        val runtime = synchronized(this) {
            runtimes.getOrPut(resolved.key) {
                Runtime(resolved.key, resolved.name, resolved.inject, resolved.body, resolved.schema)
            }
        }
        val name = label ?: runtime.name ?: (base.pluginId + "#" + runtime.key.javaClass.simpleName)
        val fiber = BnmFiber(name)
        synchronized(this) {
            runtime.fibers += fiber
            counter++
        }

        val activate: () -> Unit = {
            fiber.reload {
                // 配置校验不过就不跑（对标 Cordis：配置错误 = 这个插件起不来），错误写进 fiber
                val problems = runtime.schema?.validate(config).orEmpty()
                if (problems.isNotEmpty()) {
                    throw IllegalStateException("配置校验失败：" + problems.joinToString("；"))
                }
                val prepared = runtime.schema?.applyDefaults(config) ?: config
                runtime.body(base.deriveChild(fiber, base.realm), prepared)
            }
        }

        val watcher: BnmDisposable = if (runtime.inject.isEmpty()) {
            activate()
            BNM_NOOP
        } else {
            base.services.watchIn(base.realm, runtime.inject) { ready ->
                if (ready) {
                    if (!fiber.isActive) activate()
                } else if (fiber.isActive || fiber.state == BnmFiberState.LOADING) {
                    fiber.unload()
                    fiber.markPending()
                }
            }
        }

        base.effects.track(
            "plugin:" + name,
            compositeDisposable(watcher, disposableOf { fiber.unload() })
        )
        return fiber
    }

    // ── 三形态解析 ─────────────────────────────────────────────────────────

    private fun resolve(plugin: Any): Resolved? {
        if (plugin is BnmSubPlugin) {
            return Resolved(plugin, plugin.name, plugin.inject, plugin.body, plugin.schema)
        }
        if (plugin is KClass<*>) {
            val body = constructBody(plugin) ?: return null
            return Resolved(plugin, plugin.simpleName, injectOf(plugin), body, schemaOf(plugin))
        }
        if (plugin is Function2<*, *, *>) {
            @Suppress("UNCHECKED_CAST")
            val call = plugin as Function2<BnmContext, JSONObject, Any?>
            return Resolved(plugin, null, injectOf(plugin), { child, config -> call.invoke(child, config) }, schemaOf(plugin))
        }
        val applyMethod = plugin.javaClass.methods.firstOrNull { it.name == "apply" && it.parameterCount >= 1 }
            ?: return null
        return Resolved(plugin.javaClass, plugin.javaClass.simpleName, injectOf(plugin), { child, config ->
            applyMethod.isAccessible = true
            when (applyMethod.parameterCount) {
                1 -> applyMethod.invoke(plugin, child)
                else -> applyMethod.invoke(plugin, child, config)
            }
        }, BnmConfigSchema.fromPlugin(plugin))
    }

    private fun resolveKey(plugin: Any): Any? = when (plugin) {
        is KClass<*> -> plugin
        is Function2<*, *, *> -> plugin
        is BnmSubPlugin -> plugin
        else -> if (plugin.javaClass.methods.any { it.name == "apply" && it.parameterCount >= 1 }) plugin.javaClass else null
    }

    /** 类形态：找能把 (ctx, config) 喂进去的构造函数。 */
    private fun constructBody(cls: KClass<*>): ((BnmContext, JSONObject) -> Unit)? {
        val java = cls.java
        runCatching {
            val two = java.getDeclaredConstructor(BnmContext::class.java, JSONObject::class.java)
            two.isAccessible = true
            return { child: BnmContext, config: JSONObject -> two.newInstance(child, config) }
        }
        runCatching {
            val one = java.getDeclaredConstructor(BnmContext::class.java)
            one.isAccessible = true
            return { child: BnmContext, _: JSONObject -> one.newInstance(child) }
        }
        runCatching {
            val none = java.getDeclaredConstructor()
            none.isAccessible = true
            return { _: BnmContext, _: JSONObject -> none.newInstance() }
        }
        return null
    }

    /** 读插件上的 `Config` / `schema` 静态声明（对标 Cordis 的 `Plugin.Config`）。 */
    private fun schemaOf(plugin: Any): BnmConfigSchema? = BnmConfigSchema.fromPlugin(plugin)

    /** `Inject.resolve` 的等价物：读插件上的 `inject` 静态声明（List 或 Map 的键）。 */
    private fun injectOf(plugin: Any): List<String> {
        if (plugin is BnmSubPlugin) return plugin.inject
        val holder: Any? = when (plugin) {
            is KClass<*> -> null
            is Function2<*, *, *> -> null
            else -> plugin
        }
        val owner = holder?.javaClass ?: return emptyList()
        // Kotlin 的静态声明可能长在 object 上，也可能长在 companion object 上（JvmStatic / JvmField）
        val types = ArrayList<Class<*>>()
        generateSequence(owner) { it.superclass }.forEach { type ->
            types += type
            runCatching { type.getDeclaredField("Companion") }.getOrNull()?.type?.let { types += it }
        }
        val field = types
            .mapNotNull { type -> runCatching { type.getDeclaredField("inject") }.getOrNull() }
            .firstOrNull() ?: return emptyList()
        field.isAccessible = true
        val value = runCatching {
            if (java.lang.reflect.Modifier.isStatic(field.modifiers)) field.get(null) else field.get(plugin)
        }.getOrNull()
        return when (value) {
            is List<*> -> value.mapNotNull { it as? String }
            is Map<*, *> -> value.keys.mapNotNull { it as? String }
            else -> emptyList()
        }
    }
}
