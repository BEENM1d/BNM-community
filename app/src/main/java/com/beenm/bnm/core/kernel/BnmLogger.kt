package com.beenm.bnm.core.kernel

/**
 * `ctx.logger(name)`（对标 Cordis 的 logger）：**带来源名字**的日志出口。
 *
 * 与 `ctx.log(msg)` 的区别：日志自动带 `[名字]` 前缀，并且能按等级过滤 ——
 * 一个插件里可以开好几个 logger（`ctx.logger("bct")` / `ctx.logger("overlay")`）。
 */
class BnmLogger(
    private val name: String,
    private val sink: (String) -> Unit
) {
    enum class Level(val label: String, val priority: Int) {
        DEBUG("调试", 0),
        INFO("信息", 1),
        WARN("警告", 2),
        ERROR("错误", 3)
    }

    /** 低于这个等级的日志不再输出。 */
    var minLevel: Level = Level.DEBUG

    fun debug(message: String) = log(Level.DEBUG, message)

    fun info(message: String) = log(Level.INFO, message)

    fun warn(message: String) = log(Level.WARN, message)

    fun error(message: String) = log(Level.ERROR, message)

    fun log(level: Level, message: String) {
        if (level.priority < minLevel.priority) return
        runCatching { sink("[" + name + "] " + message) }
    }
}
