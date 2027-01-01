package com.beenm.bnm.core.handles

import android.app.Activity
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmRegistry
import com.beenm.bnm.core.kernel.BnmEventBus
import com.beenm.bnm.core.kernel.BnmServices
import java.io.File
import java.util.LinkedHashSet

/**
 * 生命周期事件载荷（`app.start` / `app.boot` / `app.first-frame` /
 * `app.foreground` / `app.background` / `app.exit`）。
 *
 * 对标 dsh：插件能在启动时机插手（画开场动画、抢首帧、按前后台切行为）。
 */
data class BnmAppStageEvent(
    val stage: String,
    val atMs: Long,
    val activity: Activity? = null
)

/** `overlay.attach` 载荷：悬浮窗挂上 / 摘下。 */
data class BnmOverlayAttachEvent(val attached: Boolean)

/**
 * 句柄运行时（P2 / D1–D5 的装配处）：
 *   - 把 [BnmHandles] 里那批平台句柄**登记成服务**（谁都能按 key 换掉提供方）；
 *   - 把 Application / Activity / 无障碍 / 悬浮窗的真实时刻**转发成事件**。
 *
 * 宿主（BnmApp / MainActivity / 悬浮窗服务 / 无障碍服务）只调这里的方法，
 * 自己不留任何功能分支 —— 内核里只有机制。
 *
 * 依赖是显式注入的（[create] 从宿主取），所以这套转发逻辑能在单元测试里逐条锁住。
 */
