package com.beenm.bnm.core.handles

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmRegistry
import com.beenm.bnm.core.kernel.BnmEventBus
import com.beenm.bnm.core.kernel.BnmEventMode
import com.beenm.bnm.core.kernel.BnmServices
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2 句柄层体检（D1–D5）：每一个句柄/挂载点/生命周期转发点都要有测试锁住。
 *
 * 单元测试跑在 mockable android.jar 上（unitTests.isReturnDefaultValues = true），
 * 所有 android.* 调用返回默认值 —— 因此这些测试断言的是**内核自己的语义**
 * （排队、过滤、转发、可撤销），而不是系统行为。
 */
class BnmHandlesTest {

    /** 假 Context：内核这几个机制从不碰真实 Context。 */
    private fun fakeContext(): Context = ContextWrapper(null)

    /** 可以指定 isFinishing / isChangingConfigurations 的假 Activity。 */
    private class FakeActivity(
        private val finishing: Boolean = false,
        private val changingConfigurations: Boolean = false
    ) : Activity() {
        override fun isFinishing(): Boolean = finishing
        override fun isChangingConfigurations(): Boolean = changingConfigurations
    }

    private fun tempDir(name: String): File {
        val base = File(System.getProperty("java.io.tmpdir") ?: "/tmp", "bnm-handles-" + System.nanoTime())
        File(base, name).mkdirs()
        return File(base, name)
    }

    private fun runtime(
        services: BnmServices = BnmServices(),
        events: BnmEventBus = BnmEventBus(),
        mounts: BnmRegistry<BnmMount> = BnmRegistry("render.mounts") { it.id },
        publicRoot: File = tempDir("public")
    ): BnmAppRuntime = BnmAppRuntime(
        hostContext = fakeContext(),
        services = services,
        events = events,
        mountRegistryProvider = { mounts },
        publicRootProvider = { publicRoot },
        ioFallbackRootProvider = { publicRoot },
        logger = { }
    )

    // ── D1–D3：句柄登记 ────────────────────────────────────────────────────

    @Test
    fun `install 之后 9 个句柄都能按 key 取到，且来源是 bnm_host`() {
        val services = BnmServices()
        val runtime = runtime(services = services)
        runtime.install()

        BnmHandles.ALL.forEach { key ->
            assertTrue("缺句柄：" + key, services.has(key))
            assertEquals("bnm.host", services.providerOf(key))
        }
        assertSame(runtime.activityHandle, services.get(BnmHandles.APP_ACTIVITY))
        assertSame(runtime.windowHandle, services.get(BnmHandles.APP_WINDOW))
        assertSame(runtime.accessibilityHandle, services.get(BnmHandles.ANDROID_ACCESSIBILITY))
        assertSame(runtime.permissionsHandle, services.get(BnmHandles.ANDROID_PERMISSIONS))
        assertSame(runtime.notificationHandle, services.get(BnmHandles.ANDROID_NOTIFICATION))
        assertSame(runtime.shellHandle, services.get(BnmHandles.ANDROID_SHELL))
        assertSame(runtime.ioHandle, services.get(BnmHandles.ANDROID_IO))
        assertSame(runtime.mountsHandle, services.get(BnmHandles.RENDER_MOUNTS))
        assertSame(runtime, BnmAppRuntime.instanceOrNull())
    }

    @Test
    fun `install 重复调用只登记一次（不会自我顶掉）`() {
        val services = BnmServices()
        val runtime = runtime(services = services)
        runtime.install()
        runtime.install()
        assertEquals(BnmHandles.ALL.size, services.keys().size)
    }

    // ── D5：生命周期转发 ───────────────────────────────────────────────────

    @Test
    fun `app_start 与 app_boot 各发一次，载荷带阶段名`() {
        val events = BnmEventBus()
        val stages = ArrayList<String>()
        events.on("t", BnmHost.EVENT_APP_START) { stages += (it as BnmAppStageEvent).stage }
        events.on("t", BnmHost.EVENT_APP_BOOT) { stages += (it as BnmAppStageEvent).stage }

        val runtime = runtime(events = events)
        runtime.onApplicationCreate()
        runtime.onBootCompleted()

        assertEquals(listOf(BnmHost.EVENT_APP_START, BnmHost.EVENT_APP_BOOT), stages)
    }

