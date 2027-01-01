package com.beenm.bnm.plugins.bnm_accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmAccessibilityService
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest
import com.beenm.bnm.core.VALUE_KEY_AUTH_PROVIDER_SHIZUKU
import com.beenm.bnm.core.engines.BnmAccessibilityEnableResult
import com.beenm.bnm.core.engines.BnmAccessibilityEngine
import com.beenm.bnm.core.engines.BnmEngineDefinitions
import com.beenm.bnm.core.keyauth.BnmKeyAuthRouter
import kotlin.math.min

/**
 * 无障碍插件：节点树、输入框快照、粘贴、返回、缓存与自动启用都在这里。
 *
 * `core.BnmAccessibilityService` 只是 Android 组件壳；所有消费方统一经
 * `engine.accessibility` 或该组件壳的转发入口进入本插件。
 */
object BnmAccessibilityPlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.accessibility",
        name = "无障碍能力",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "节点查找、焦点快照、输入粘贴、返回、缓存与授权自动启用"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.provide(BnmEngineDefinitions.accessibility, PluginAccessibilityEngine)
    }
}

private object PluginAccessibilityEngine : BnmAccessibilityEngine {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val focusedInputObservers = linkedSetOf<BnmAccessibilityService.FocusedInputObserver>()

    @Volatile
    private var service: BnmAccessibilityService? = null

    private var lastEditableNode: AccessibilityNodeInfo? = null

    @Volatile
    private var lastFocusedInputSnapshot: BnmAccessibilityService.FocusedInputSnapshot? = null

    override fun onConnected(service: BnmAccessibilityService) {
        this.service = service
        synchronized(lock) {
            lastEditableNode?.recycle()
            lastEditableNode = null
        }
        updateFocusedInputSnapshot(null)
        Log.i(TAG, "Accessibility service connected")
    }

    override fun onDisconnected(service: BnmAccessibilityService) {
        if (this.service === service) this.service = null
        synchronized(lock) {
            lastEditableNode?.recycle()
            lastEditableNode = null
        }
        updateFocusedInputSnapshot(null)
        Log.i(TAG, "Accessibility service disconnected")
    }

    override fun onEvent(service: BnmAccessibilityService, event: AccessibilityEvent) {
        val eventType = event.eventType
        val source = event.source
        if (service.isEditableNode(source)) {
            synchronized(lock) {
                lastEditableNode?.recycle()
                lastEditableNode = source?.let(AccessibilityNodeInfo::obtain)
            }
            service.publishFocusedInputSnapshot(source, event.packageName?.toString())
            Log.v(TAG, "cached editable source, class=${source?.className}, eventType=$eventType")
            return
        }
        if (eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            service.refreshFocusedInputSnapshot()
        }
    }

    override fun isReady(): Boolean = service != null

    override fun serviceOrNull(): BnmAccessibilityService? = service

    override fun clearCachedEditableNode() {
        synchronized(lock) {
            lastEditableNode?.recycle()
            lastEditableNode = null
        }
        Log.i(TAG, "cached editable source cleared")
    }

    override fun focusedInput(): BnmAccessibilityService.FocusedInputSnapshot? =
        lastFocusedInputSnapshot

    override fun registerFocusedInputObserver(observer: BnmAccessibilityService.FocusedInputObserver) {
        val snapshot: BnmAccessibilityService.FocusedInputSnapshot?
        synchronized(lock) {
            focusedInputObservers += observer
            snapshot = lastFocusedInputSnapshot
        }
        mainHandler.post {
            runCatching { observer.onFocusedInputChanged(snapshot) }
        }
    }

    override fun unregisterFocusedInputObserver(observer: BnmAccessibilityService.FocusedInputObserver) {
        synchronized(lock) {
            focusedInputObservers -= observer
        }
    }

    override fun pasteToFocusedInput(
        text: String,
        replace: Boolean,
        allowCachedFallback: Boolean,
        requireFocused: Boolean
    ): BnmAccessibilityService.PasteResult {
        val current = service
            ?: return BnmAccessibilityService.PasteResult(false, "无障碍服务未就绪")
        val result = runCatching {
            current.pasteToFocusedInputInternal(text, replace, allowCachedFallback, requireFocused)
        }.getOrElse {
            BnmAccessibilityService.PasteResult(
                false,
                "异常: ${it.javaClass.simpleName}: ${it.message}"
            )
        }
        Log.i(
            TAG,
            "pasteToFocusedInput success=${result.success}, replace=$replace, allowCachedFallback=$allowCachedFallback, requireFocused=$requireFocused, reason=${result.reason}"
        )
        return result
    }

