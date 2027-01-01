package com.beenm.bnm.core.kernel

import org.json.JSONObject

/**
 * mixin 挂上来的「绑定方法」（对标 Cordis `reflect.mixin` 里 `value.bind(mixin)`）。
 *
 * Kotlin 没法把方法真的挂到 ctx 上，所以这里给一个诚实的等价物：
 * `ctx.call("setTimeout", 1000L)` —— 先取到 mixin 源服务，再反射调它那个成员。
 */
class BnmMixedMethod(private val target: Any, val member: String) {

    fun call(vararg args: Any?): Any? {
        var lastError: Throwable? = null
        target.javaClass.methods
            .filter { it.name == member && it.parameterCount == args.size && !it.isSynthetic }
            .forEach { method ->
                try {
                    method.isAccessible = true
                    return method.invoke(target, *args)
                } catch (error: Throwable) {
                    lastError = error
                }
            }
        throw IllegalStateException(
            "mixin 调用失败：" + target.javaClass.simpleName + "." + member + "/" + args.size + " 参数",
            lastError
        )
    }

    override fun toString(): String = target.javaClass.simpleName + "." + member
}

/**
 * 反射面（对标 Cordis `ReflectService`）：ctx 上"读服务 / 写服务 / 提供 / 计算型 / mixin"的门面。
 *
 * 与 Cordis 的对应关系：
 *   - `ctx.reflect.get(name, strict)`  —— strict=true 时提供方必须处于 ACTIVE（[BnmServices.activeOnly]）
 *   - `ctx.reflect.set(name, value)`   —— 就地换值（不产生新注册）
 *   - `ctx.reflect.provide/accessor/mixin/keys` —— 与 ctx 上的同名方法等价
 */
class BnmReflect(private val ctx: BnmContext) {

    fun get(name: String, strict: Boolean = true): Any? =
        if (strict) ctx.services.getActive(ctx.realm, name) else ctx.services.getIn(ctx.realm, name)

    fun set(name: String, value: Any): Boolean = runCatching { ctx.set(name, value) }.isSuccess

    fun provide(name: String, value: Any, override: Boolean = false): BnmDisposable =
        ctx.provide(name, value, override)

    fun accessor(name: String, override: Boolean = false, reader: () -> Any?): BnmDisposable =
        ctx.accessor(name, override, reader)

    fun mixin(source: String, keys: List<String>): BnmDisposable = ctx.mixin(source, keys)

    /** 当前 ctx 能看见的服务名（含 mixin 挂上来的名字）。 */
    fun keys(): List<String> = (ctx.services.keysIn(ctx.realm) + ctx.mixinNames()).distinct().sorted()

    /** 自省：某个服务由谁提供。 */
    fun provider(name: String): String? = ctx.services.providerIn(ctx.realm, name)
}
