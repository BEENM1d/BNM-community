package com.beenm.bnm.core.kernel

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** 事件的五种分发模式（对标 Cordis；模式是事件公开契约的一部分）。 */
enum class BnmEventMode(val label: String) {
    EMIT("广播·不等待·无返回"),
    BAIL("抢占·首个非空即停"),
    WATERFALL("环绕·可改写结果"),
    SERIAL("串行·按注册顺序等待"),
    PARALLEL("并行·等待全部")
}

/**
 * 事件总线：插件之间**松耦合通信**的唯一通道。
 *
 * 五种分发模式各有各的用途：
 *   - [emit]      广播通知，谁都不返回（"发生了什么"）
 *   - [bail]      第一个给出非空结果的监听器说了算（"谁负责"）
 *   - [waterfall] 环绕中间件，可包住下一个监听器的结果（"改一改"）
 *   - [serial]    按顺序逐个等待，可拿返回值（"排队处理"）
 *   - [parallel]  并发跑全部，等齐（"大家一起干"）
 *
 * 订阅返回句柄，撤销即退订 —— 插件卸载不会留下野监听器。
 */
open class BnmEventBus {
    private class Sub<T>(
        val ownerId: String,
        val event: String,
        val seq: Long,
        val prepend: Boolean,
        val handler: T
    )

    private val lock = Any()
    private var seq = 0L

    /** 事件 → 模式登记表（对标 Cordis：一个事件只有一种分发模式，是公开契约的一部分）。 */
    private val declared = LinkedHashMap<String, BnmEventMode>()

    private val emitSubs = CopyOnWriteArrayList<Sub<(Any?) -> Unit>>()
    private val bailSubs = CopyOnWriteArrayList<Sub<(Any?) -> Any?>>()
    private val waterfallSubs = CopyOnWriteArrayList<Sub<(Any?, (Any?) -> Any?) -> Any?>>()
    private val serialSubs = CopyOnWriteArrayList<Sub<suspend (Any?) -> Any?>>()
    private val parallelSubs = CopyOnWriteArrayList<Sub<suspend (Any?) -> Unit>>()

    /** 诊断观察者：只负责看事件流过，不参与分发、不改变返回结果。 */
    private val observers = CopyOnWriteArrayList<(String, Any?, BnmEventMode) -> Unit>()

    private fun nextSeq(): Long = synchronized(lock) { ++seq }

    private fun <T> ordered(list: List<Sub<T>>): List<Sub<T>> =
        list.sortedWith(compareBy({ if (it.prepend) 0 else 1 }, { it.seq }))

    // ── 订阅 ───────────────────────────────────────────────────────────────

    fun on(ownerId: String, event: String, handler: (Any?) -> Unit): BnmDisposable =
        register(emitSubs, Sub(ownerId, event, nextSeq(), false, handler), BnmEventMode.EMIT)

    fun onBail(ownerId: String, event: String, prepend: Boolean = false, handler: (Any?) -> Any?): BnmDisposable =
        register(bailSubs, Sub(ownerId, event, nextSeq(), prepend, handler), BnmEventMode.BAIL)

    fun onWaterfall(
        ownerId: String,
        event: String,
        prepend: Boolean = false,
        handler: (Any?, (Any?) -> Any?) -> Any?
    ): BnmDisposable =
        register(waterfallSubs, Sub(ownerId, event, nextSeq(), prepend, handler), BnmEventMode.WATERFALL)

    fun onSerial(ownerId: String, event: String, handler: suspend (Any?) -> Any?): BnmDisposable =
        register(serialSubs, Sub(ownerId, event, nextSeq(), false, handler), BnmEventMode.SERIAL)

    fun onParallel(ownerId: String, event: String, handler: suspend (Any?) -> Unit): BnmDisposable =
        register(parallelSubs, Sub(ownerId, event, nextSeq(), false, handler), BnmEventMode.PARALLEL)

    private fun <T> register(
        list: CopyOnWriteArrayList<Sub<T>>,
        sub: Sub<T>,
        mode: BnmEventMode
    ): BnmDisposable {
        declare(sub.event, mode)
        list += sub
        return disposableOf { list.remove(sub) }
    }

    // ── 模式登记（A13：一个事件只有一种分发模式） ────────────────────────────

    /** 声明一个事件的模式；重复声明同模式没事，模式冲突直接抛（这是写错了，不该静默）。 */
    fun declare(event: String, mode: BnmEventMode) {
        val existing = synchronized(lock) {
            val previous = declared[event]
            if (previous == null) declared[event] = mode
            previous
        }
        if (existing != null && existing != mode) {
            throw IllegalStateException(
                "事件「" + event + "」已经声明为「" + existing.label + "」，不能再用「" + mode.label + "」分发/订阅"
            )
        }
    }

    /** 自省：事件声明的模式。 */
    fun modeOf(event: String): BnmEventMode? = synchronized(lock) { declared[event] }

