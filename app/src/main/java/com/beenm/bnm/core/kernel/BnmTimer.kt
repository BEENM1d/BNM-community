package com.beenm.bnm.core.kernel

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * `ctx.timer`（对标 Cordis 的 `@cordisjs/timer`）：interval / timeout / throttle / debounce。
 *
 * 关键语义同 Cordis：**所有定时器都登记在 fiber 上**，插件卸载时自动取消，
 * 不会留下野任务去碰已经卸载的插件。
 */
class BnmTimer(private val fiber: BnmFiber) {

    /** 延迟执行一次。 */
    fun timeout(delayMs: Long, action: () -> Unit): BnmDisposable {
        if (delayMs <= 0L) {
            val handle = fiber.track("timer:timeout:0", disposableOf { })
            runCatching { action() }
            return handle
        }
        val future = pool.schedule({ runCatching { action() } }, delayMs, TimeUnit.MILLISECONDS)
        return fiber.track("timer:timeout:" + delayMs, disposableOf { future.cancel(false) })
    }

    /** 周期执行。 */
    fun interval(periodMs: Long, action: () -> Unit): BnmDisposable {
        val future = pool.scheduleAtFixedRate(
            { runCatching { action() } },
            periodMs,
            periodMs.coerceAtLeast(1L),
            TimeUnit.MILLISECONDS
        )
        return fiber.track("timer:interval:" + periodMs, disposableOf { future.cancel(false) })
    }

    /** 节流：窗口内只跑第一次。返回可以直接当回调用的函数。 */
    fun throttle(windowMs: Long, action: (Any?) -> Unit): (Any?) -> Unit {
        var lastRunAt = 0L
        return { payload ->
            val now = System.currentTimeMillis()
            if (now - lastRunAt >= windowMs) {
                lastRunAt = now
                runCatching { action(payload) }
            }
        }
    }

    /** 防抖：安静满 waitMs 才跑最后一次（同一窗口内的重复调用会合并）。 */
    fun debounce(waitMs: Long, action: (Any?) -> Unit): (Any?) -> Unit {
        var pending: ScheduledFuture<*>? = null
        fiber.track("timer:debounce", disposableOf { pending?.cancel(false) })
        return { payload ->
            pending?.cancel(false)
            pending = pool.schedule(
                { runCatching { action(payload) } },
                waitMs.coerceAtLeast(1L),
                TimeUnit.MILLISECONDS
            )
        }
    }

    companion object {
        /** 全局共用的小线程池（守护线程，App 退出即回收）。 */
        private val pool = Executors.newScheduledThreadPool(2) { runnable ->
            Thread(runnable, "bnm-timer").apply { isDaemon = true }
        }
    }
}
