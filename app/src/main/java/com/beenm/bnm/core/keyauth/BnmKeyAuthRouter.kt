package com.beenm.bnm.core.keyauth

import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.VALUE_KEY_AUTH_PROVIDER_AXMANAGER
import com.beenm.bnm.core.VALUE_KEY_AUTH_PROVIDER_SHIZUKU
import com.beenm.bnm.core.engines.BnmKeyAuthEngine
import com.beenm.bnm.core.engines.BnmKeyAuthState

/**
 * 授权门面：只查 `engine.keyauth`，不内嵌任何后端实现。
 *
 * 未提供引擎时返回中性的不可用状态，绝不在这里回落成 Shizuku / AXManager 代码。
 */
object BnmKeyAuthRouter {
    private fun engine(): BnmKeyAuthEngine? = BnmHost.instanceOrNull()?.engines?.keyAuthOrNull()

    fun normalizeProvider(raw: String?): String =
        engine()?.normalizeProvider(raw) ?: when (raw?.trim()?.lowercase()) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> VALUE_KEY_AUTH_PROVIDER_AXMANAGER
            else -> VALUE_KEY_AUTH_PROVIDER_SHIZUKU
        }

    fun queryState(provider: String?): BnmKeyAuthState =
        engine()?.queryState(provider) ?: BnmKeyAuthState(false, false)

    fun requestPermission(provider: String?, requestCode: Int) {
        engine()?.requestPermission(provider, requestCode)
    }

    fun ensureConnected(provider: String?) {
        engine()?.ensureConnected(provider)
    }

    fun shouldShowRationale(provider: String?): Boolean =
        engine()?.shouldShowRationale(provider) ?: false

    fun sendKeyEvent(provider: String?, keyCode: Int) {
        engine()?.sendKeyEvent(provider, keyCode)
    }

    fun runShellCommand(provider: String?, command: String) {
        engine()?.runShellCommand(provider, command)
    }

    fun lastFailure(provider: String?): String = engine()?.lastFailure(provider).orEmpty()

    fun unbind(provider: String?) {
        engine()?.unbind(provider)
    }

    fun registerShizukuListeners(
        onBinderReceived: () -> Unit,
        onBinderDead: () -> Unit,
        onPermissionResult: (requestCode: Int, grantResult: Int) -> Unit
    ): () -> Unit = engine()?.registerShizukuListeners(
        onBinderReceived,
        onBinderDead,
        onPermissionResult
    ) ?: {}
}