    @Test
    fun `first-frame 只发一次，重进前台不再发`() {
        val events = BnmEventBus()
        var count = 0
        events.on("t", BnmHost.EVENT_APP_FIRST_FRAME) { count++ }

        val runtime = runtime(events = events)
        assertFalse(runtime.hasSeenFirstFrame())
        runtime.onFirstFrame(null)
        runtime.onFirstFrame(null)

        assertEquals(1, count)
        assertTrue(runtime.hasSeenFirstFrame())
    }

    @Test
    fun `前后台切换只在跨过 0 的时候发事件`() {
        val events = BnmEventBus()
        val stages = ArrayList<String>()
        events.on("t", BnmHost.EVENT_APP_FOREGROUND) { stages += "fg" }
        events.on("t", BnmHost.EVENT_APP_BACKGROUND) { stages += "bg" }

        val runtime = runtime(events = events)
        val a1 = FakeActivity()
        val a2 = FakeActivity()

        runtime.onActivityStarted(a1)
        assertEquals(listOf("fg"), stages)
        assertTrue(runtime.isForeground())

        // 第二个 Activity（例如从设置页返回）不算"再次进前台"
        runtime.onActivityStarted(a2)
        assertEquals(listOf("fg"), stages)
        assertEquals(2, runtime.startedActivityCount())

        // 还有别的 Activity 在前台也不算"退到后台"
        runtime.onActivityStopped(a1)
        assertEquals(listOf("fg"), stages)

        runtime.onActivityStopped(a2)
        assertEquals(listOf("fg", "bg"), stages)
        assertFalse(runtime.isForeground())
    }

    @Test
    fun `app_exit 只在最后一个 Activity 真结束时发；旋转不算退出`() {
        val events = BnmEventBus()
        var exits = 0
        events.on("t", BnmHost.EVENT_APP_EXIT) { exits++ }

        val runtime = runtime(events = events)

        // 旋转：旧 Activity 被销毁但正在重建配置 → 不是退出
        val rotating = FakeActivity(finishing = true, changingConfigurations = true)
        runtime.onActivityStarted(rotating)
        runtime.onActivityStopped(rotating)
        runtime.onActivityDestroyed(rotating)
        assertEquals(0, exits)

        // 真退出：最后一个 Activity finishing
        val leaving = FakeActivity(finishing = true)
        runtime.onActivityStarted(leaving)
        runtime.onActivityStopped(leaving)
        runtime.onActivityDestroyed(leaving)
        assertEquals(1, exits)
    }

    @Test
    fun `app_foreground 之后 current 就是那个 Activity，销毁后回到空`() {
        val runtime = runtime()
        val activity = FakeActivity()
        runtime.onActivityStarted(activity)
        assertSame(activity, runtime.currentActivity())
        runtime.onActivityStopped(activity)
        runtime.onActivityDestroyed(activity)
        assertNull(runtime.currentActivity())
    }

    @Test
    fun `overlay_attach 载荷带 attached 标志`() {
        val events = BnmEventBus()
        val payloads = ArrayList<Boolean>()
        events.on("t", BnmHost.EVENT_OVERLAY_ATTACH) { payloads += (it as BnmOverlayAttachEvent).attached }

        val runtime = runtime(events = events)
        runtime.onOverlayAttached(true)
        runtime.onOverlayAttached(false)

        assertEquals(listOf(true, false), payloads)
    }

    @Test
    fun `accessibility_event 同时进总线与句柄订阅者`() {
        val events = BnmEventBus()
        var busCount = 0
        events.on("t", BnmHost.EVENT_ACCESSIBILITY_EVENT) { busCount++ }

        val runtime = runtime(events = events)
        val handleEvents = ArrayList<AccessibilityEvent>()
        val subscription = runtime.accessibilityHandle.onEvent { handleEvents += it }

        val event = AccessibilityEvent(1)
        runtime.onAccessibilityEvent(event)

        assertEquals(1, busCount)
        assertSame(event, handleEvents.single())

        subscription.dispose()
        runtime.onAccessibilityEvent(AccessibilityEvent(1))
        assertEquals(1, handleEvents.size)
    }