    override fun hasEditableTarget(
        allowCachedFallback: Boolean,
        requireFocused: Boolean
    ): BnmAccessibilityService.EditableTargetStatus {
        val current = service
            ?: return BnmAccessibilityService.EditableTargetStatus(false, "无障碍服务未就绪")
        val result = runCatching {
            current.hasEditableTargetInternal(allowCachedFallback, requireFocused)
        }.getOrElse {
            BnmAccessibilityService.EditableTargetStatus(
                false,
                "异常: ${it.javaClass.simpleName}: ${it.message}"
            )
        }
        Log.i(
            TAG,
            "hasEditableTarget ready=${result.ready}, allowCachedFallback=$allowCachedFallback, requireFocused=$requireFocused, reason=${result.reason}"
        )
        return result
    }

    override fun inspectEditableTarget(
        allowCachedFallback: Boolean
    ): BnmAccessibilityService.EditableTargetDebug {
        val current = service
            ?: return emptyTargetDebug("service", "无障碍服务未就绪")
        val result = runCatching {
            current.inspectEditableTargetInternal(allowCachedFallback)
        }.getOrElse {
            emptyTargetDebug("exception", "异常: ${it.javaClass.simpleName}: ${it.message}")
        }
        Log.i(
            TAG,
            "inspectEditableTarget found=${result.found}, source=${result.source}, reason=${result.reason}, class=${result.className}, sel=${result.selectionStart}-${result.selectionEnd}, bounds=${result.boundsLeft},${result.boundsTop},${result.boundsRight},${result.boundsBottom}"
        )
        return result
    }

