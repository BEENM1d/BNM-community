package com.beenm.bnm.core.engines

import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityEvent
import com.beenm.bnm.core.BnmAccessibilityService
import com.beenm.bnm.core.BnmOverlayPanelHost
import java.io.File
import java.io.InputStream

/**
 * 引擎 seam 的公共契约（P3）。
 *
 * 这里只放**接口 + DTO**，不放任何具体实现：
 *   - 每个引擎由 `engine.<name>` 这个稳定 key 提供；
 *   - 插件通过 `ctx.provide` 注册默认实现，外部插件可用 `ctx.provideOrOverride` 顶掉；
 *   - 消费者只认接口，不 import 具体实现，因此换一个提供方就换掉整个能力。
 */

// ── engine.completion ──────────────────────────────────────────────────────

enum class BnmCompletionMode {
    UNINITIALIZED,
    ONLY_COMMAND_NAME,
    UNKNOWN_COMMAND,
    COMMAND_WITH_PATTERN,
    UNKNOWN_PATTERN
}

enum class BnmTexturePreviewCategory {
    BLOCK,
    ITEM,
    ENTITY,
    PARTICLE
}

data class BnmCompletionCandidate(
    val label: String,
    val insertText: String,
    val previewCategory: BnmTexturePreviewCategory? = null,
    val previewKey: String = "",
    val confirmWithSpaceOnExactMatch: Boolean = false,
    val description: String = "",
    val title: String = ""
)

data class BnmCompletionResult(
    val mode: BnmCompletionMode,
    val prompt: String,
    val help: String,
    val canFinish: Boolean,
    val candidates: List<BnmCompletionCandidate>,
    /** 与悬浮窗提示条第一行一致的结构信息，例如 `/give <targets> <item> [amount]`。 */
    val structure: String = "",
    /** 与参考物一致的“当前参数 / 诊断”信息，提示条会用警示色单独绘制。 */
    val notice: String = ""
)

data class BnmJsonSnippet(
    val label: String,
    val value: String
)

data class BnmJsonEditorContext(
    val replacementPrefix: String,
    val replacementSuffix: String,
    val currentValue: String,
    val template: String,
    val validateAsJson: Boolean,
    val snippets: List<BnmJsonSnippet>
)

interface BnmCompletionEngine {
    fun complete(source: String): BnmCompletionResult

    fun commandNameCandidates(part: String): List<BnmCompletionCandidate> =
        complete(part).candidates

    fun commandDescriptionForName(commandName: String): String = ""

    fun findJsonEditorContext(source: String): BnmJsonEditorContext? = null

    fun shouldShowOver(source: String): Boolean = false
}

// ── engine.bct ─────────────────────────────────────────────────────────────

data class BnmBctProgress(
    val index: Int,
    val total: Int,
    val line: String
)

enum class BnmBctStatus {
    COMPLETED,
    CANCELLED,
    FAILED
}

data class BnmBctExecutionResult(
    val status: BnmBctStatus,
    val completedSteps: Int = 0,
    val error: String = ""
) {
    val ok: Boolean get() = status == BnmBctStatus.COMPLETED
}

interface BnmBctEngine {
    fun execute(
        lines: List<String>,
        onProgress: (BnmBctProgress) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): BnmBctExecutionResult

    fun isRunning(): Boolean = false

    fun cancel(): Boolean = false
}

// ── engine.update ──────────────────────────────────────────────────────────

data class RemoteUpdateInfo(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val latestApkMd5: String,
    val forceUpdate: Boolean,
    val allowSkip: Boolean,
    val title: String,
    val message: String,
    val downloadUrl: String
)

data class RemoteAnnouncementInfo(
    val enabled: Boolean,
    val id: String,
    val title: String,
    val message: String,
    val updatedAt: String
)

data class RemotePolicy(
    val appEnabled: Boolean,
    val disabledReason: String,
    val update: RemoteUpdateInfo?,
    val announcement: RemoteAnnouncementInfo?
)

data class UpdateDownloadProgress(
    val ratio: Float,
    val text: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L
) {
    val percent: Int get() = (ratio.coerceIn(0f, 1f) * 100f).toInt().coerceIn(0, 100)
    val detailText: String get() = when {
        totalBytes > 0L -> formatUpdateBytes(downloadedBytes) + " / " + formatUpdateBytes(totalBytes)
        downloadedBytes > 0L -> "已下载 " + formatUpdateBytes(downloadedBytes)
        else -> text
    }
}

