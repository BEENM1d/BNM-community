package com.beenm.bnm.core.engines

/**
 * 默认引擎提供方与具体运行时之间的**单向桥**。
 *
 * 例如命令补全引擎需要先有 CommandLibrary 才能构造；悬浮窗插件在运行时把
 * 构造好的实现挂到这里，默认 provider 只负责把调用转发过去。
 * 外部插件覆盖 `engine.completion` / `engine.bct` 时，这个桥完全不会被调用。
 */
object BnmEngineBridges {
    @Volatile
    var completion: BnmCompletionEngine? = null

    @Volatile
    var bct: BnmBctEngine? = null

    fun installCompletion(engine: BnmCompletionEngine?) {
        completion = engine
    }

    fun installBct(engine: BnmBctEngine?) {
        bct = engine
    }
}
