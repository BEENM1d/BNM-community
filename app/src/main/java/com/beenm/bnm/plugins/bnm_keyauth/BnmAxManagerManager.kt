package com.beenm.bnm.plugins.bnm_keyauth

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import com.beenm.bnm.BuildConfig
import com.beenm.bnm.core.PACKAGE_NAME_AXMANAGER
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuApplication

object BnmAxManagerManager {
    data class State(
        val available: Boolean,
        val permissionGranted: Boolean
    )

    private val serviceBinderRef = AtomicReference<IBinder?>()
    private val bindLatchRef = AtomicReference<CountDownLatch?>()
    private val lastFailureRef = AtomicReference("")
    private val lastPermissionGrantedRef = AtomicReference<Boolean?>(null)
    private val lastShouldShowRationaleRef = AtomicReference<Boolean?>(null)
    private val attachedBinderRef = AtomicReference<IBinder?>()
    private val attachAttemptedBinderRef = AtomicReference<IBinder?>()
    // queryState 的 TTL 缓存：状态刷新会高频调用，
    // 每次都同步 transact 查远端权限，远端挂死时会把主线程卡到 binder 超时。
    private const val QUERY_STATE_TTL_MS = 1_000L
    @Volatile
    private var cachedQueryStateAtMs = 0L
    @Volatile
    private var cachedQueryState: State? = null

    private val binderDeathRecipient = IBinder.DeathRecipient {
        Log.w(TAG, "service binder died")
        clearServiceBinder("service binder died")
    }