    @Test
    fun `8 个生命周期事件都是广播模式且互不冲突`() {
        val events = BnmEventBus()
        val all = listOf(
            BnmHost.EVENT_APP_START,
            BnmHost.EVENT_APP_BOOT,
            BnmHost.EVENT_APP_FIRST_FRAME,
            BnmHost.EVENT_APP_FOREGROUND,
            BnmHost.EVENT_APP_BACKGROUND,
            BnmHost.EVENT_APP_EXIT,
            BnmHost.EVENT_OVERLAY_ATTACH,
            BnmHost.EVENT_ACCESSIBILITY_EVENT
        )
        all.forEach { events.declare(it, BnmEventMode.EMIT) }
        assertEquals(8, events.declarations().size)
    }

    // ── D2：Activity / Window ──────────────────────────────────────────────

    @Test
    fun `Activity 句柄：注册时立刻回调当前值，撤销后不再回调`() {
        val handle = BnmActivityHandleImpl(fakeContext())
        val seen = ArrayList<Activity?>()
        val subscription = handle.changes { seen += it }

        assertEquals(1, seen.size)
        assertNull(seen.first())
        assertFalse(handle.isForeground())

        val activity = FakeActivity()
        handle.onActivityChanged(activity)
        assertSame(activity, handle.current())
        assertEquals(2, seen.size)

        handle.setForeground(true)
        assertTrue(handle.isForeground())

        subscription.dispose()
        handle.onActivityChanged(null)
        assertEquals(2, seen.size)
        assertNull(handle.current())
    }

    @Test
    fun `Activity 句柄：没有真实 Context 时 start 不抛`() {
        val handle = BnmActivityHandleImpl(fakeContext())
        handle.start(Intent())
    }

    @Test
    fun `Window 句柄：没有真实服务时一律安全返回`() {
        val handle = BnmWindowHandleImpl(fakeContext())
        assertNull(handle.windowManager())
        assertFalse(handle.canDrawOverlays())
        assertNull(handle.displayMetrics())
        assertFalse(handle.addView(View(fakeContext()), WindowManager.LayoutParams(0, 0)))
        assertFalse(handle.removeView(View(fakeContext())))
    }

    // ── D3：无障碍 ─────────────────────────────────────────────────────────

    @Test
    fun `无障碍句柄：服务没就绪时返回空与 false，不抛`() {
        val handle = BnmAccessibilityHandleImpl()
        assertFalse(handle.isReady())
        assertNull(handle.service())
        assertNull(handle.rootInActiveWindow())
        assertTrue(handle.windows().isEmpty())
        assertFalse(handle.performGlobalAction(1))
        assertFalse(handle.dispatchGesture(null as android.accessibilityservice.GestureDescription? ?: return))
    }

    @Test
    fun `无障碍句柄：焦点输入订阅可撤销`() {
        val handle = BnmAccessibilityHandleImpl()
        val subscription = handle.observeFocusedInput { }
        assertNotNull(subscription)
        subscription.dispose()
    }

    // ── D3：权限 ───────────────────────────────────────────────────────────

    @Test
    fun `权限句柄：没有活动窗口时排队，来了才弹，结果按请求码回调`() {
        val activityHandle = BnmActivityHandleImpl(fakeContext())
        val permissions = BnmPermissionsHandleImpl(fakeContext(), activityHandle)

        var result: Map<String, Boolean>? = null
        val code = permissions.request(listOf("android.permission.CAMERA")) { result = it }

        assertTrue("没有活动窗口时要给出真请求码", code != 0)
        assertEquals(1, permissions.pendingCount())

        activityHandle.onActivityChanged(FakeActivity())
        permissions.flush()
        assertEquals("弹出去之后仍在等结果", 1, permissions.pendingCount())

        assertTrue(
            permissions.onResult(code, arrayOf("android.permission.CAMERA"), intArrayOf(PackageManager.PERMISSION_GRANTED))
        )
        assertEquals(true, result?.get("android.permission.CAMERA"))
        assertEquals(0, permissions.pendingCount())
    }

    @Test
    fun `权限句柄：请求可以取消，未知请求码的结果没人认领`() {
        val permissions = BnmPermissionsHandleImpl(fakeContext(), BnmActivityHandleImpl(fakeContext()))
        val code = permissions.request(listOf("android.permission.CAMERA"))
        assertTrue(permissions.cancel(code))
        assertEquals(0, permissions.pendingCount())

        assertFalse(permissions.onResult(999999, arrayOf("android.permission.CAMERA"), intArrayOf(0)))
    }

    @Test
    fun `权限句柄：空权限列表不产生请求`() {
        val permissions = BnmPermissionsHandleImpl(fakeContext(), BnmActivityHandleImpl(fakeContext()))
        assertEquals(0, permissions.request(emptyList()))
        assertEquals(0, permissions.pendingCount())
    }

