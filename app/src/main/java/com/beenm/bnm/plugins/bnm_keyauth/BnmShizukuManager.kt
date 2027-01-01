package com.beenm.bnm.plugins.bnm_keyauth

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import com.beenm.bnm.BuildConfig
import com.beenm.bnm.core.shizuku.IBnmShellService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import rikka.shizuku.Shizuku

object BnmShizukuManager {
    data class State(
        val available: Boolean,
        val permissionGranted: Boolean
    )

    private const val USER_SERVICE_TAG = "bnm_shell_service_v2"
    private const val USER_SERVICE_VERSION = 2

    private val serviceRef = AtomicReference<IBnmShellService?>()
    private val bindLatchRef = AtomicReference<CountDownLatch?>()
    private val lastErrorRef = AtomicReference("")
    private val prewarmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "BNM-Shizuku-Prewarm").apply { isDaemon = true }
    }
    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(
            BuildConfig.APPLICATION_ID,
            BnmShellUserService::class.java.name
        )
    )
        .tag("${USER_SERVICE_TAG}_${BuildConfig.BUILD_TYPE}")
        .daemon(false)
        .processNameSuffix("bnm_shell")
        .debuggable(BuildConfig.DEBUG)
        .version(USER_SERVICE_VERSION)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            lastErrorRef.set("")
            val shellService = IBnmShellService.Stub.asInterface(service)
            Log.w(
                TAG,
                "onServiceConnected name=$name alive=${service.isBinderAlive} " +
                    "descriptor=${runCatching { service.interfaceDescriptor }.getOrNull().orEmpty()}"
            )
            serviceRef.set(shellService)
            runCatching {
                service.linkToDeath({
                    lastErrorRef.set("Shizuku 用户服务已断开，正在等待下次自动重连")
                    Log.w(TAG, "user service binder died")
                    serviceRef.compareAndSet(shellService, null)
                    bindLatchRef.getAndSet(null)?.countDown()
                }, 0)
            }.onFailure { error ->
                Log.w(TAG, "linkToDeath failed reason=${error.message.orEmpty()}")
            }
            bindLatchRef.getAndSet(null)?.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            lastErrorRef.set("user service disconnected: $name")
            Log.w(TAG, "onServiceDisconnected name=$name")
            serviceRef.set(null)
        }
    }

    fun lastFailureMessage(): String = lastErrorRef.get().orEmpty()

    fun isAvailable(): Boolean {
        return queryState().available
    }

    fun hasPermission(): Boolean {
        return queryState().permissionGranted
    }

    fun prewarmAsync() {
        prewarmExecutor.execute {
            runCatching {
                val state = queryState()
                if (state.available && state.permissionGranted) {
                    bindIfNeeded()
                }
            }.onFailure { error ->
                Log.w(TAG, "prewarm failed reason=${error.message.orEmpty()}")
            }
        }
    }

    fun queryState(): State {
        return safeShizukuCall("queryState", State(available = false, permissionGranted = false)) {
            if (Shizuku.isPreV11()) {
                State(available = false, permissionGranted = false)
            } else {
                val available = Shizuku.pingBinder()
                if (!available && lastErrorRef.get().isBlank()) {
                    lastErrorRef.set("Shizuku 服务未连接：请打开 Shizuku 并确认已启动")
                }
                val permissionGranted = available &&
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                State(available = available, permissionGranted = permissionGranted)
            }
        }
    }

    fun requestPermission(requestCode: Int) {
        checkAvailable()
        try {
            Log.w(TAG, "requestPermission requestCode=$requestCode")
            Shizuku.requestPermission(requestCode)
        } catch (error: Throwable) {
            lastErrorRef.set("requestPermission: ${error.message.orEmpty()}")
            Log.e(TAG, "requestPermission failed requestCode=$requestCode", error)
            throw IllegalStateException("Shizuku 接口异常，请重启 Shizuku 后重试", error)
        }
    }

    fun shouldShowRequestPermissionRationale(): Boolean {
        return safeShizukuCall("shouldShowRequestPermissionRationale", false) {
            if (!isAvailable()) false else Shizuku.shouldShowRequestPermissionRationale()
        }
    }

    fun addBinderReceivedListenerSticky(listener: Shizuku.OnBinderReceivedListener): Boolean {
        return safeShizukuCall("addBinderReceivedListenerSticky", false) {
            Shizuku.addBinderReceivedListenerSticky(listener)
            true
        }
    }

    fun removeBinderReceivedListener(listener: Shizuku.OnBinderReceivedListener) {
        safeShizukuCall("removeBinderReceivedListener", Unit) {
            Shizuku.removeBinderReceivedListener(listener)
        }
    }

    fun addBinderDeadListener(listener: Shizuku.OnBinderDeadListener): Boolean {
        return safeShizukuCall("addBinderDeadListener", false) {
            Shizuku.addBinderDeadListener(listener)
            true
        }
    }

    fun removeBinderDeadListener(listener: Shizuku.OnBinderDeadListener) {
        safeShizukuCall("removeBinderDeadListener", Unit) {
            Shizuku.removeBinderDeadListener(listener)
        }
    }

    fun addRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener): Boolean {
        return safeShizukuCall("addRequestPermissionResultListener", false) {
            Shizuku.addRequestPermissionResultListener(listener)
            true
        }
    }

    fun removeRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener) {
        safeShizukuCall("removeRequestPermissionResultListener", Unit) {
            Shizuku.removeRequestPermissionResultListener(listener)
        }
    }

    fun registerListeners(
        onBinderReceived: () -> Unit,
        onBinderDead: () -> Unit,
        onPermissionResult: (requestCode: Int, grantResult: Int) -> Unit
    ): () -> Unit {
        val binderReceivedListener = Shizuku.OnBinderReceivedListener { onBinderReceived() }
        val binderDeadListener = Shizuku.OnBinderDeadListener { onBinderDead() }
        val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            onPermissionResult(requestCode, grantResult)
        }
        addBinderReceivedListenerSticky(binderReceivedListener)
        addBinderDeadListener(binderDeadListener)
        addRequestPermissionResultListener(permissionListener)
        return {
            removeBinderReceivedListener(binderReceivedListener)
            removeBinderDeadListener(binderDeadListener)
            removeRequestPermissionResultListener(permissionListener)
        }
    }

    @Throws(IllegalStateException::class, RemoteException::class)
    fun sendKeyEvent(keyCode: Int) {
        Log.w(TAG, "sendKeyEvent request keyCode=$keyCode")
        var lastFailure: Throwable? = null
        repeat(REMOTE_CALL_ATTEMPTS) { attempt ->
            val service = runCatching { bindIfNeeded(forceRebind = attempt > 0) }
                .getOrElse { error ->
                    lastFailure = error
                    return@repeat
                }
            val result = runCatching { service.sendKeyEvent(keyCode) }
            if (result.getOrDefault(false)) {
                lastErrorRef.set("")
                Log.w(TAG, "sendKeyEvent acknowledged keyCode=$keyCode attempt=${attempt + 1}")
                return
            }
            lastFailure = result.exceptionOrNull() ?: IllegalStateException("input keyevent $keyCode returned false")
            serviceRef.set(null)
            sleepQuietly(RETRY_BACKOFF_MS * (attempt + 1))
        }
        val message = "Shizuku 按键发送失败，已自动重试：${lastFailure?.message.orEmpty()}"
        lastErrorRef.set(message)
        throw IllegalStateException(message, lastFailure)
    }

    @Throws(IllegalStateException::class, RemoteException::class)
    fun runShellCommand(command: String) {
        val trimmed = command.trim()
        require(trimmed.isNotEmpty()) { "command must not be blank" }
        Log.w(TAG, "runShellCommand request cmd=$trimmed")
        var lastFailure: Throwable? = null
        repeat(REMOTE_CALL_ATTEMPTS) { attempt ->
            val service = runCatching { bindIfNeeded(forceRebind = attempt > 0) }
                .getOrElse { error ->
                    lastFailure = error
                    return@repeat
                }
            val result = runCatching { service.runShellCommand(trimmed) }
            if (result.getOrDefault(false)) {
                lastErrorRef.set("")
                Log.w(TAG, "runShellCommand acknowledged cmd=$trimmed attempt=${attempt + 1}")
                return
            }
            lastFailure = result.exceptionOrNull() ?: IllegalStateException("runShellCommand returned false: $trimmed")
            serviceRef.set(null)
            sleepQuietly(RETRY_BACKOFF_MS * (attempt + 1))
        }
        val message = "Shizuku 命令执行失败，已自动重试：${lastFailure?.message.orEmpty()}"
        lastErrorRef.set(message)
        throw IllegalStateException(message, lastFailure)
    }

    fun unbind() {
        if (!isAvailable()) {
            serviceRef.set(null)
            return
        }
        unbindUserServiceQuietly(remove = true)
    }

    private fun bindIfNeeded(forceRebind: Boolean = false): IBnmShellService {
        checkAvailable()
        if (!hasPermission()) {
            lastErrorRef.set("Shizuku 未授权")
            throw IllegalStateException("Shizuku 未授权")
        }
        if (!forceRebind) {
            serviceRef.get()?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            lastErrorRef.set("Shizuku 正在后台连接，请稍后重试")
            prewarmAsync()
            throw IllegalStateException("Shizuku 正在后台连接，请稍后重试")
        }

        synchronized(this) {
            if (forceRebind) {
                unbindUserServiceQuietly(remove = false)
            } else {
                serviceRef.get()?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
            }
            var lastFailure: Throwable? = null
            repeat(BIND_ATTEMPTS) { attempt ->
                val latch = CountDownLatch(1)
                bindLatchRef.set(latch)
                Log.w(
                    TAG,
                    "bindIfNeeded start attempt=${attempt + 1}/$BIND_ATTEMPTS buildType=${BuildConfig.BUILD_TYPE} " +
                        "tag=${USER_SERVICE_TAG}_${BuildConfig.BUILD_TYPE} version=$USER_SERVICE_VERSION force=$forceRebind"
                )
                runCatching { Shizuku.bindUserService(userServiceArgs, connection) }
                    .onFailure { error ->
                        lastFailure = error
                        bindLatchRef.compareAndSet(latch, null)
                        Log.e(TAG, "bindUserService failed attempt=${attempt + 1}", error)
                    }
                val service = serviceRef.get()?.takeIf { it.asBinder().isBinderAlive }
                if (service != null) return service
                if (bindLatchRef.get() === latch && !latch.await(BIND_WAIT_MS, TimeUnit.MILLISECONDS)) {
                    bindLatchRef.compareAndSet(latch, null)
                    lastFailure = IllegalStateException("等待用户服务超时 ${BIND_WAIT_MS}ms")
                    Log.w(TAG, "bindIfNeeded timeout attempt=${attempt + 1}/$BIND_ATTEMPTS")
                    unbindUserServiceQuietly(remove = false)
                    sleepQuietly(RETRY_BACKOFF_MS * (attempt + 1))
                }
                serviceRef.get()?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
            }
            val message = "Shizuku 用户服务连接超时，已自动重试 $BIND_ATTEMPTS 次"
            lastErrorRef.set("$message：${lastFailure?.message.orEmpty()}")
            Log.e(TAG, "bindIfNeeded failed after retries", lastFailure)
            throw IllegalStateException(message, lastFailure)
        }
    }

    private fun unbindUserServiceQuietly(remove: Boolean) {
        runCatching { Shizuku.unbindUserService(userServiceArgs, connection, remove) }
            .onFailure { Log.w(TAG, "unbindUserService failed remove=$remove reason=${it.message.orEmpty()}") }
        serviceRef.set(null)
        bindLatchRef.getAndSet(null)?.countDown()
    }

    private fun sleepQuietly(delayMs: Long) {
        runCatching { Thread.sleep(delayMs.coerceAtLeast(0L)) }
    }

    private fun checkAvailable() {
        val state = queryState()
        if (safeShizukuCall("isPreV11", false) { Shizuku.isPreV11() }) {
            lastErrorRef.set("Shizuku 版本过旧")
            throw IllegalStateException("Shizuku 版本过旧，不支持当前接入方式")
        }
        if (!state.available) {
            if (lastErrorRef.get().isBlank()) {
                lastErrorRef.set("Shizuku 未运行或未安装")
            }
            throw IllegalStateException("Shizuku 未运行或未安装")
        }
    }

    private inline fun <T> safeShizukuCall(action: String, fallback: T, block: () -> T): T {
        return runCatching(block)
            .onFailure { error ->
                serviceRef.set(null)
                bindLatchRef.set(null)
                val summary = "$action: ${error.javaClass.simpleName}: ${error.message.orEmpty()}".trim()
                lastErrorRef.set(summary)
                Log.e(TAG, "safeShizukuCall failed action=$action reason=${error.message}", error)
            }
            .getOrDefault(fallback)
    }

    private const val TAG = "BNM_Shizuku"
    private const val BIND_ATTEMPTS = 3
    private const val BIND_WAIT_MS = 4_000L
    private const val REMOTE_CALL_ATTEMPTS = 2
    private const val RETRY_BACKOFF_MS = 220L
}
