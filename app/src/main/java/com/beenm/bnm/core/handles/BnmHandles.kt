package com.beenm.bnm.core.handles

import android.Manifest
import android.accessibilityservice.GestureDescription
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import com.beenm.bnm.core.BnmAccessibilityService
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.keyauth.BnmKeyAuthRouter
import com.beenm.bnm.core.engines.BnmKeyAuthState
import com.beenm.bnm.core.kernel.BnmDisposable
import com.beenm.bnm.core.kernel.disposableOf
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 平台句柄（P2 / D1–D3）：把"插件在宿主进程里天然能碰到的东西"变成**显式服务**。
 *
 * 对标 dsh：插件随手就能摸到 `process` / 全局对象；BNM 里插件拿不到宿主内部，
 * 一律通过服务表按 key 取句柄 —— 换一个提供方就换掉整个能力（例如无障碍句柄
 * 换成"无障碍版 BCT"自己的提供方）。
 *
 * 这些 key 也是插件在 plugin.json 里可以写进 `需要` 的能力名。
 */
object BnmHandles {
    /** D1：Application Context（等价 dsh 里"进程本体"这个环境对象）。 */
    const val APP_CONTEXT = "app.context"

    /** D2：当前 Activity（含"活动窗口出现/消失"的回调）。 */
    const val APP_ACTIVITY = "app.activity"

    /** D2：WindowManager（加窗口 / 改布局 / 移除窗口 / 能不能画悬浮窗）。 */
    const val APP_WINDOW = "app.window"

    /** D3：无障碍服务实例（节点树 / 窗口 / 手势 / 全局动作 / 事件流）。 */
    const val ANDROID_ACCESSIBILITY = "android.accessibility"

    /** D3：危险权限申请 / 跳设置（悬浮窗、全部文件访问、应用详情）。 */
    const val ANDROID_PERMISSIONS = "android.permissions"

    /** D3：通知（渠道 + 发通知 / 取消 + 是否被允许）。 */
    const val ANDROID_NOTIFICATION = "android.notification"

    /** D3：shell 通道（Shizuku / AXManager 双引擎路由的按键与命令）。 */
    const val ANDROID_SHELL = "android.shell"

    /** D3：文件读写（私有目录 / 外部目录 / 公共 BNM 目录 + 任意路径流）。 */
    const val ANDROID_IO = "android.io"

    /** D4：挂载点句柄（自省 + 取某个槽位的挂载）。 */
    const val RENDER_MOUNTS = "render.mounts"

    val ALL = listOf(
        APP_CONTEXT,
        APP_ACTIVITY,
        APP_WINDOW,
        ANDROID_ACCESSIBILITY,
        ANDROID_PERMISSIONS,
        ANDROID_NOTIFICATION,
        ANDROID_SHELL,
        ANDROID_IO,
        RENDER_MOUNTS
    )
}

// ── D2：Activity ────────────────────────────────────────────────────────────

/**
 * 当前 Activity 句柄（对标 dsh 里插件直接操作宿主窗口）。
 *
 * 宿主只给"当前是谁"和"什么时候换人"，不给任何具体页面 —— 插件拿到 Activity
 * 之后要干什么（弹自己的界面、拿 result、跳转）由插件决定。
 */
interface BnmActivityHandle {
    fun current(): Activity?
    fun isForeground(): Boolean

    /** 活动窗口出现 / 更换 / 消失时回调（注册时立刻回调一次当前值）。 */
    fun changes(listener: (Activity?) -> Unit): BnmDisposable

    /** 用宿主 Context 拉起一个 Intent（自动加 NEW_TASK）。 */
    fun start(intent: Intent): Boolean
}

class BnmActivityHandleImpl(private val appContext: Context) : BnmActivityHandle {

    private val listeners = CopyOnWriteArrayList<(Activity?) -> Unit>()

    @Volatile
    private var currentActivity: Activity? = null

    @Volatile
    private var foreground = false

    override fun current(): Activity? = currentActivity

