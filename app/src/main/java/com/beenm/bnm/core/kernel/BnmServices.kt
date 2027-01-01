package com.beenm.bnm.core.kernel

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 服务仓库（对标 Cordis 的 `ctx.reflect` + `ctx.registry` 里的 store）。
 *
 * 插件之间只通过 **key** 找服务，不 import 具体实现 —— 因此"换一个提供方就换掉整个能力"。
 * 注册服务是副作用：句柄被撤销时服务自动移出仓库，并通知所有等待者（依赖驱动加载）。
 *
 * 三件事与 Cordis 逐一对应：
 *   - **isolate（对标 `ctx.isolate`）**：实现按"槽位(symbol)"存放，槽位由 [BnmRealm] 链决定，
 *     同名服务在不同域里可以是不同实现；查找顺序 = 本域 → 父域 → 根域；
 *   - **accessor（对标 `ctx.accessor`）**：没人显式提供时，按需算一个出来（计算型服务）；
 *   - **watch（对标 Fiber 的 inject 刷新）**：依赖齐全 → 激活，依赖消失 → 挂起。
 */
open class BnmServices {

    private class Entry(val providerId: String, val name: String, var instance: Any)

    private class Accessor(val providerId: String, val realm: BnmRealm, val reader: () -> Any?)

    private class Watcher(
        val id: Long,
        val realm: BnmRealm,
        val keys: List<String>,
        val listener: (Boolean) -> Unit
    ) {
        var last: Boolean? = null
    }

    private val lock = Any()

    /** 实现槽位(symbol) → 注册项 */
    private val store = LinkedHashMap<String, Entry>()

    /** 服务名 → 计算型实现（对标 ctx.accessor） */
    private val accessors = LinkedHashMap<String, Accessor>()

    private val watchers = CopyOnWriteArrayList<Watcher>()
    private var watcherSeq = 0L

    /**
     * 提供方是否处于 ACTIVE（对标 Cordis `_getImpl(name, strict)` 里的 fiber 状态判断）。
     * 宿主启动时把它接到插件状态机上；没接时一律视为就绪（单测就是这样）。
     */
    @Volatile
    var providerActiveProbe: (String) -> Boolean = { true }

    // ── 槽位解析（对标 Cordis 的 isolate 原型链） ───────────────────────────

    /** 某个 ctx（用 realm 表示）上看 key，落在哪个槽位上。 */
    fun symbolOf(realm: BnmRealm, key: String): String {
        realm.chain().forEach { r ->
            if (r.isolateName == key) return isolateSymbol(key, r.isolateLabel ?: r.name)
        }
        return defaultSymbol(key)
    }

    private fun isolateSymbol(key: String, label: String): String = "iso:" + label + ":" + key

    private fun defaultSymbol(key: String): String = "svc:" + key

    // ── 注册 / 取用 ────────────────────────────────────────────────────────

    /**
     * 注册一项服务到根域（对标 `ctx.provide`）。
     * 槽位已被别人占了就**直接抛错**（对齐 Cordis "service has been registered"）；
     * 确实要顶掉旧的请显式 [override] = true，撤销后旧实现会恢复。
     */
    fun provide(providerId: String, key: String, instance: Any, override: Boolean = false): BnmDisposable =
        provideIn(BnmRealm.ROOT, providerId, key, instance, override)

    /** 注册一项服务到指定域。 */
    fun provideIn(
        realm: BnmRealm,
        providerId: String,
        key: String,
        instance: Any,
        override: Boolean = false
    ): BnmDisposable {
        val symbol = symbolOf(realm, key)
        val previous: Entry?
        synchronized(lock) {
            val existing = store[symbol]
            if (existing != null && !override) {
                throw IllegalStateException(
                    "服务 \"" + key + "\" 已经被 " + existing.providerId + " 注册过（槽位 " + symbol +
                        "）；要顶掉它请显式 override"
                )
            }
            previous = existing
            store[symbol] = Entry(providerId, key, instance)
        }
        notifyWatchers(key)
        return disposableOf {
            var changed = false
            synchronized(lock) {
                val current = store[symbol]
                if (current != null && current.instance === instance) {
                    if (previous != null) store[symbol] = previous else store.remove(symbol)
                    changed = true
                }
            }
            if (changed) notifyWatchers(key)
        }
    }

    /** 计算型服务（对标 ctx.accessor）：没人显式提供时按需算一个出来。 */
    fun accessor(
        realm: BnmRealm,
        providerId: String,
        key: String,
        override: Boolean = false,
        reader: () -> Any?
    ): BnmDisposable {
        synchronized(lock) {
            val existing = accessors[key]
            if (existing != null && existing.reader !== reader && !override) {
                throw IllegalStateException(
                    "计算型服务 \"" + key + "\" 已经被 " + existing.providerId + " 声明过；要顶掉它请显式 override"
                )
            }
            accessors[key] = Accessor(providerId, realm, reader)
        }
        notifyWatchers(key)
        return disposableOf {
            val removed = synchronized(lock) {
                val current = accessors[key]
                if (current != null && current.reader === reader) {
                    accessors.remove(key)
                    true
                } else {
                    false
                }
            }
            if (removed) notifyWatchers(key)
        }
    }

    fun get(key: String): Any? = getIn(BnmRealm.ROOT, key)

