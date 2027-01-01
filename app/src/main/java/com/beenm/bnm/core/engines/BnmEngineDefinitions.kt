package com.beenm.bnm.core.engines

import com.beenm.bnm.core.kernel.BnmServiceDefinition

/**
 * P3 的引擎 seam 定义。
 *
 * key 一旦发布就视为公开契约：外部插件按这些 key 提供/替换实现。
 */
object BnmEngineDefinitions {
    val completion = BnmServiceDefinition<BnmCompletionEngine>(
        "engine.completion", 1, "命令补全 / JSON 编辑器上下文"
    )
    val bct = BnmServiceDefinition<BnmBctEngine>(
        "engine.bct", 1, "BCT 行序列执行器"
    )
    val update = BnmServiceDefinition<BnmUpdateEngine>(
        "engine.update", 1, "远端更新策略检查"
    )
    val analytics = BnmServiceDefinition<BnmAnalyticsEngine>(
        "engine.analytics", 1, "匿名统计与前后台心跳"
    )
    val security = BnmServiceDefinition<BnmSecurityEngine>(
        "engine.security", 1, "运行环境 / 签名 / 完整性校验"
    )
    val keyAuth = BnmServiceDefinition<BnmKeyAuthEngine>(
        "engine.keyauth", 1, "Shizuku / AXManager 授权路由"
    )
    val shellBackends = BnmServiceDefinition<BnmShellBackendEngine>(
        "engine.shell-backends", 1, "Shell 后端枚举与执行"
    )
    val overlayPanelRenderers = BnmServiceDefinition<BnmOverlayPanelRendererEngine>(
        "engine.overlay-panel-renderers", 1, "悬浮面板渲染器"
    )
    val dialogs = BnmServiceDefinition<BnmDialogEngine>(
        "engine.dialogs", 1, "统一对话框"
    )
    val assets = BnmServiceDefinition<BnmAssetEngine>(
        "engine.assets", 1, "资源覆盖 / 任意 IO"
    )
    val notify = BnmServiceDefinition<BnmNotifyEngine>(
        "engine.notify", 1, "Toast / 系统通知"
    )
    val accessibility = BnmServiceDefinition<BnmAccessibilityEngine>(
        "engine.accessibility", 1, "无障碍节点、输入与事件实现"
    )

    val all: List<BnmServiceDefinition<*>> = listOf(
        completion, bct, update, analytics, security, keyAuth,
        shellBackends, overlayPanelRenderers, dialogs, assets, notify, accessibility
    )
}