    private val callbackBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != CALLBACK_TRANSACTION_BINDER) {
                return false
            }
            val latch = bindLatchRef.getAndSet(null)
            val serviceBinder = data.readStrongBinder()
            val serverVersion = runCatching { data.readLong() }.getOrDefault(-1L)
            val nativeLibraryDir = runCatching { data.readString() }.getOrNull().orEmpty()
            if (serviceBinder == null) {
                setFailure("callback", IllegalStateException("received null service binder"))
                latch?.countDown()
                return true
            }
            attachServiceBinder(serviceBinder)
            ensureApplicationAttached(serviceBinder)
            lastFailureRef.set("")
            Log.w(
                TAG,
                "callback binder received version=$serverVersion nativeLibraryDir=$nativeLibraryDir " +
                    "alive=${serviceBinder.isBinderAlive}"
            )
            latch?.countDown()
            return true
        }
    }

    fun queryState(): State {
        val now = SystemClock.elapsedRealtime()
        cachedQueryState?.let { cached ->
            if (now - cachedQueryStateAtMs < QUERY_STATE_TTL_MS) return cached
        }
        val binder = currentAliveBinder() ?: return State(available = false, permissionGranted = false)
        ensureApplicationAttached(binder)
        val permissionGranted = runCatching {
            transactBoolean(binder, TRANSACTION_CHECK_SELF_PERMISSION)
        }.getOrElse {
            setFailure("queryState/checkSelfPermission", it)
            return State(available = false, permissionGranted = false)
        }
        lastPermissionGrantedRef.set(permissionGranted)
        lastFailureRef.set("")
        Log.i(TAG, "queryState available=true permissionGranted=$permissionGranted")
        return State(available = true, permissionGranted = permissionGranted).also { result ->
            cachedQueryState = result
            cachedQueryStateAtMs = now
        }
    }

    private fun invalidateQueryStateCache() {
        cachedQueryState = null
        cachedQueryStateAtMs = 0L
    }

    fun requestPermission(requestCode: Int) {
        ensureConnected()
        val binder = requireServiceBinder("requestPermission")
        ensureApplicationAttached(binder, forceRetry = true)
        runCatching {
            transactVoid(binder, TRANSACTION_REQUEST_PERMISSION) {
                writeInt(requestCode)
            }
        }.onFailure {
            setFailure("requestPermission", it)
            throw IllegalStateException("AXManager 请求授权失败", it)
        }.onSuccess {
            lastFailureRef.set("")
            Log.w(TAG, "requestPermission requestCode=$requestCode")
        }
    }

    fun shouldShowRationale(): Boolean {
        val binder = currentAliveBinder() ?: return false
        ensureApplicationAttached(binder)
        return runCatching {
            transactBoolean(binder, TRANSACTION_SHOULD_SHOW_RATIONALE)
        }.onFailure {
            setFailure("shouldShowRationale", it)
        }.getOrDefault(lastShouldShowRationaleRef.get() ?: false).also {
            lastShouldShowRationaleRef.set(it)
        }
    }

    fun ensureConnected() {
        requestBinderIfNeeded()
    }

    fun sendKeyEvent(keyCode: Int) {
        val commands = BnmShizukuKeyEventSupport.commandCandidatesFor(keyCode)
        var lastError: Throwable? = null
        commands.forEachIndexed { index, command ->
            val result = runCatching { runShellCommand(command) }
            result.onSuccess {
                lastFailureRef.set("")
                Log.w(
                    TAG,
                    "sendKeyEvent success keyCode=$keyCode " +
                        "commandIndex=${index + 1}/${commands.size} cmd=$command"
                )
                return
            }
            result.onFailure { error ->
                lastError = error
                Log.w(
                    TAG,
                    "sendKeyEvent candidate failed keyCode=$keyCode " +
                        "commandIndex=${index + 1}/${commands.size} cmd=$command reason=${error.message.orEmpty()}",
                    error
                )
            }
        }
        val failure = IllegalStateException(
            "all keyevent commands failed for keyCode=$keyCode: ${lastError?.message.orEmpty()}",
            lastError
        )
        setFailure("sendKeyEvent", failure)
        throw failure
    }

    fun runShellCommand(command: String) {
        val trimmed = command.trim()
        require(trimmed.isNotEmpty()) { "command must not be blank" }

        val binder = requireServiceBinder("runShellCommand")
        var process: IRemoteProcess? = null
        try {
            process = newProcess(binder, trimmed)
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                throw IllegalStateException("shell command failed(code=$exitCode): $trimmed")
            }
            lastFailureRef.set("")
            Log.w(TAG, "runShellCommand done exitCode=$exitCode cmd=$trimmed")
        } catch (error: Throwable) {
            setFailure("runShellCommand", error)
            throw IllegalStateException("AXManager 执行命令失败: ${error.message.orEmpty()}", error)
        } finally {
            runCatching { process?.destroy() }
        }
    }

    fun lastFailure(): String = lastFailureRef.get().orEmpty()

    fun unbind() {
        synchronized(lock) {
            val binder = serviceBinderRef.getAndSet(null)
            runCatching { binder?.unlinkToDeath(binderDeathRecipient, 0) }
            bindLatchRef.set(null)
            lastFailureRef.set("")
            lastPermissionGrantedRef.set(null)
            lastShouldShowRationaleRef.set(null)
            attachedBinderRef.set(null)
            attachAttemptedBinderRef.set(null)
            invalidateQueryStateCache()
        }
        Log.w(TAG, "unbind complete")
    }

    private val applicationBinder = object : IShizukuApplication.Stub() {
        override fun bindApplication(data: Bundle?) {
            val granted = data?.getBoolean(BIND_APPLICATION_PERMISSION_GRANTED, false) ?: false
            val rationale = data?.getBoolean(BIND_APPLICATION_SHOULD_SHOW_REQUEST_PERMISSION_RATIONALE, false) ?: false
            lastPermissionGrantedRef.set(granted)
            lastShouldShowRationaleRef.set(rationale)
            currentAliveBinder()?.let { attachedBinderRef.set(it) }
            invalidateQueryStateCache()
            Log.i(TAG, "bindApplication permissionGranted=$granted rationale=$rationale")
        }

        override fun dispatchRequestPermissionResult(requestCode: Int, data: Bundle?) {
            val allowed = data?.getBoolean(REQUEST_PERMISSION_REPLY_ALLOWED, false) ?: false
            val oneTime = data?.getBoolean(REQUEST_PERMISSION_REPLY_IS_ONETIME, false) ?: false
            lastPermissionGrantedRef.set(allowed)
            lastShouldShowRationaleRef.set(!allowed)
            currentAliveBinder()?.let { attachedBinderRef.set(it) }
            invalidateQueryStateCache()
            Log.i(TAG, "dispatchRequestPermissionResult requestCode=$requestCode allowed=$allowed oneTime=$oneTime")
        }

        override fun showPermissionConfirmation(
            requestUid: Int,
            requestPid: Int,
            requestPackageName: String?,
            requestCode: Int
        ) {
            Log.i(TAG, "showPermissionConfirmation uid=$requestUid pid=$requestPid package=$requestPackageName requestCode=$requestCode")
        }
    }

    private fun requireServiceBinder(action: String): IBinder {
        currentAliveBinder()?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            ensureConnected()
            throw IllegalStateException("AXManager 正在连接，$action 请稍后再试")
        }
        return ensureServiceBinderBlocking() ?: throw IllegalStateException("AXManager 未连接，$action 无法执行")
    }

    private fun ensureServiceBinderBlocking(): IBinder? {
        currentAliveBinder()?.let { return it }
        ensureConnected()
        val latch = bindLatchRef.get()
        if (latch != null) {
            val awaitOk = runCatching { latch.await(BIND_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
                .getOrElse { error ->
                    bindLatchRef.compareAndSet(latch, null)
                    setFailure("requestBinder/await", error)
                    false
                }
            if (!awaitOk) {
                bindLatchRef.compareAndSet(latch, null)
                setFailure(
                    "requestBinder/timeout",
                    IllegalStateException("timeout waiting binder callback")
                )
                return null
            }
        }
        val binder = currentAliveBinder()
        if (binder == null) {
            setFailure(
                "requestBinder/result",
                IllegalStateException("binder callback finished without alive binder")
            )
        }
        return binder
    }

    private fun currentAliveBinder(): IBinder? {
        return serviceBinderRef.get()?.takeIf { it.isBinderAlive }
    }

    private fun ensureApplicationAttached(serviceBinder: IBinder, forceRetry: Boolean = false) {
        if (attachedBinderRef.get() === serviceBinder && serviceBinder.isBinderAlive) {
            return
        }
        if (!forceRetry && attachAttemptedBinderRef.get() === serviceBinder) {
            return
        }

        synchronized(lock) {
            if (attachedBinderRef.get() === serviceBinder && serviceBinder.isBinderAlive) {
                return
            }
            if (!forceRetry && attachAttemptedBinderRef.get() === serviceBinder) {
                return
            }
            attachAttemptedBinderRef.set(serviceBinder)
        }

        runCatching {
            attachApplicationCompat(serviceBinder)
        }.onFailure { error ->
            Log.w(TAG, "ensureApplicationAttached failed: ${error.message.orEmpty()}", error)
        }
    }

    private fun attachApplicationCompat(serviceBinder: IBinder) {
        val errors = mutableListOf<String>()
        if (runAttachApplicationTransaction(serviceBinder, TRANSACTION_ATTACH_APPLICATION)) {
            return
        }
        errors += "code=$TRANSACTION_ATTACH_APPLICATION failed"
        if (runAttachApplicationTransaction(serviceBinder, TRANSACTION_ATTACH_APPLICATION_LEGACY)) {
            return
        }
        errors += "code=$TRANSACTION_ATTACH_APPLICATION_LEGACY failed"
        throw IllegalStateException(errors.joinToString(" | "))
    }

    private fun runAttachApplicationTransaction(serviceBinder: IBinder, code: Int): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR)
            data.writeStrongBinder(applicationBinder.asBinder())
            if (code == TRANSACTION_ATTACH_APPLICATION) {
                data.writeBundle(
                    Bundle().apply {
                        putString(ATTACH_APPLICATION_PACKAGE_NAME, BuildConfig.APPLICATION_ID)
                        putInt(ATTACH_APPLICATION_API_VERSION, SHIZUKU_SERVER_VERSION)
                    }
                )
            } else {
                data.writeString(BuildConfig.APPLICATION_ID)
            }
            if (!serviceBinder.transact(code, data, reply, 0)) {
                throw RemoteException("transact returned false, code=$code")
            }
            reply.readException()
            Log.i(TAG, "attachApplication sent code=$code package=${BuildConfig.APPLICATION_ID}")
            true
        } catch (error: Throwable) {
            Log.w(TAG, "attachApplication failed code=$code: ${error.message.orEmpty()}", error)
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun requestBinderIfNeeded(): CountDownLatch? {
        currentAliveBinder()?.let { return null }

        var latchToWait: CountDownLatch? = null
        var contextToStart: Context? = null
        var requestIntent: Intent? = null

        synchronized(lock) {
            currentAliveBinder()?.let { return null }

            bindLatchRef.get()?.let {
                latchToWait = it
                return@synchronized
            }

            val now = SystemClock.elapsedRealtime()
            if (now - lastBindRequestAtMs < REQUEST_BINDER_THROTTLE_MS) {
                return@synchronized
            }

            val context = resolveApplicationContext()
            if (context == null) {
                setFailure("requestBinder/context", IllegalStateException("application context unavailable"))
                return@synchronized
            }

            val latch = CountDownLatch(1)
            bindLatchRef.set(latch)
            latchToWait = latch
            contextToStart = context
            requestIntent = Intent(resolveRequestBinderAction())
                .setPackage(PACKAGE_NAME_AXMANAGER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(
                    EXTRA_DATA,
                    Bundle().apply {
                        putBinder(EXTRA_BINDER, callbackBinder)
                    }
                )
            lastBindRequestAtMs = now
        }

        val latch = latchToWait ?: return null
        val context = contextToStart
        val intent = requestIntent
        if (context != null && intent != null) {
            val started = runCatching {
                context.startActivity(intent)
                true
            }.getOrElse { error ->
                bindLatchRef.compareAndSet(latch, null)
                setFailure("requestBinder/startActivity", error)
                false
            }
            if (!started) {
                return null
            }
        }
        return latch
    }

    private fun resolveApplicationContext(): Context? {
        return runCatching {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val currentApplication = activityThreadClass
                .getDeclaredMethod("currentApplication")
                .invoke(null) as? Application
            currentApplication?.applicationContext
        }.getOrNull()
    }

    private fun resolveRequestBinderAction(): String {
        if (cachedRequestAction.isNotBlank()) {
            return cachedRequestAction
        }
        val action = runCatching {
            val runtimeClass = Class.forName(AX_RUNTIME_CLASS)
            val field = runtimeClass.getField(AX_RUNTIME_REQUEST_BINDER_FIELD)
            field.get(null) as? String
        }.getOrNull().orEmpty().ifBlank { DEFAULT_REQUEST_BINDER_ACTION }
        cachedRequestAction = action
        return action
    }

    private fun attachServiceBinder(binder: IBinder) {
        synchronized(lock) {
            val previous = serviceBinderRef.getAndSet(binder)
            if (previous != null && previous !== binder) {
                runCatching { previous.unlinkToDeath(binderDeathRecipient, 0) }
            }
            if (previous !== binder) {
                attachedBinderRef.set(null)
                attachAttemptedBinderRef.set(null)
            }
            runCatching {
                binder.linkToDeath(binderDeathRecipient, 0)
            }.onFailure {
                setFailure("attachServiceBinder/linkToDeath", it)
            }
        }
    }

    private fun clearServiceBinder(reason: String) {
        synchronized(lock) {
            val previous = serviceBinderRef.getAndSet(null)
            runCatching { previous?.unlinkToDeath(binderDeathRecipient, 0) }
            bindLatchRef.set(null)
            attachedBinderRef.set(null)
            attachAttemptedBinderRef.set(null)
        }
        lastFailureRef.set(reason)
    }

    private fun setFailure(action: String, throwable: Throwable) {
        if (!serviceBinderRef.get().let { it != null && it.isBinderAlive }) {
            clearServiceBinder("$action: ${throwable.message.orEmpty()}")
        }
        val message = "$action: ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}"
        lastFailureRef.set(message)
        Log.e(TAG, "AXManager failure action=$action", throwable)
    }

    private fun transactBoolean(serviceBinder: IBinder, code: Int): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR)
            if (!serviceBinder.transact(code, data, reply, 0)) {
                throw RemoteException("transact returned false, code=$code")
            }
            reply.readException()
            reply.readInt() != 0
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun transactVoid(serviceBinder: IBinder, code: Int, writer: Parcel.() -> Unit = {}) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR)
            data.writer()
            if (!serviceBinder.transact(code, data, reply, 0)) {
                throw RemoteException("transact returned false, code=$code")
            }
            reply.readException()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun newProcess(serviceBinder: IBinder, command: String): IRemoteProcess {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR)
            data.writeStringArray(arrayOf("sh", "-c", command))
            data.writeStringArray(null)
            data.writeString(null)
            if (!serviceBinder.transact(TRANSACTION_NEW_PROCESS, data, reply, 0)) {
                throw RemoteException("transact returned false, code=$TRANSACTION_NEW_PROCESS")
            }
            reply.readException()
            val binder = reply.readStrongBinder()
                ?: throw IllegalStateException("newProcess returned null binder")
            IRemoteProcess.Stub.asInterface(binder)
                ?: throw IllegalStateException("newProcess returned invalid process binder")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private const val TAG = "BNM_AxManager"
    private const val SERVICE_DESCRIPTOR = "frb.axeron.server.IAxeronService"
    private const val AX_RUNTIME_CLASS = "frb.axeron.AxRuntime"
    private const val AX_RUNTIME_REQUEST_BINDER_FIELD = "REQUEST_BINDER"
    private const val DEFAULT_REQUEST_BINDER_ACTION = "AxRuntime.REQUEST_BINDER"

    private const val EXTRA_DATA = "data"
    private const val EXTRA_BINDER = "binder"

    private const val CALLBACK_TRANSACTION_BINDER = 1
    private const val BIND_TIMEOUT_SECONDS = 5L
    private const val REQUEST_BINDER_THROTTLE_MS = 800L

    private const val TRANSACTION_REQUEST_PERMISSION = 19
    private const val TRANSACTION_CHECK_SELF_PERMISSION = 20
    private const val TRANSACTION_SHOULD_SHOW_RATIONALE = 21
    private const val TRANSACTION_ATTACH_APPLICATION = 22
    private const val TRANSACTION_NEW_PROCESS = 23
    private const val TRANSACTION_ATTACH_APPLICATION_LEGACY = 14

    private const val BIND_APPLICATION_PERMISSION_GRANTED = "shizuku:attach-reply-permission-granted"
    private const val BIND_APPLICATION_SHOULD_SHOW_REQUEST_PERMISSION_RATIONALE = "shizuku:attach-reply-should-show-request-permission-rationale"
    private const val REQUEST_PERMISSION_REPLY_ALLOWED = "shizuku:request-permission-reply-allowed"
    private const val REQUEST_PERMISSION_REPLY_IS_ONETIME = "shizuku:request-permission-reply-is-onetime"
    private const val ATTACH_APPLICATION_PACKAGE_NAME = "shizuku:attach-package-name"
    private const val ATTACH_APPLICATION_API_VERSION = "shizuku:attach-api-version"
    private const val SHIZUKU_SERVER_VERSION = 13

    private val lock = Any()
    @Volatile
    private var cachedRequestAction: String = ""
    @Volatile
    private var lastBindRequestAtMs: Long = 0L
}
