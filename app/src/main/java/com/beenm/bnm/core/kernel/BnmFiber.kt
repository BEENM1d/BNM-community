package com.beenm.bnm.core.kernel

/** 纤维状态：对标 Cordis 的 `FiberState`（PENDING → LOADING → ACTIVE → UNLOADING → DISPOSED，失败进 FAILED）。 */
enum class BnmFiberState(val label: String) {
    PENDING("待加载"),
    LOADING("加载中"),
    ACTIVE("已激活"),
    UNLOADING("卸载中"),
    DISPOSED("已卸载"),
    FAILED("加载失败")
}

/**
 * Fiber：**一个已装载插件实例的物理载体**（对标 Cordis `vendor/cordis/src/fiber.ts`）。
 *
 * 职责与 Cordis 一致：
 *   - 持有这个插件注册过的全部可逆副作用（DisposableList）；
 *   - 维护生命周期状态机 `PENDING → LOADING → ACTIVE → DISPOSED`（失败进 FAILED）；
 *   - 卸载时**逆序** unwind，单个失败不影响其余；
 *   - [reload] 做 HMR：清掉旧副作用再重跑装载块，不重启进程。
 *
 * 旧名 [BnmEffectScope] 现在就是本类（typealias），历史调用点不用改。
 */
class BnmFiber(val ownerId: String) {

    private data class Item(val label: String, val disposable: BnmDisposable)

    private val stack = ArrayDeque<Item>()

    @Volatile
    var state: BnmFiberState = BnmFiberState.PENDING
        private set

    @Volatile
    var lastError: String? = null
        private set

    // ── 状态机 ──────────────────────────────────────────────────────────────

    @Synchronized
    fun markLoading() {
        state = BnmFiberState.LOADING
    }

    /** 回到"等依赖"的待加载态（inject 挂起时用，对标 Cordis 的 PENDING）。 */
    @Synchronized
    fun markPending() {
        state = BnmFiberState.PENDING
    }

    @Synchronized
    fun markActive() {
        state = BnmFiberState.ACTIVE
        lastError = null
    }

    @Synchronized
    fun markFailed(message: String?) {
        state = BnmFiberState.FAILED
        lastError = message
    }

    @Synchronized
    fun markUnloading() {
        state = BnmFiberState.UNLOADING
    }

    @Synchronized
    fun markDisposed() {
        state = BnmFiberState.DISPOSED
    }

    val isActive: Boolean get() = state == BnmFiberState.ACTIVE

    // ── 副作用清单 ──────────────────────────────────────────────────────────

    @Synchronized
    fun track(label: String, disposable: BnmDisposable): BnmDisposable {
        stack.addLast(Item(label, disposable))
        return disposable
    }

    @Synchronized
    fun size(): Int = stack.size

    @Synchronized
    fun labels(): List<String> = stack.map { it.label }

    /** 逆序撤销全部；单条失败不影响其余。返回撤销条数。 */
    @Synchronized
    fun disposeAll(): Int {
        var count = 0
        while (stack.isNotEmpty()) {
            val item = stack.removeLast()
            runCatching { item.disposable.dispose() }
            count++
        }
        return count
    }

    /**
     * 卸载（对标 `fiber._unload()`）：UNLOADING → 逆序撤销 → DISPOSED。
     * 已经卸载过就直接返回 0（幂等）。
     */
    fun unload(): Int {
        if (state == BnmFiberState.DISPOSED) return 0
        markUnloading()
        val count = disposeAll()
        markDisposed()
        return count
    }

    /** [unload] 的别名，语义与 Cordis 的 `fiber.dispose()` 一致。 */
    fun dispose(): Int = unload()

    /**
     * HMR（对标 `fiber._reload()`）：先把这个插件注册过的一切清掉，再重跑装载块。
     * 返回被清掉的条数；装载块抛错时进 FAILED，但不会把旧现场留成半死状态。
     */
    fun reload(block: () -> Unit): Int {
        val removed = disposeAll()
        markLoading()
        val error = runCatching { block() }.exceptionOrNull()
        if (error == null) {
            markActive()
        } else {
            markFailed(error.message ?: error.javaClass.simpleName)
        }
        return removed
    }

    /** 自省用的一行摘要（dump-config / 插件管理页）。 */
    fun snapshot(): String = ownerId + " · " + state.label + " · " + size() + " 项" +
        (lastError?.let { " · 错误：" + it } ?: "")
}