    override fun isForeground(): Boolean = foreground

    override fun changes(listener: (Activity?) -> Unit): BnmDisposable {
        listeners += listener
        runCatching { listener(currentActivity) }
        return disposableOf { listeners -= listener }
    }

    override fun start(intent: Intent): Boolean = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
        true
    }.getOrDefault(false)

    /** 宿主转发：当前 Activity 换了。 */
    fun onActivityChanged(activity: Activity?) {
        currentActivity = activity
        listeners.toList().forEach { runCatching { it(activity) } }
    }

    /** 宿主转发：前后台状态（由 Activity 计数得出）。 */
    fun setForeground(value: Boolean) {
        foreground = value
    }
}

// ── D2：WindowManager ───────────────────────────────────────────────────────

/** 窗口句柄：加窗口 / 改布局 / 移除窗口；能不能画悬浮窗也在这里问。 */
interface BnmWindowHandle {
    fun windowManager(): WindowManager?
    fun canDrawOverlays(): Boolean
    fun displayMetrics(): DisplayMetrics?
    fun addView(view: View, params: WindowManager.LayoutParams): Boolean
    fun updateViewLayout(view: View, params: WindowManager.LayoutParams): Boolean
    fun removeView(view: View): Boolean
}

class BnmWindowHandleImpl(private val appContext: Context) : BnmWindowHandle {

    override fun windowManager(): WindowManager? = runCatching {
        appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    }.getOrNull()

    override fun canDrawOverlays(): Boolean = runCatching {
        Settings.canDrawOverlays(appContext)
    }.getOrDefault(false)

    override fun displayMetrics(): DisplayMetrics? = runCatching {
        appContext.resources?.displayMetrics
    }.getOrNull()

    override fun addView(view: View, params: WindowManager.LayoutParams): Boolean {
        val manager = windowManager() ?: return false
        return runCatching {
            manager.addView(view, params)
            true
        }.getOrDefault(false)
    }

    override fun updateViewLayout(view: View, params: WindowManager.LayoutParams): Boolean {
        val manager = windowManager() ?: return false
        return runCatching {
            manager.updateViewLayout(view, params)
            true
        }.getOrDefault(false)
    }

    override fun removeView(view: View): Boolean {
        val manager = windowManager() ?: return false
        return runCatching {
            manager.removeView(view)
            true
        }.getOrDefault(false)
    }
}

// ── D3：无障碍 ──────────────────────────────────────────────────────────────

/**
 * 无障碍句柄：插件要"读节点 / 点节点 / 划手势 / 听事件"都从这里走。
 * 服务没就绪时一律返回空/false，绝不抛 —— 插件自己决定要不要提示用户去开。
 */
interface BnmAccessibilityHandle {
    fun isReady(): Boolean
    fun service(): BnmAccessibilityService?
    fun rootInActiveWindow(): AccessibilityNodeInfo?
    fun windows(): List<AccessibilityWindowInfo>
    fun performGlobalAction(action: Int): Boolean
    fun dispatchGesture(gesture: GestureDescription): Boolean

    /** 当前焦点输入框的快照（宿主已经在维护的那份）。 */
    fun focusedInput(): BnmAccessibilityService.FocusedInputSnapshot?

    /** 焦点输入框变化（注册时立刻回调一次当前快照）。 */
    fun observeFocusedInput(listener: (BnmAccessibilityService.FocusedInputSnapshot?) -> Unit): BnmDisposable

    /** 无障碍事件流（对应 `accessibility.event` 事件）。 */
    fun onEvent(listener: (AccessibilityEvent) -> Unit): BnmDisposable
}

open class BnmAccessibilityHandleImpl : BnmAccessibilityHandle {

    private val eventListeners = CopyOnWriteArrayList<(AccessibilityEvent) -> Unit>()

    private fun engine() = BnmHost.instanceOrNull()?.engines?.accessibilityOrNull()

    override fun isReady(): Boolean = runCatching { engine()?.isReady() == true }.getOrDefault(false)