class BnmAppRuntime internal constructor(
    private val hostContext: Context,
    private val services: BnmServices,
    private val events: BnmEventBus,
    private val mountRegistryProvider: () -> BnmRegistry<BnmMount>?,
    private val publicRootProvider: () -> File,
    private val ioFallbackRootProvider: () -> File,
    private val logger: (String) -> Unit
) {

    private val lock = Any()
    private val startedActivities = LinkedHashSet<Activity>()

    @Volatile
    private var installed = false

    @Volatile
    private var foreground = false

    @Volatile
    private var firstFrameSeen = false

    val activityHandle = BnmActivityHandleImpl(hostContext)

    val windowHandle = BnmWindowHandleImpl(hostContext)

    val accessibilityHandle = BnmAccessibilityHandleImpl()

    val permissionsHandle = BnmPermissionsHandleImpl(hostContext, activityHandle)

    val notificationHandle = BnmNotificationHandleImpl(hostContext)

    val shellHandle = BnmShellHandleImpl()

    val ioHandle = BnmIoHandleImpl(ioRoots())

    val mountsHandle = BnmMountsHandle(mountRegistryProvider)

    // ── 装配：登记服务 ──────────────────────────────────────────────────────

    fun install() {
        if (installed) return
        installed = true
        services.provide(PROVIDER, BnmHandles.APP_CONTEXT, hostContext)
        services.provide(PROVIDER, BnmHandles.APP_ACTIVITY, activityHandle)
        services.provide(PROVIDER, BnmHandles.APP_WINDOW, windowHandle)
        services.provide(PROVIDER, BnmHandles.ANDROID_ACCESSIBILITY, accessibilityHandle)
        services.provide(PROVIDER, BnmHandles.ANDROID_PERMISSIONS, permissionsHandle)
        services.provide(PROVIDER, BnmHandles.ANDROID_NOTIFICATION, notificationHandle)
        services.provide(PROVIDER, BnmHandles.ANDROID_SHELL, shellHandle)
        services.provide(PROVIDER, BnmHandles.ANDROID_IO, ioHandle)
        services.provide(PROVIDER, BnmHandles.RENDER_MOUNTS, mountsHandle)
        instance = this
        logger("平台句柄已登记：" + BnmHandles.ALL.joinToString())
    }

    // ── D5：生命周期转发（宿主只调这几个方法） ─────────────────────────────

    /** Application.onCreate 走完、插件树已经装载 → `app.start`。 */
    fun onApplicationCreate() = emitStage(BnmHost.EVENT_APP_START, null)

    /** 设备开机 / 本包被替换（BootReceiver）→ `app.boot`。 */
    fun onBootCompleted() = emitStage(BnmHost.EVENT_APP_BOOT, null)

    /** 首帧画出来了 → `app.first-frame`（只发一次，重进前台不再发）。 */
    fun onFirstFrame(activity: Activity?) {
        if (firstFrameSeen) return
        firstFrameSeen = true
        emitStage(BnmHost.EVENT_APP_FIRST_FRAME, activity)
    }

    fun onActivityResumed(activity: Activity) {
        activityHandle.onActivityChanged(activity)
    }

    fun onActivityStarted(activity: Activity) {
        val first: Boolean
        synchronized(lock) {
            startedActivities += activity
            first = startedActivities.size == 1
        }
        activityHandle.onActivityChanged(activity)
        permissionsHandle.flush()
        if (first) {
            foreground = true
            activityHandle.setForeground(true)
            emitStage(BnmHost.EVENT_APP_FOREGROUND, activity)
        }
    }

    fun onActivityStopped(activity: Activity) {
        val last: Boolean
        synchronized(lock) {
            startedActivities -= activity
            last = startedActivities.isEmpty()
        }
        if (!last) return
        foreground = false
        activityHandle.setForeground(false)
        activityHandle.onActivityChanged(synchronized(lock) { startedActivities.lastOrNull() })
        emitStage(BnmHost.EVENT_APP_BACKGROUND, activity)
    }

    fun onActivityDestroyed(activity: Activity) {
        val last: Boolean
        synchronized(lock) {
            startedActivities -= activity
            last = startedActivities.isEmpty()
        }
        if (activityHandle.current() === activity) {
            activityHandle.onActivityChanged(synchronized(lock) { startedActivities.lastOrNull() })
        }
        val finishing = runCatching { activity.isFinishing && !activity.isChangingConfigurations }
            .getOrDefault(false)
        // 旋转 / 换主题会销毁旧 Activity，但那不是"退出"：只有真结束才发 app.exit
        if (last && finishing) emitStage(BnmHost.EVENT_APP_EXIT, activity)
    }

    /** 悬浮窗挂上 / 摘下 → `overlay.attach`。 */
    fun onOverlayAttached(attached: Boolean) {
        events.emit(BnmHost.EVENT_OVERLAY_ATTACH, BnmOverlayAttachEvent(attached))
    }

    /** 无障碍事件 → 事件总线 `accessibility.event` + 句柄的订阅者。 */
    fun onAccessibilityEvent(event: AccessibilityEvent) {
        events.emit(BnmHost.EVENT_ACCESSIBILITY_EVENT, event)
        accessibilityHandle.publishEvent(event)
    }

    /** MainActivity 转发 onRequestPermissionsResult；认领了返回 true。 */
    fun onPermissionResult(
        requestCode: Int,
        permissions: Array<out String>?,
        grantResults: IntArray?
    ): Boolean = permissionsHandle.onResult(requestCode, permissions, grantResults)

    // ── 自省 ────────────────────────────────────────────────────────────────

    fun isForeground(): Boolean = foreground

    fun hasSeenFirstFrame(): Boolean = firstFrameSeen

    fun startedActivityCount(): Int = synchronized(lock) { startedActivities.size }

    fun currentActivity(): Activity? = activityHandle.current()

    private fun emitStage(event: String, activity: Activity?) {
        // 生命周期转发也进宿主日志：出问题时能一眼看清"到底有没有发出去"
        logger("[生命周期] " + event + (if (activity == null) "" else " ← " + activity.javaClass.simpleName))
        events.emit(event, BnmAppStageEvent(event, System.currentTimeMillis(), activity))
    }

    private fun ioRoots(): BnmIoRoots {
        val files = runCatching { hostContext.filesDir }.getOrNull() ?: ioFallbackRootProvider()
        val cache = runCatching { hostContext.cacheDir }.getOrNull() ?: files
        val external = runCatching { hostContext.getExternalFilesDir(null) }.getOrNull()
        return BnmIoRoots(files, cache, external, publicRootProvider())
    }

    companion object {
        /** 句柄服务的提供方 id（和宿主自己的两项服务同一个来源）。 */
        const val PROVIDER = "bnm.host"

        @Volatile
        var instance: BnmAppRuntime? = null

        fun instanceOrNull(): BnmAppRuntime? = instance

        /** 宿主在 boot() 里用这个装配（依赖全部取自宿主）。 */
        fun create(host: BnmHost): BnmAppRuntime = BnmAppRuntime(
            hostContext = host.appContext(),
            services = host.services,
            events = host.events,
            mountRegistryProvider = { host.registries.mounts },
            publicRootProvider = { host.publicRoot() },
            ioFallbackRootProvider = { host.pluginRoot() },
            logger = { host.log(it) }
        )
    }
}