    /** 自省：全部声明。 */
    fun declarations(): Map<String, BnmEventMode> = synchronized(lock) { LinkedHashMap(declared) }

    // ── 分发 ───────────────────────────────────────────────────────────────

    /** 广播；不等待、无返回。 */
    fun emit(event: String, payload: Any? = null) {
        declare(event, BnmEventMode.EMIT)
        notifyObservers(event, payload, BnmEventMode.EMIT)
        ordered(emitSubs.filter { it.event == event }).forEach { runCatching { it.handler(payload) } }
    }

    /** 抢占：按顺序问，第一个返回非 null 的说了算。 */
    fun bail(event: String, payload: Any? = null): Any? {
        declare(event, BnmEventMode.BAIL)
        notifyObservers(event, payload, BnmEventMode.BAIL)
        ordered(bailSubs.filter { it.event == event }).forEach { sub ->
            val result = runCatching { sub.handler(payload) }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    /**
     * 环绕中间件：每个监听器拿到 (值, next)，调用 next(值) 交给下一个，
     * 不调 next 就直接短路（单点决策）。
     */
    fun waterfall(event: String, value: Any?, fallback: (Any?) -> Any?): Any? {
        declare(event, BnmEventMode.WATERFALL)
        notifyObservers(event, value, BnmEventMode.WATERFALL)
        val chain = ordered(waterfallSubs.filter { it.event == event })
        fun step(index: Int, current: Any?): Any? {
            if (index >= chain.size) return fallback(current)
            val sub = chain[index]
            return runCatching { sub.handler(current) { next -> step(index + 1, next) } }
                .getOrElse { step(index + 1, current) }
        }
        return step(0, value)
    }

    /** 串行：按顺序逐个等待，返回最后一个非空结果。 */
    suspend fun serial(event: String, payload: Any? = null): Any? {
        declare(event, BnmEventMode.SERIAL)
        notifyObservers(event, payload, BnmEventMode.SERIAL)
        var last: Any? = null
        ordered(serialSubs.filter { it.event == event }).forEach { sub ->
            val result = try {
                sub.handler(payload)
            } catch (error: Throwable) {
                null
            }
            if (result != null) last = result
        }
        return last
    }

    /** 并行：全部同时跑，等齐。 */
    suspend fun parallel(event: String, payload: Any? = null) {
        declare(event, BnmEventMode.PARALLEL)
        notifyObservers(event, payload, BnmEventMode.PARALLEL)
        val subs = ordered(parallelSubs.filter { it.event == event })
        if (subs.isEmpty()) return
        coroutineScope {
            subs.forEach { sub ->
                launch {
                    try {
                        sub.handler(payload)
                    } catch (error: Throwable) {
                        // 单个监听器失败不影响其它监听器
                    }
                }
            }
        }
    }

    // ── 生命周期 / 自省 ────────────────────────────────────────────────────

    /**
     * 诊断观察者（C1）：每个事件的五种分发都会回调一次。
     * 观察者异常被吞掉，绝不影响真实监听器；[clear] 不会清观察者（热重载后日志仍连续）。
     */
    fun observeAll(observer: (String, Any?, BnmEventMode) -> Unit): BnmDisposable {
        observers += observer
        return disposableOf { observers -= observer }
    }

    private fun notifyObservers(event: String, payload: Any?, mode: BnmEventMode) {
        if (observers.isEmpty()) return
        observers.toList().forEach { observer -> runCatching { observer(event, payload, mode) } }
    }

    fun removeOwner(ownerId: String) {
        emitSubs.removeAll { it.ownerId == ownerId }
        bailSubs.removeAll { it.ownerId == ownerId }
        waterfallSubs.removeAll { it.ownerId == ownerId }
        serialSubs.removeAll { it.ownerId == ownerId }
        parallelSubs.removeAll { it.ownerId == ownerId }
    }

    fun clear() {
        synchronized(lock) { declared.clear() }
        emitSubs.clear()
        bailSubs.clear()
        waterfallSubs.clear()
        serialSubs.clear()
        parallelSubs.clear()
    }

    /** 当前有哪些事件、各有多少监听器 —— 供 dump-config 自省。 */
    fun snapshot(): List<Triple<String, BnmEventMode, Int>> {
        val out = LinkedHashMap<Pair<String, BnmEventMode>, Int>()
        fun count(mode: BnmEventMode, events: List<String>) {
            events.forEach { out[it to mode] = (out[it to mode] ?: 0) + 1 }
        }
        count(BnmEventMode.EMIT, emitSubs.map { it.event })
        count(BnmEventMode.BAIL, bailSubs.map { it.event })
        count(BnmEventMode.WATERFALL, waterfallSubs.map { it.event })
        count(BnmEventMode.SERIAL, serialSubs.map { it.event })
        count(BnmEventMode.PARALLEL, parallelSubs.map { it.event })
        return out.map { (key, value) -> Triple(key.first, key.second, value) }
            .sortedWith(compareBy({ it.first }, { it.second.ordinal }))
    }
}
