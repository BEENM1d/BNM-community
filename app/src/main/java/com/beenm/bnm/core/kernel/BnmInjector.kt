package com.beenm.bnm.core.kernel

/**
 * 依赖驱动的激活器（对标 Cordis 的 inject）。
 *
 * 把"服务齐了就激活、缺了就撤销"这段逻辑从 Context 里摘出来，
 * 既能被 `BnmContext.inject` 复用，也能脱离 Android 单独测试。
 *
 * 语义：
 *   - 注册时 [keys] 全部就绪 → 立刻激活一次；
 *   - 之后任一 key 的服务消失 → 先撤销上次激活注册的一切，再挂起等待；
 *   - 服务重新齐备 → 重新激活。
 * 因此加载顺序由**服务依赖**决定，而不是靠手写启动次序。
 */
class BnmInjector(
    private val services: BnmServices,
    private val realm: BnmRealm = BnmRealm.ROOT
) {

    /** 激活回调拿到一个独立的副作用作用域：撤销它 = 撤销这次激活做的全部注册。 */
    fun activate(keys: List<String>, onActivate: (BnmEffectScope) -> Unit): BnmDisposable {
        if (keys.isEmpty()) {
            val scope = BnmEffectScope("inject#empty")
            onActivate(scope)
            return disposableOf { scope.disposeAll() }
        }

        val scope = BnmEffectScope("inject#" + keys.joinToString(","))
        var active = false

        val watch = services.watchIn(realm, keys) { ready ->
            if (ready && !active) {
                active = true
                onActivate(scope)
            } else if (!ready && active) {
                active = false
                scope.disposeAll()
            }
        }

        return compositeDisposable(watch, disposableOf { scope.disposeAll() })
    }
}