    override fun service(): BnmAccessibilityService? =
        runCatching { engine()?.serviceOrNull() }.getOrNull()

    override fun rootInActiveWindow(): AccessibilityNodeInfo? =
        runCatching { service()?.rootInActiveWindow }.getOrNull()

    override fun windows(): List<AccessibilityWindowInfo> =
        runCatching { service()?.windows?.toList().orEmpty() }.getOrDefault(emptyList())

    override fun performGlobalAction(action: Int): Boolean =
        runCatching { service()?.performGlobalAction(action) == true }.getOrDefault(false)

    override fun dispatchGesture(gesture: GestureDescription): Boolean =
        runCatching { service()?.dispatchGesture(gesture, null, null) == true }.getOrDefault(false)

    override fun focusedInput(): BnmAccessibilityService.FocusedInputSnapshot? =
        runCatching { engine()?.focusedInput() }.getOrNull()

    override fun observeFocusedInput(
        listener: (BnmAccessibilityService.FocusedInputSnapshot?) -> Unit
    ): BnmDisposable {
        val observer = BnmAccessibilityService.FocusedInputObserver { snapshot -> listener(snapshot) }
        val accessibility = engine()
        runCatching { accessibility?.registerFocusedInputObserver(observer) }
        return disposableOf { runCatching { accessibility?.unregisterFocusedInputObserver(observer) } }
    }

    override fun onEvent(listener: (AccessibilityEvent) -> Unit): BnmDisposable {
        eventListeners += listener
        return disposableOf { eventListeners -= listener }
    }

    /** 宿主转发：无障碍事件（同时经事件总线广播 `accessibility.event`）。 */
    fun publishEvent(event: AccessibilityEvent) {
        eventListeners.toList().forEach { runCatching { it(event) } }
    }
}

// ── D3：权限 ────────────────────────────────────────────────────────────────

/**
 * 权限句柄：插件不再自己找 Activity 去 `requestPermissions`。
 *
 * 语义（挑明的取舍）：
 *   - 有活动窗口时立刻弹系统对话框，结果通过 [request] 的回调给你；
 *   - 没有活动窗口时**排队**，等宿主拿到活动窗口再弹（不吞掉请求）；
 *   - 排队期间返回真的请求码，取消排队用 [cancel]。
 */
interface BnmPermissionsHandle {
    fun granted(permission: String): Boolean
    fun request(permissions: List<String>, onResult: ((Map<String, Boolean>) -> Unit)? = null): Int
    fun cancel(requestCode: Int): Boolean
    fun pendingCount(): Int
    fun openAppSettings(): Boolean
    fun canDrawOverlays(): Boolean
    fun requestDrawOverlays(): Boolean
    fun isExternalStorageManager(): Boolean
    fun requestExternalStorageManager(): Boolean
}

