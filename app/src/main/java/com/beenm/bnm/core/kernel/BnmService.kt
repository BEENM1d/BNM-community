package com.beenm.bnm.core.kernel

import org.json.JSONObject

/**
 * 服务基类（对标 Cordis `Service`）：`super(ctx, "key")` 就**自动注册**。
 *
 * 用法（与 Cordis 一致）：
 * ```
 * class MyCapService(ctx: BnmContext) : BnmService(ctx, "my.cap") {
 *     override fun validate(): List<String> = ...
 *     override fun start() { ... }
 * }
 * ctx.plugin(MyCapService::class)   // 或者直接构造
 * ```
 *
 * 三件事与本类绑定：
 *   - **自动注册 / 自动注销**：构造时进入服务仓库，句柄撤销即移出（注册即可逆）；
 *   - **配置拦截**：`config` 不是原样照抄，而是走 `ctx.intercept(name, …)` 的拦截链
 *     （对齐 Cordis `resolveConfig()`）；
 *   - **配置校验**：子类重写 [validate]，问题会经 ctx 日志报出来（不阻断加载）。
 */
open class BnmService(
    protected val ctx: BnmContext,
    val key: String,
    rawConfig: JSONObject = JSONObject(),
    /** 配置模式（对标 Cordis 的 `Service.Config`）：先填默认值，再由 [validate] 校验。 */
    val schema: BnmConfigSchema? = null
) {
    /** 拦截链解析 + 填默认值之后的配置。 */
    val config: JSONObject = schema?.applyDefaults(ctx.resolveConfig(key, rawConfig))
        ?: ctx.resolveConfig(key, rawConfig)

    private val handle: BnmDisposable = ctx.provide(key, this)

    /** 服务名（默认就是 key）。 */
    open val name: String get() = key

    /** 构造函数跑完后调用一次：真正的启动动作放这里。 */
    open fun start() {}

    /** 释放自己申请的资源（注册类的东西已经在 ctx 的 fiber 里，会自动撤销）。 */
    open fun stop() {}

    fun dispose() {
        runCatching { stop() }
        handle.dispose()
    }

    /** 配置校验：默认按 [schema] 校验；返回非空表示配置有问题。 */
    open fun validate(): List<String> = schema?.validate(config) ?: emptyList()

    fun checkConfig() {
        val problems = runCatching { validate() }.getOrDefault(emptyList())
        if (problems.isNotEmpty()) {
            ctx.log("服务 " + key + " 配置有问题：" + problems.joinToString("；"))
        }
    }
}