private fun formatUpdateBytes(bytes: Long): String {
    val safeBytes = bytes.coerceAtLeast(0L).toDouble()
    val mb = safeBytes / 1024.0 / 1024.0
    return if (mb >= 1.0) {
        String.format(java.util.Locale.US, "%.1f MB", mb)
    } else {
        String.format(java.util.Locale.US, "%.0f KB", safeBytes / 1024.0)
    }
}

interface BnmUpdateEngine {
    /** 拉取远端策略；失败时返回 Result.failure，不吞异常。 */
    fun check(context: Context, endpoint: String, apkMd5: String): Result<RemotePolicy>

    fun defaultEndpoint(): String

    fun normalizeEndpoint(raw: String?): String

    fun installedApkMd5(context: Context): String

    fun resolveIdentity(update: RemoteUpdateInfo): String

    fun hasUsableUpdate(update: RemoteUpdateInfo, currentVersionCode: Int): Boolean

    fun shouldShowVersionReminder(
        update: RemoteUpdateInfo,
        currentVersionCode: Int,
        acknowledgedIdentity: String
    ): Boolean

    fun isSkippedUpdate(update: RemoteUpdateInfo, skippedIdentity: String): Boolean

    fun resolveAnnouncementIdentity(announcement: RemoteAnnouncementInfo): String

    fun shouldShowAnnouncement(
        announcement: RemoteAnnouncementInfo?,
        acknowledgedIdentity: String
    ): Boolean

    fun buildReminderMessage(
        update: RemoteUpdateInfo,
        announcement: RemoteAnnouncementInfo?
    ): String

    fun notifyNewVersionIfNeeded(
        context: Context,
        update: RemoteUpdateInfo,
        currentVersionCode: Int
    )

    fun clearUpdateNotification(context: Context)

    fun notifyDownloadProgress(
        context: Context,
        update: RemoteUpdateInfo,
        progress: UpdateDownloadProgress
    )

    fun clearDownloadProgressNotification(context: Context)

    fun ensureScheduled(context: Context)

    fun kickNow(context: Context)
}

// ── engine.analytics ───────────────────────────────────────────────────────

/** 轻量匿名统计。具体网络实现必须由插件提供，内核只认识这个契约。 */
interface BnmAnalyticsEngine {
    fun trackAppActive(context: Context, source: String = "foreground")

    fun trackFeatureOpen(context: Context, feature: String)

    fun trackAction(context: Context, feature: String, action: String)
}

// ── engine.security ────────────────────────────────────────────────────────

data class BnmSecurityVerdict(
    val blocked: Boolean,
    val code: Int,
    val detail: String = ""
)

interface BnmSecurityEngine {
    fun evaluate(context: Context): BnmSecurityVerdict

    fun enforceRuntimeCoreOrCrash(context: Context, deepCheck: Boolean = true)

    fun enforceStartupIntegrityOrCrash(context: Context)

    fun enforceOrCrash(context: Context)

    fun startHeartbeat(context: Context)
}

// ── engine.keyauth ─────────────────────────────────────────────────────────

data class BnmKeyAuthState(
    val available: Boolean,
    val permissionGranted: Boolean
)

data class BnmKeyAuthProvider(
    val id: String,
    val title: String,
    val packageName: String = ""
)

interface BnmKeyAuthEngine {
    fun normalizeProvider(raw: String?): String

    fun queryState(provider: String?): BnmKeyAuthState

    fun requestPermission(provider: String?, requestCode: Int)

    fun ensureConnected(provider: String?)

    fun shouldShowRationale(provider: String?): Boolean

    fun sendKeyEvent(provider: String?, keyCode: Int)

    fun runShellCommand(provider: String?, command: String)

    fun lastFailure(provider: String?): String

    fun unbind(provider: String?)

    /**
     * 订阅 Shizuku binder / 授权结果。返回取消订阅函数。
     * 其他授权后端可以忽略这些回调；界面只认这个统一入口。
     */
    fun registerShizukuListeners(
        onBinderReceived: () -> Unit,
        onBinderDead: () -> Unit,
        onPermissionResult: (requestCode: Int, grantResult: Int) -> Unit
    ): () -> Unit = { }

    fun providers(): List<BnmKeyAuthProvider> = emptyList()
}

// ── engine.shell-backends ──────────────────────────────────────────────────