class BnmPermissionsHandleImpl(
    private val appContext: Context,
    private val activity: BnmActivityHandle
) : BnmPermissionsHandle {

    private class Pending(
        val code: Int,
        val permissions: List<String>,
        val callback: ((Map<String, Boolean>) -> Unit)?
    )

    private val lock = Any()
    private val pending = LinkedHashMap<Int, Pending>()
    private var seq = 6000

    override fun granted(permission: String): Boolean = runCatching {
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    override fun request(permissions: List<String>, onResult: ((Map<String, Boolean>) -> Unit)?): Int {
        if (permissions.isEmpty()) return 0
        val code = synchronized(lock) {
            val next = seq++
            pending[next] = Pending(next, permissions, onResult)
            next
        }
        flush()
        return if (synchronized(lock) { pending.containsKey(code) }) code else 0
    }

    override fun cancel(requestCode: Int): Boolean = synchronized(lock) { pending.remove(requestCode) } != null

    override fun pendingCount(): Int = synchronized(lock) { pending.size }

    /** 宿主转发：拿到活动窗口了（以及每个 Activity started 时）→ 把排队的请求弹出去。 */
    fun flush() {
        val target = activity.current() ?: return
        val batch = synchronized(lock) {
            val all = pending.values.toList()
            pending.clear()
            all
        }
        batch.forEach { item -> launch(target, item) }
    }

    private fun launch(target: Activity, item: Pending) {
        val code = item.code.coerceAtLeast(1)
        val launched = runCatching {
            ActivityCompat.requestPermissions(target, item.permissions.toTypedArray(), code)
            true
        }.getOrDefault(false)
        if (!launched) {
            val fallback = item.permissions.associateWith { granted(it) }
            synchronized(lock) { pending.remove(item.code) }
            runCatching { item.callback?.invoke(fallback) }
            return
        }
        synchronized(lock) { pending[code] = item.copyWithCode(code) }
    }

    private fun Pending.copyWithCode(code: Int) = Pending(code, permissions, callback)

    /** 宿主转发：Activity 的 onRequestPermissionsResult。 */
    fun onResult(requestCode: Int, permissions: Array<out String>?, grantResults: IntArray?): Boolean {
        val item = synchronized(lock) { pending.remove(requestCode) } ?: return false
        val result = LinkedHashMap<String, Boolean>()
        (permissions ?: emptyArray()).forEachIndexed { index, permission ->
            result[permission] = grantResults?.getOrNull(index) == PackageManager.PERMISSION_GRANTED
        }
        runCatching { item.callback?.invoke(result) }
        return true
    }

    override fun openAppSettings(): Boolean = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName(), null))
    )

    override fun canDrawOverlays(): Boolean = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)

    override fun requestDrawOverlays(): Boolean = startActivity(
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", packageName(), null))
    )

    override fun isExternalStorageManager(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        return runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
    }

    override fun requestExternalStorageManager(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return request(listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) != 0
        }
        return startActivity(
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.fromParts("package", packageName(), null)
            )
        )
    }

    private fun packageName(): String = runCatching { appContext.packageName }.getOrNull().orEmpty()

    private fun startActivity(intent: Intent): Boolean = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
        true
    }.getOrDefault(false)
}

// ── D3：通知 ────────────────────────────────────────────────────────────────

/** 通知句柄：建渠道 + 发/撤通知 + 询问是否被允许。 */
interface BnmNotificationHandle {
    fun manager(): NotificationManager?
    fun channel(id: String, name: String, importance: Int = NotificationManager.IMPORTANCE_DEFAULT): String
    fun notify(id: Int, notification: Notification): Boolean
    fun cancel(id: Int): Boolean
    fun isEnabled(): Boolean
}

class BnmNotificationHandleImpl(private val appContext: Context) : BnmNotificationHandle {

    override fun manager(): NotificationManager? = runCatching {
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    }.getOrNull()

    override fun channel(id: String, name: String, importance: Int): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return id
        runCatching {
            manager()?.createNotificationChannel(NotificationChannel(id, name, importance))
        }
        return id
    }

    override fun notify(id: Int, notification: Notification): Boolean = runCatching {
        NotificationManagerCompat.from(appContext).notify(id, notification)
        true
    }.getOrDefault(false)

    override fun cancel(id: Int): Boolean = runCatching {
        NotificationManagerCompat.from(appContext).cancel(id)
        true
    }.getOrDefault(false)

    override fun isEnabled(): Boolean =
        runCatching { NotificationManagerCompat.from(appContext).areNotificationsEnabled() }.getOrDefault(false)
}

// ── D3：shell 通道 ──────────────────────────────────────────────────────────

/**
 * shell 句柄：按键与命令走宿主已有的 Shizuku / AXManager 路由（内核不许知道实现）。
 * `provider` 为空 = 用宿主当前配置的后端。
 */
interface BnmShellHandle {
    fun provider(): String?
    fun setProvider(provider: String?)
    fun state(): BnmKeyAuthState
    fun available(): Boolean
    fun hasPermission(): Boolean
    fun requestPermission(requestCode: Int): Boolean
    fun sendKeyEvent(keyCode: Int): Boolean
    fun runShellCommand(command: String): Boolean
    fun lastFailure(): String
}

