package com.beenm.bnm.plugins.bnm_keyauth

import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmKeyAuthProviderContribution
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest
import com.beenm.bnm.core.PACKAGE_NAME_AXMANAGER
import com.beenm.bnm.core.PACKAGE_NAME_SHIZUKU
import com.beenm.bnm.core.VALUE_KEY_AUTH_PROVIDER_AXMANAGER
import com.beenm.bnm.core.VALUE_KEY_AUTH_PROVIDER_SHIZUKU
import com.beenm.bnm.core.engines.BnmEngineDefinitions
import com.beenm.bnm.core.engines.BnmKeyAuthEngine
import com.beenm.bnm.core.engines.BnmKeyAuthProvider
import com.beenm.bnm.core.engines.BnmKeyAuthState
import com.beenm.bnm.core.engines.BnmShellBackend
import com.beenm.bnm.core.engines.BnmShellBackendEngine

/**
 * 密钥授权插件：Shizuku / AX 管理器的实现、监听和 Shell 后端全部属于这里。
 *
 * 内核只通过 `engine.keyauth` / `engine.shell-backends` 取能力，不认识任何
 * 具体授权实现；替换授权后端只需覆盖这两个服务。
 */
object BnmKeyAuthPlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.keyauth",
        name = "密钥授权引擎",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "Shizuku / AXManager 双引擎、权限监听与 Shell 后端"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.provide(BnmEngineDefinitions.keyAuth, PluginKeyAuthEngine)
        ctx.provide(BnmEngineDefinitions.shellBackends, PluginShellBackendEngine)
        ctx.reg.keyAuthProviders.add(
            ctx.pluginId,
            BnmKeyAuthProviderContribution(
                id = VALUE_KEY_AUTH_PROVIDER_SHIZUKU,
                title = "Shizuku",
                packageName = PACKAGE_NAME_SHIZUKU,
                order = 10
            )
        )
        ctx.reg.keyAuthProviders.add(
            ctx.pluginId,
            BnmKeyAuthProviderContribution(
                id = VALUE_KEY_AUTH_PROVIDER_AXMANAGER,
                title = "AX 管理器",
                packageName = PACKAGE_NAME_AXMANAGER,
                order = 20
            )
        )
    }
}

private object PluginKeyAuthEngine : BnmKeyAuthEngine {
    override fun normalizeProvider(raw: String?): String = BnmKeyAuthRouterImpl.normalizeProvider(raw)

    override fun queryState(provider: String?): BnmKeyAuthState =
        BnmKeyAuthRouterImpl.queryState(provider)

    override fun requestPermission(provider: String?, requestCode: Int) =
        BnmKeyAuthRouterImpl.requestPermission(provider, requestCode)

    override fun ensureConnected(provider: String?) = BnmKeyAuthRouterImpl.ensureConnected(provider)

    override fun shouldShowRationale(provider: String?): Boolean =
        BnmKeyAuthRouterImpl.shouldShowRationale(provider)

    override fun sendKeyEvent(provider: String?, keyCode: Int) =
        BnmKeyAuthRouterImpl.sendKeyEvent(provider, keyCode)

    override fun runShellCommand(provider: String?, command: String) =
        BnmKeyAuthRouterImpl.runShellCommand(provider, command)

    override fun lastFailure(provider: String?): String = BnmKeyAuthRouterImpl.lastFailure(provider)

    override fun unbind(provider: String?) = BnmKeyAuthRouterImpl.unbind(provider)

    override fun registerShizukuListeners(
        onBinderReceived: () -> Unit,
        onBinderDead: () -> Unit,
        onPermissionResult: (requestCode: Int, grantResult: Int) -> Unit
    ): () -> Unit = BnmShizukuManager.registerListeners(
        onBinderReceived = onBinderReceived,
        onBinderDead = onBinderDead,
        onPermissionResult = onPermissionResult
    )

    override fun providers(): List<BnmKeyAuthProvider> = listOf(
        BnmKeyAuthProvider(VALUE_KEY_AUTH_PROVIDER_SHIZUKU, "Shizuku", PACKAGE_NAME_SHIZUKU),
        BnmKeyAuthProvider(VALUE_KEY_AUTH_PROVIDER_AXMANAGER, "AX 管理器", PACKAGE_NAME_AXMANAGER)
    )
}

private object PluginShellBackendEngine : BnmShellBackendEngine {
    override fun backends(): List<BnmShellBackend> = listOf(
        BnmShellBackend(
            VALUE_KEY_AUTH_PROVIDER_SHIZUKU,
            "Shizuku",
            BnmShizukuManager.queryState().let { it.available && it.permissionGranted }
        ),
        BnmShellBackend(
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER,
            "AX 管理器",
            BnmAxManagerManager.queryState().let { it.available && it.permissionGranted }
        )
    )

    override fun execute(backend: String, command: String): Boolean = runCatching {
        when (BnmKeyAuthRouterImpl.normalizeProvider(backend)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.runShellCommand(command)
            else -> BnmShizukuManager.runShellCommand(command)
        }
    }.isSuccess

    override fun sendKeyEvent(backend: String, keyCode: Int): Boolean = runCatching {
        when (BnmKeyAuthRouterImpl.normalizeProvider(backend)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.sendKeyEvent(keyCode)
            else -> BnmShizukuManager.sendKeyEvent(keyCode)
        }
    }.isSuccess
}
