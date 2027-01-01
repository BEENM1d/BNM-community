package com.beenm.bnm.core.engines

import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.kernel.BnmServiceDefinition
import org.json.JSONArray
import org.json.JSONObject

/**
 * 宿主提供给所有插件的统一引擎门面。
 *
 * 用法：
 * ```
 * val completion = host.engines.completion          // 缺失直接抛
 * val bct = host.engines.bctOrNull()                 // 可选探测
 * ```
 *
 * 这里没有任何具体实现，只有 key → 服务表的解析。
 */
class BnmEngines internal constructor(private val host: BnmHost) {

    fun <T : Any> require(definition: BnmServiceDefinition<T>): T =
        host.services.getAs<T>(definition.key)
            ?: throw IllegalStateException(
                "缺少引擎服务：" + definition.key + "（apiVersion=" + definition.apiVersion + "）"
            )

    fun <T : Any> orNull(definition: BnmServiceDefinition<T>): T? =
        host.services.getAs<T>(definition.key)

    val completion: BnmCompletionEngine get() = require(BnmEngineDefinitions.completion)
    val bct: BnmBctEngine get() = require(BnmEngineDefinitions.bct)
    val update: BnmUpdateEngine get() = require(BnmEngineDefinitions.update)
    val analytics: BnmAnalyticsEngine get() = require(BnmEngineDefinitions.analytics)
    val security: BnmSecurityEngine get() = require(BnmEngineDefinitions.security)
    val keyAuth: BnmKeyAuthEngine get() = require(BnmEngineDefinitions.keyAuth)
    val shellBackends: BnmShellBackendEngine get() = require(BnmEngineDefinitions.shellBackends)
    val overlayPanelRenderers: BnmOverlayPanelRendererEngine
        get() = require(BnmEngineDefinitions.overlayPanelRenderers)
    val dialogs: BnmDialogEngine get() = require(BnmEngineDefinitions.dialogs)
    val assets: BnmAssetEngine get() = require(BnmEngineDefinitions.assets)
    val notify: BnmNotifyEngine get() = require(BnmEngineDefinitions.notify)
    val accessibility: BnmAccessibilityEngine get() = require(BnmEngineDefinitions.accessibility)

    fun completionOrNull(): BnmCompletionEngine? = orNull(BnmEngineDefinitions.completion)
    fun bctOrNull(): BnmBctEngine? = orNull(BnmEngineDefinitions.bct)
    fun updateOrNull(): BnmUpdateEngine? = orNull(BnmEngineDefinitions.update)
    fun analyticsOrNull(): BnmAnalyticsEngine? = orNull(BnmEngineDefinitions.analytics)
    fun securityOrNull(): BnmSecurityEngine? = orNull(BnmEngineDefinitions.security)
    fun keyAuthOrNull(): BnmKeyAuthEngine? = orNull(BnmEngineDefinitions.keyAuth)
    fun shellBackendsOrNull(): BnmShellBackendEngine? = orNull(BnmEngineDefinitions.shellBackends)
    fun overlayPanelRenderersOrNull(): BnmOverlayPanelRendererEngine? =
        orNull(BnmEngineDefinitions.overlayPanelRenderers)
    fun dialogsOrNull(): BnmDialogEngine? = orNull(BnmEngineDefinitions.dialogs)
    fun assetsOrNull(): BnmAssetEngine? = orNull(BnmEngineDefinitions.assets)
    fun notifyOrNull(): BnmNotifyEngine? = orNull(BnmEngineDefinitions.notify)
    fun accessibilityOrNull(): BnmAccessibilityEngine? = orNull(BnmEngineDefinitions.accessibility)

    /** 内省：哪些 seam 已提供、由谁提供。 */
    fun describe(): JSONArray {
        val array = JSONArray()
        BnmEngineDefinitions.all.forEach { definition ->
            val item = JSONObject()
            item.put("key", definition.key)
            item.put("apiVersion", definition.apiVersion)
            item.put("description", definition.description)
            item.put("provided", host.services.has(definition.key))
            item.put("provider", host.services.providerOf(definition.key).orEmpty())
            array.put(item)
        }
        return array
    }
}
