package com.beenm.bnm.core.kernel

import java.util.concurrent.atomic.AtomicBoolean

/**
 * 可撤销的注册句柄 —— 「一切皆插件」的基石。
 *
 * 插件对内核做的每一次注册（服务、事件、扩展点贡献、监听器）都返回一个它；
 * 插件卸载时内核按**逆序**逐个撤销，因此不存在"卸载不干净"的注册。
 */
fun interface BnmDisposable {
    fun dispose()
}

/** 空句柄：表示"没有需要撤销的东西"。 */
val BNM_NOOP: BnmDisposable = BnmDisposable { }

/** 包一层"只生效一次"，避免重复撤销带来的副作用。 */
fun disposableOf(block: () -> Unit): BnmDisposable {
    val done = AtomicBoolean(false)
    return BnmDisposable { if (done.compareAndSet(false, true)) runCatching(block) }
}

/** 把多个句柄合成一个，撤销时**逆序**执行。 */
fun compositeDisposable(vararg items: BnmDisposable): BnmDisposable =
    disposableOf { items.reversed().forEach { runCatching { it.dispose() } } }