    fun getIn(realm: BnmRealm, key: String): Any? {
        val symbol = symbolOf(realm, key)
        synchronized(lock) { store[symbol]?.instance }?.let { return it }
        val accessor = synchronized(lock) { accessors[key] } ?: return null
        return runCatching { accessor.reader() }.getOrNull()
    }

    /**
     * 严格读：只有提供方处于 ACTIVE 才算数（对标 `reflect.get(name, strict = true)`）。
     * 提供方还在加载 / 已经卸载时返回 null，等待者会因此重新挂起。
     */
    fun getActive(realm: BnmRealm, key: String): Any? {
        val symbol = symbolOf(realm, key)
        val entry = synchronized(lock) { store[symbol] }
        if (entry != null) {
            return if (runCatching { providerActiveProbe(entry.providerId) }.getOrDefault(true)) entry.instance else null
        }
        val accessor = synchronized(lock) { accessors[key] } ?: return null
        return runCatching { accessor.reader() }.getOrNull()
    }

    fun <T : Any> getAs(key: String): T? = get(key) as? T

    fun <T : Any> getInAs(realm: BnmRealm, key: String): T? = getIn(realm, key) as? T

    /** 取服务，缺了就抛 —— 让"依赖缺失"当场暴露，而不是静默降级。 */
    fun <T : Any> require(key: String): T =
        getAs<T>(key) ?: throw IllegalStateException("缺少服务：" + key)

    fun has(key: String): Boolean = hasIn(BnmRealm.ROOT, key)

    fun hasIn(realm: BnmRealm, key: String): Boolean {
        val symbol = symbolOf(realm, key)
        if (synchronized(lock) { store.containsKey(symbol) }) return true
        return synchronized(lock) { accessors.containsKey(key) }
    }

    /** 提供方 id；没有则 null。 */
    fun providerIn(realm: BnmRealm, key: String): String? =
        synchronized(lock) { store[symbolOf(realm, key)]?.providerId }

    fun providerOf(key: String): String? = providerIn(BnmRealm.ROOT, key)

    /**
     * 就地替换本 ctx 自己提供的那项服务的值（对标 `ctx.set`）。
     * 不是新注册、不产生新副作用；返回是否替换成功。
     */
    fun setIn(realm: BnmRealm, key: String, instance: Any): Boolean {
        val symbol = symbolOf(realm, key)
        synchronized(lock) {
            val entry = store[symbol] ?: return false
            entry.instance = instance
            return true
        }
    }

    fun keys(): List<String> = keysIn(BnmRealm.ROOT)

    /** 从某个域能看见的服务名。 */
    fun keysIn(realm: BnmRealm): List<String> {
        val names = synchronized(lock) {
            (store.values.map { it.name } + accessors.keys).distinct()
        }
        return names.filter { hasIn(realm, it) }
    }

    /** 自省：当前所有槽位（槽位, 服务名, 提供方, 实现类）。 */
    fun symbols(): List<List<String>> = synchronized(lock) {
        store.entries.map { (symbol, entry) ->
            listOf(symbol, entry.name, entry.providerId, entry.instance.javaClass.simpleName)
        }
    }

    /** 自省：根域上的服务（服务名, 提供方, 实现类）—— 旧格式，保留兼容。 */
    fun snapshot(): List<Triple<String, String, String>> = synchronized(lock) {
        store.entries
            .filter { it.key.startsWith("svc:") }
            .map { Triple(it.value.name, it.value.providerId, it.value.instance.javaClass.simpleName) }
    }

    /** 撤销某个提供方注册过的一切（服务 + 计算型）。 */
    fun removeByProvider(providerId: String): Int {
        val victims = ArrayList<String>()
        synchronized(lock) {
            store.entries.filter { it.value.providerId == providerId }.forEach { (symbol, entry) ->
                store.remove(symbol)
                victims += entry.name
            }
            accessors.entries.filter { it.value.providerId == providerId }.forEach { (key, _) ->
                accessors.remove(key)
                victims += key
            }
        }
        victims.distinct().forEach { notifyWatchers(it) }
        return victims.size
    }

    fun clear() {
        synchronized(lock) {
            store.clear()
            accessors.clear()
        }
        watchers.clear()
        watcherSeq = 0L
    }

    // ── 依赖驱动 ────────────────────────────────────────────────────────────

    /**
     * 依赖驱动：监听一组 key 是否全部就绪。
     * 注册时若已就绪会**立即**回调一次；之后每次增减都会回调（状态没变则不重复回调）。
     */
    fun watch(keys: List<String>, listener: (Boolean) -> Unit): BnmDisposable =
        watchIn(BnmRealm.ROOT, keys, listener)

    fun watchIn(realm: BnmRealm, keys: List<String>, listener: (Boolean) -> Unit): BnmDisposable {
        val watcher = Watcher(++watcherSeq, realm, keys.toList(), listener)
        watchers += watcher
        val ready = keys.all { hasIn(realm, it) }
        watcher.last = ready
        if (ready) runCatching { listener(true) }
        return disposableOf { watchers.remove(watcher) }
    }

    private fun notifyWatchers(changedKey: String) {
        if (watchers.isEmpty()) return
        watchers.toList().forEach { watcher ->
            if (changedKey !in watcher.keys) return@forEach
            val ready = watcher.keys.all { hasIn(watcher.realm, it) }
            if (watcher.last == ready) return@forEach
            watcher.last = ready
            runCatching { watcher.listener(ready) }
        }
    }
}