    override fun goBack(): Boolean {
        val current = service ?: return false
        val result = runCatching {
            current.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
            .getOrDefault(false)
        Log.i(TAG, "goBack success=$result")
        return result
    }

    override fun isEnabled(context: Context): Boolean {
        val expected = accessibilityServiceComponentName(context)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    override fun accessibilityServiceComponentName(context: Context): String =
        ComponentName(context, BnmAccessibilityService::class.java).flattenToString()

    override fun enableIfPossible(context: Context): BnmAccessibilityEnableResult =
        BnmAccessibilityAutoEnableSupport.enableIfPossible(context)

    private fun emptyTargetDebug(
        source: String,
        reason: String
    ): BnmAccessibilityService.EditableTargetDebug =
        BnmAccessibilityService.EditableTargetDebug(
            found = false,
            source = source,
            reason = reason,
            packageName = "",
            className = "",
            textLength = 0,
            selectionStart = -1,
            selectionEnd = -1,
            boundsLeft = 0,
            boundsTop = 0,
            boundsRight = 0,
            boundsBottom = 0
        )

    private fun BnmAccessibilityService.pasteToFocusedInputInternal(
        text: String,
        replace: Boolean,
        allowCachedFallback: Boolean,
        requireFocused: Boolean
    ): BnmAccessibilityService.PasteResult {
        if (text.isBlank()) return BnmAccessibilityService.PasteResult(false, "文本为空")
        val target = if (requireFocused) {
            resolveFocusedEditableTarget()
        } else {
            resolveEditableTarget(allowCachedFallback)
        } ?: return BnmAccessibilityService.PasteResult(
            false,
            when {
                requireFocused -> "未找到已聚焦的可编辑控件（active/window）"
                allowCachedFallback -> "未找到可编辑焦点控件（active/window/cache）"
                else -> "未找到可编辑焦点控件（active/window）"
            }
        )
        return setTextOnNode(target, text, replace)
    }

    private fun BnmAccessibilityService.hasEditableTargetInternal(
        allowCachedFallback: Boolean,
        requireFocused: Boolean
    ): BnmAccessibilityService.EditableTargetStatus {
        val target = if (requireFocused) {
            resolveFocusedEditableTarget()
        } else {
            resolveEditableTarget(allowCachedFallback)
        } ?: return BnmAccessibilityService.EditableTargetStatus(
            ready = false,
            reason = when {
                requireFocused -> "未找到已聚焦的可编辑控件（active/window）"
                allowCachedFallback -> "未找到可编辑焦点控件（active/window/cache）"
                else -> "未找到可编辑焦点控件（active/window）"
            }
        )
        target.recycle()
        return BnmAccessibilityService.EditableTargetStatus(
            true,
            if (requireFocused) "已找到已聚焦的可编辑控件" else "已找到可编辑焦点控件"
        )
    }

    private fun BnmAccessibilityService.inspectEditableTargetInternal(
        allowCachedFallback: Boolean
    ): BnmAccessibilityService.EditableTargetDebug {
        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            findEditableTarget(activeRoot)?.let { target ->
                return buildEditableTargetDebug(
                    target,
                    source = "active_window",
                    reason = "通过 active window 找到"
                )
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val winList = windows.orEmpty()
            val focusedFirst = winList.sortedByDescending {
                (if (it.isFocused) 2 else 0) + (if (it.isActive) 1 else 0)
            }
            focusedFirst.forEachIndexed { index, win ->
                val root = win.root ?: return@forEachIndexed
                findEditableTarget(root)?.let { target ->
                    return buildEditableTargetDebug(
                        target,
                        source = "windows[$index]",
                        reason = "通过 windows 扫描找到 focused=${win.isFocused} active=${win.isActive}"
                    )
                }
            }
        }

        val hasCachedNode = synchronized(lock) { lastEditableNode != null }
        if (allowCachedFallback) {
            synchronized(lock) {
                val cached = lastEditableNode
                if (cached != null) {
                    return buildEditableTargetDebug(
                        AccessibilityNodeInfo.obtain(cached),
                        source = "cache",
                        reason = "通过缓存 editable 节点找到"
                    )
                }
            }
        }

        val reason = buildString {
            append(
                if (allowCachedFallback) {
                    "未找到可编辑焦点控件（active/window/cache）"
                } else {
                    "未找到可编辑焦点控件（active/window）"
                }
            )
            append("; activeRoot=").append(if (activeRoot != null) "present" else "null")
            append("; windowCount=").append(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    windows.orEmpty().size
                } else {
                    0
                }
            )
            append("; cached=").append(hasCachedNode)
        }
        return emptyTargetDebug("none", reason)
    }

    private fun BnmAccessibilityService.resolveEditableTarget(
        allowCachedFallback: Boolean
    ): AccessibilityNodeInfo? {
        resolveFocusedEditableTarget()?.let { return it }

        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            findAnyEditableTarget(activeRoot)?.let { return it }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val winList = windows.orEmpty()
            val focusedFirst = winList.sortedByDescending {
                (if (it.isFocused) 2 else 0) + (if (it.isActive) 1 else 0)
            }
            focusedFirst.forEach { win ->
                val root = win.root ?: return@forEach
                findAnyEditableTarget(root)?.let { return it }
            }
        }

        if (allowCachedFallback) {
            synchronized(lock) {
                val cached = lastEditableNode
                if (cached != null) {
                    return AccessibilityNodeInfo.obtain(cached)
                }
            }
        }
        return null
    }