data class BnmShellBackend(
    val id: String,
    val title: String,
    val ready: Boolean = false
)

interface BnmShellBackendEngine {
    fun backends(): List<BnmShellBackend>

    fun execute(backend: String, command: String): Boolean

    fun sendKeyEvent(backend: String, keyCode: Int): Boolean
}

// ── engine.overlay-panel-renderers ────────────────────────────────────────

interface BnmOverlayPanelRenderer {
    val id: String
    val label: String
    val prefValue: String
    val order: Int
    val requires: List<String>

    fun create(host: BnmOverlayPanelHost): View?

    /** 没有工厂时不要出现在页签里；默认实现认为可渲染。 */
    fun canRender(): Boolean = true
}

interface BnmOverlayPanelRendererEngine {
    fun renderers(): List<BnmOverlayPanelRenderer>

    fun find(panelId: String): BnmOverlayPanelRenderer? =
        renderers().firstOrNull { it.id == panelId }
}

// ── engine.dialogs ─────────────────────────────────────────────────────────

data class BnmDialogRequest(
    val title: String = "",
    val message: String = "",
    val positive: String = "确定",
    val negative: String? = null,
    val neutral: String? = null,
    val cancelable: Boolean = true,
    val items: List<String> = emptyList()
)

enum class BnmDialogAction {
    POSITIVE,
    NEGATIVE,
    NEUTRAL,
    ITEM,
    DISMISSED
}

data class BnmDialogResult(
    val action: BnmDialogAction,
    val itemIndex: Int = -1
)

interface BnmDialogHandle {
    fun dismiss()
}

interface BnmDialogEngine {
    fun show(
        context: Context,
        request: BnmDialogRequest,
        onResult: (BnmDialogResult) -> Unit
    ): BnmDialogHandle
}

// ── engine.assets ──────────────────────────────────────────────────────────

interface BnmAssetEngine {
    fun rootDir(context: Context): File

    fun resolve(context: Context, path: String): File?

    fun open(context: Context, path: String): InputStream?

    fun readText(context: Context, path: String): String?

    fun readBytes(context: Context, path: String): ByteArray?

    fun writeText(context: Context, path: String, text: String): Boolean
}

// ── engine.notify ──────────────────────────────────────────────────────────

data class BnmNotificationSpec(
    val id: Int,
    val title: String,
    val text: String,
    val channelId: String = "bnm_plugin_channel",
    val channelName: String = "插件通知",
    val ongoing: Boolean = false,
    val onlyAlertOnce: Boolean = true,
    val progress: Int = -1,
    val progressMax: Int = 100
)

interface BnmNotifyEngine {
    fun toast(context: Context, message: String, long: Boolean = false)

    fun notify(context: Context, spec: BnmNotificationSpec)

    fun cancel(context: Context, id: Int)
}

// ── engine.accessibility ───────────────────────────────────────────────────

enum class BnmAccessibilityEnableResult {
    ALREADY_ENABLED,
    SHIZUKU_UNAVAILABLE,
    SHIZUKU_PERMISSION_MISSING,
    ENABLED
}

interface BnmAccessibilityEngine {
    fun onConnected(service: BnmAccessibilityService)

    fun onDisconnected(service: BnmAccessibilityService)

    fun onEvent(service: BnmAccessibilityService, event: AccessibilityEvent)

    fun isReady(): Boolean

    fun serviceOrNull(): BnmAccessibilityService?

    fun clearCachedEditableNode()

    fun focusedInput(): BnmAccessibilityService.FocusedInputSnapshot?

    fun registerFocusedInputObserver(observer: BnmAccessibilityService.FocusedInputObserver)

    fun unregisterFocusedInputObserver(observer: BnmAccessibilityService.FocusedInputObserver)

    fun pasteToFocusedInput(
        text: String,
        replace: Boolean,
        allowCachedFallback: Boolean,
        requireFocused: Boolean
    ): BnmAccessibilityService.PasteResult

    fun hasEditableTarget(
        allowCachedFallback: Boolean,
        requireFocused: Boolean
    ): BnmAccessibilityService.EditableTargetStatus

    fun inspectEditableTarget(
        allowCachedFallback: Boolean
    ): BnmAccessibilityService.EditableTargetDebug

    fun goBack(): Boolean

    fun isEnabled(context: Context): Boolean

    fun accessibilityServiceComponentName(context: Context): String

    fun enableIfPossible(context: Context): BnmAccessibilityEnableResult
}