class BnmShellHandleImpl(private var providerName: String? = null) : BnmShellHandle {

    override fun provider(): String? = providerName

    override fun setProvider(provider: String?) {
        providerName = provider
    }

    override fun state(): BnmKeyAuthState =
        runCatching { BnmKeyAuthRouter.queryState(providerName) }
            .getOrDefault(BnmKeyAuthState(available = false, permissionGranted = false))

    override fun available(): Boolean = state().available

    override fun hasPermission(): Boolean = state().permissionGranted

    override fun requestPermission(requestCode: Int): Boolean = runCatching {
        BnmKeyAuthRouter.requestPermission(providerName, requestCode)
        true
    }.getOrDefault(false)

    override fun sendKeyEvent(keyCode: Int): Boolean = runCatching {
        BnmKeyAuthRouter.sendKeyEvent(providerName, keyCode)
        true
    }.getOrDefault(false)

    override fun runShellCommand(command: String): Boolean = runCatching {
        BnmKeyAuthRouter.runShellCommand(providerName, command)
        true
    }.getOrDefault(false)

    override fun lastFailure(): String =
        runCatching { BnmKeyAuthRouter.lastFailure(providerName) }.getOrDefault("")
}

// ── D3：文件 IO ─────────────────────────────────────────────────────────────

/** IO 的四个根目录（对标：让插件知道"哪儿能写"，而不是猜路径）。 */
data class BnmIoRoots(
    val files: File,
    val cache: File,
    val external: File?,
    val public: File
)

/** 文件句柄：路径约定 + 读写流；插件自己决定线程与格式。 */
interface BnmIoHandle {
    fun roots(): BnmIoRoots
    fun filesDir(name: String? = null): File
    fun cacheDir(name: String? = null): File
    fun externalDir(name: String? = null): File?
    fun publicDir(name: String? = null): File
    fun exists(file: File): Boolean
    fun size(file: File): Long
    fun readText(file: File): String?
    fun writeText(file: File, text: String): Boolean
    fun delete(file: File): Boolean
    fun list(dir: File): List<File>
    fun openInput(file: File): InputStream?
    fun openOutput(file: File, append: Boolean = false): OutputStream?
}

class BnmIoHandleImpl(private val roots: BnmIoRoots) : BnmIoHandle {

    override fun roots(): BnmIoRoots = roots

    override fun filesDir(name: String?): File = child(roots.files, name)

    override fun cacheDir(name: String?): File = child(roots.cache, name)

    override fun externalDir(name: String?): File? = roots.external?.let { child(it, name) }

    override fun publicDir(name: String?): File = child(roots.public, name)

    override fun exists(file: File): Boolean = runCatching { file.exists() }.getOrDefault(false)

    override fun size(file: File): Long = runCatching { file.length() }.getOrDefault(0L)

    override fun readText(file: File): String? = runCatching {
        file.takeIf { it.isFile }?.readText(Charsets.UTF_8)
    }.getOrNull()

    override fun writeText(file: File, text: String): Boolean = runCatching {
        file.parentFile?.takeIf { !it.exists() }?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        true
    }.getOrDefault(false)

    override fun delete(file: File): Boolean = runCatching {
        if (file.isDirectory) file.deleteRecursively() else file.delete()
    }.getOrDefault(false)

    override fun list(dir: File): List<File> = runCatching {
        dir.listFiles()?.sortedBy { it.name }?.toList().orEmpty()
    }.getOrDefault(emptyList())

    override fun openInput(file: File): InputStream? = runCatching { FileInputStream(file) }.getOrNull()

    override fun openOutput(file: File, append: Boolean): OutputStream? = runCatching {
        file.parentFile?.takeIf { !it.exists() }?.mkdirs()
        FileOutputStream(file, append)
    }.getOrNull()

    private fun child(base: File, name: String?): File =
        if (name.isNullOrBlank()) base else File(base, name)
}