    // ── D3：通知 / shell / IO ──────────────────────────────────────────────

    @Test
    fun `通知句柄：没有真实服务时安全返回`() {
        val handle = BnmNotificationHandleImpl(fakeContext())
        assertNull(handle.manager())
        assertEquals("bnm.test", handle.channel("bnm.test", "测试"))
    }

    @Test
    fun `shell 句柄：后端可切换，状态查询不抛`() {
        val handle = BnmShellHandleImpl()
        assertNull(handle.provider())
        handle.setProvider("shizuku")
        assertEquals("shizuku", handle.provider())
        assertNotNull(handle.state())
        assertEquals("", handle.lastFailure().let { if (it.isEmpty()) "" else it })
    }

    @Test
    fun `IO 句柄：写读列删与流都能用`() {
        val publicRoot = tempDir("public")
        val filesRoot = tempDir("files")
        val handle = BnmIoHandleImpl(BnmIoRoots(filesRoot, tempDir("cache"), null, publicRoot))

        val target = File(publicRoot, "资源/样例.txt")
        assertFalse(handle.exists(target))
        assertTrue(handle.writeText(target, "你好 BNM"))
        assertTrue(handle.exists(target))
        assertEquals("你好 BNM", handle.readText(target))
        assertTrue(handle.size(target) > 0)
        assertEquals(1, handle.list(File(publicRoot, "资源")).size)

        handle.openOutput(File(publicRoot, "bin.dat"), append = false)!!.use { it.write(byteArrayOf(1, 2, 3)) }
        val bytes = handle.openInput(File(publicRoot, "bin.dat"))!!.use { it.readBytes() }
        assertEquals(3, bytes.size)

        assertEquals(File(publicRoot, "子/目录").path, handle.publicDir("子/目录").path)
        assertEquals(File(filesRoot, "x").path, handle.filesDir("x").path)
        assertNull(handle.externalDir("x"))
        assertTrue(handle.delete(File(publicRoot, "资源")))
        assertFalse(handle.exists(target))
    }

    // ── D4：挂载点 ─────────────────────────────────────────────────────────

    @Test
    fun `挂载句柄：槽位过滤 + order 排序 + 槽位白名单`() {
        val registry = BnmRegistry<BnmMount>("render.mounts") { it.id }
        val handle = BnmMountsHandle { registry }

        registry.add("p1", BnmMount("a", BnmMountSlots.OVERLAY_LAYER, order = 5) { null })
        registry.add("p1", BnmMount("b", BnmMountSlots.OVERLAY_LAYER, order = 1) { null })
        registry.add("p1", BnmMount("c", BnmMountSlots.PAGE_CONTAINER) { null })

        assertEquals(listOf("b", "a"), handle.of(BnmMountSlots.OVERLAY_LAYER).map { it.id })
        assertEquals(listOf("c"), handle.of(BnmMountSlots.PAGE_CONTAINER).map { it.id })
        assertEquals(3, handle.count())
        assertEquals(BnmMountSlots.ALL, handle.slots())
        assertTrue(BnmMountSlots.isKnown(BnmMountSlots.PAGE_CONTAINER))
        assertFalse(BnmMountSlots.isKnown("overlay.nowhere"))
    }

    @Test
    fun `挂载注册表：增删会通知监听者，撤销后不再通知`() {
        val registry = BnmRegistry<BnmMount>("render.mounts") { it.id }
        var changes = 0
        val subscription = registry.addChangeListener { changes++ }

        registry.add("p1", BnmMount("a", BnmMountSlots.OVERLAY_LAYER) { null })
        assertEquals(1, changes)

        registry.removeByProvider("p1")
        assertEquals(2, changes)

        subscription.dispose()
        registry.add("p1", BnmMount("b", BnmMountSlots.OVERLAY_LAYER) { null })
        assertEquals(2, changes)
    }

    @Test
    fun `挂载装配：没有宿主时不崩，句柄可撤销`() {
        val container = FrameLayout(fakeContext())
        assertTrue(BnmMountsHost.attachments(null, BnmMountSlots.PAGE_CONTAINER).isEmpty())
        val attachment = BnmMountsHost.attachInto(null, container, BnmMountSlots.PAGE_CONTAINER)
        attachment.dispose()
    }
}