    private fun BnmAccessibilityService.resolveFocusedEditableTarget(): AccessibilityNodeInfo? {
        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            findFocusedEditableTarget(activeRoot)?.let { return it }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val winList = windows.orEmpty()
            val focusedFirst = winList.sortedByDescending {
                (if (it.isFocused) 2 else 0) + (if (it.isActive) 1 else 0)
            }
            focusedFirst.forEach { win ->
                val root = win.root ?: return@forEach
                findFocusedEditableTarget(root)?.let { return it }
            }
        }
        return null
    }

    private fun BnmAccessibilityService.findFocusedEditableTarget(
        root: AccessibilityNodeInfo
    ): AccessibilityNodeInfo? {
        val focusedInput = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (isEditableNode(focusedInput)) return focusedInput

        val focusedAccessibility = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        if (isEditableNode(focusedAccessibility)) return focusedAccessibility
        return null
    }

    private fun BnmAccessibilityService.findEditableTarget(
        root: AccessibilityNodeInfo
    ): AccessibilityNodeInfo? {
        findFocusedEditableTarget(root)?.let { return it }
        return findAnyEditableTarget(root)
    }

    private fun BnmAccessibilityService.findAnyEditableTarget(
        root: AccessibilityNodeInfo
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var guard = 0
        while (queue.isNotEmpty() && guard < 400) {
            guard++
            val node = queue.removeFirst()
            if (isEditableNode(node)) return node
            val childCount = min(node.childCount, 60)
            for (index in 0 until childCount) {
                node.getChild(index)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun BnmAccessibilityService.isEditableNode(
        node: AccessibilityNodeInfo?
    ): Boolean {
        if (node == null) return false
        if (node.isEditable) return true
        val klass = node.className?.toString().orEmpty()
        return klass.endsWith("EditText") || klass.contains("TextInputEditText")
    }

    private fun BnmAccessibilityService.setTextOnNode(
        node: AccessibilityNodeInfo,
        text: String,
        replace: Boolean
    ): BnmAccessibilityService.PasteResult {
        val current = node.text?.toString().orEmpty()
        val next = if (replace) text else current + text

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next)
            }
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return BnmAccessibilityService.PasteResult(true, "ACTION_SET_TEXT 成功")
            }
        }

        val focusOk = node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val pasteOk = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        return if (pasteOk) {
            BnmAccessibilityService.PasteResult(true, "ACTION_PASTE 成功（focus=$focusOk）")
        } else {
            BnmAccessibilityService.PasteResult(
                false,
                "ACTION_SET_TEXT/ACTION_PASTE 均失败（focus=$focusOk）"
            )
        }
    }

    private fun BnmAccessibilityService.buildEditableTargetDebug(
        node: AccessibilityNodeInfo,
        source: String,
        reason: String
    ): BnmAccessibilityService.EditableTargetDebug {
        return try {
            val text = node.text?.toString().orEmpty()
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            val textLength = text.length
            val rawSelectionStart = node.textSelectionStart
            val rawSelectionEnd = node.textSelectionEnd
            val selectionStart = rawSelectionStart.takeIf { it >= 0 }
                ?.coerceAtMost(textLength) ?: textLength
            val selectionEnd = rawSelectionEnd.takeIf { it >= 0 }
                ?.coerceAtMost(textLength) ?: selectionStart
            BnmAccessibilityService.EditableTargetDebug(
                found = true,
                source = source,
                reason = reason,
                packageName = node.packageName?.toString().orEmpty(),
                className = node.className?.toString().orEmpty(),
                textLength = textLength,
                selectionStart = minOf(selectionStart, selectionEnd),
                selectionEnd = maxOf(selectionStart, selectionEnd),
                boundsLeft = bounds.left,
                boundsTop = bounds.top,
                boundsRight = bounds.right,
                boundsBottom = bounds.bottom
            )
        } finally {
            node.recycle()
        }
    }

    private fun BnmAccessibilityService.refreshFocusedInputSnapshot() {
        val target = resolveEditableTarget(allowCachedFallback = false)
        if (target == null) {
            publishFocusedInputSnapshot(null)
            return
        }
        try {
            publishFocusedInputSnapshot(target, target.packageName?.toString())
        } finally {
            target.recycle()
        }
    }

    private fun BnmAccessibilityService.publishFocusedInputSnapshot(
        node: AccessibilityNodeInfo?,
        packageNameHint: String? = null
    ) {
        val snapshot = node?.takeIf { isEditableNode(it) }?.let { editable ->
            val text = editable.text?.toString().orEmpty()
            val textLength = text.length
            val rawSelectionStart = editable.textSelectionStart
            val rawSelectionEnd = editable.textSelectionEnd
            val selectionStart = rawSelectionStart.takeIf { it >= 0 }
                ?.coerceAtMost(textLength) ?: textLength
            val selectionEnd = rawSelectionEnd.takeIf { it >= 0 }
                ?.coerceAtMost(textLength) ?: selectionStart
            val bounds = Rect().also { editable.getBoundsInScreen(it) }
            BnmAccessibilityService.FocusedInputSnapshot(
                text = text,
                selectionStart = minOf(selectionStart, selectionEnd),
                selectionEnd = maxOf(selectionStart, selectionEnd),
                packageName = packageNameHint.orEmpty().ifBlank {
                    editable.packageName?.toString().orEmpty()
                },
                className = editable.className?.toString().orEmpty(),
                boundsLeft = bounds.left,
                boundsTop = bounds.top,
                boundsRight = bounds.right,
                boundsBottom = bounds.bottom,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        updateFocusedInputSnapshot(snapshot)
    }

    private fun updateFocusedInputSnapshot(
        snapshot: BnmAccessibilityService.FocusedInputSnapshot?
    ) {
        val observers = synchronized(lock) {
            val current = lastFocusedInputSnapshot
            if (current == snapshot ||
                (current != null && snapshot != null &&
                    current.text == snapshot.text &&
                    current.selectionStart == snapshot.selectionStart &&
                    current.selectionEnd == snapshot.selectionEnd &&
                    current.packageName == snapshot.packageName &&
                    current.className == snapshot.className &&
                    current.boundsLeft == snapshot.boundsLeft &&
                    current.boundsTop == snapshot.boundsTop &&
                    current.boundsRight == snapshot.boundsRight &&
                    current.boundsBottom == snapshot.boundsBottom)
            ) {
                return
            }
            lastFocusedInputSnapshot = snapshot
            focusedInputObservers.toList()
        }
        Log.v(
            TAG,
            if (snapshot == null) {
                "focusedInputSnapshot cleared"
            } else {
                "focusedInputSnapshot pkg=${snapshot.packageName} class=${snapshot.className} textLen=${snapshot.text.length} sel=${snapshot.selectionStart}-${snapshot.selectionEnd} bounds=${snapshot.boundsLeft},${snapshot.boundsTop},${snapshot.boundsRight},${snapshot.boundsBottom}"
            }
        )
        mainHandler.post {
            observers.forEach { observer ->
                runCatching { observer.onFocusedInputChanged(snapshot) }
            }
        }
    }

    private const val TAG = "BNM_A11y"
}

internal object BnmAccessibilityAutoEnableSupport {
    fun hasUsableShizukuPermission(): Boolean {
        val state = BnmKeyAuthRouter.queryState(VALUE_KEY_AUTH_PROVIDER_SHIZUKU)
        return state.available && state.permissionGranted
    }

    fun isEnabled(context: Context): Boolean {
        val expected = componentName(context)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun enableIfPossible(context: Context): BnmAccessibilityEnableResult {
        if (isEnabled(context)) return BnmAccessibilityEnableResult.ALREADY_ENABLED
        val state = BnmKeyAuthRouter.queryState(VALUE_KEY_AUTH_PROVIDER_SHIZUKU)
        if (!state.available) return BnmAccessibilityEnableResult.SHIZUKU_UNAVAILABLE
        if (!state.permissionGranted) return BnmAccessibilityEnableResult.SHIZUKU_PERMISSION_MISSING

        val component = componentName(context)
        Log.i(TAG, "enable accessibility by Shizuku component=$component")
        BnmKeyAuthRouter.ensureConnected(VALUE_KEY_AUTH_PROVIDER_SHIZUKU)
        BnmKeyAuthRouter.runShellCommand(
            VALUE_KEY_AUTH_PROVIDER_SHIZUKU,
            buildEnableAccessibilityCommand(component)
        )
        if (!isEnabled(context)) {
            Log.w(TAG, "settings command finished but accessibility is still not visible locally")
        }
        return BnmAccessibilityEnableResult.ENABLED
    }

    fun componentName(context: Context): String =
        ComponentName(context, BnmAccessibilityService::class.java).flattenToString()

    fun buildEnableAccessibilityCommand(componentName: String): String {
        val component = shellSingleQuote(componentName)
        return """
            component=$component
            current="${'$'}(settings get secure enabled_accessibility_services 2>/dev/null || true)"
            if [ "${'$'}current" = "null" ]; then current=""; fi
            case ":${'$'}current:" in
              *":${'$'}component:"*) next="${'$'}current" ;;
              *)
                if [ -z "${'$'}current" ]; then
                  next="${'$'}component"
                else
                  next="${'$'}current:${'$'}component"
                fi
                ;;
            esac
            settings put secure enabled_accessibility_services "${'$'}next"
            settings put secure accessibility_enabled 1
        """.trimIndent()
    }

    private fun shellSingleQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    private const val TAG = "BNM_A11yAuto"
}
