package com.beenm.bnm.core

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import com.beenm.bnm.core.engines.BnmAccessibilityEnableResult
import com.beenm.bnm.core.engines.BnmAccessibilityEngine
import com.beenm.bnm.core.handles.BnmAppRuntime
import com.beenm.bnm.core.security.SecurityGuard

/**
 * Android 无障碍组件壳。
 *
 * 这个类只负责 Android 生命周期、安全门禁和向 `engine.accessibility` 转发。
 * 节点树、焦点快照、粘贴、返回、缓存与自动启用全部由 `bnm.accessibility` 插件实现。
 */
class BnmAccessibilityService : AccessibilityService() {
    data class PasteResult(
        val success: Boolean,
        val reason: String
    )

    data class EditableTargetStatus(
        val ready: Boolean,
        val reason: String
    )

    data class EditableTargetDebug(
        val found: Boolean,
        val source: String,
        val reason: String,
        val packageName: String,
        val className: String,
        val textLength: Int,
        val selectionStart: Int,
        val selectionEnd: Int,
        val boundsLeft: Int,
        val boundsTop: Int,
        val boundsRight: Int,
        val boundsBottom: Int
    )

    data class FocusedInputSnapshot(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val packageName: String,
        val className: String,
        val boundsLeft: Int,
        val boundsTop: Int,
        val boundsRight: Int,
        val boundsBottom: Int,
        val updatedAtMs: Long
    ) {
        fun hasBounds(): Boolean = boundsRight > boundsLeft && boundsBottom > boundsTop
    }

    fun interface FocusedInputObserver {
        fun onFocusedInputChanged(snapshot: FocusedInputSnapshot?)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        BnmAppRuntime.instanceOrNull()?.onAccessibilityEvent(event)
        accessibilityEngine()?.onEvent(this, event)
    }

    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        SecurityGuard.enforceOrCrash(this)
        accessibilityEngine()?.onConnected(this)
    }

    override fun onUnbind(intent: android.content.Intent): Boolean {
        accessibilityEngine()?.onDisconnected(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        accessibilityEngine()?.onDisconnected(this)
        super.onDestroy()
    }

    companion object {
        fun isReady(): Boolean = accessibilityEngine()?.isReady() ?: false

        fun serviceOrNull(): BnmAccessibilityService? = accessibilityEngine()?.serviceOrNull()

        fun clearCachedEditableNode() {
            accessibilityEngine()?.clearCachedEditableNode()
        }

        fun peekFocusedInputSnapshot(): FocusedInputSnapshot? =
            accessibilityEngine()?.focusedInput()

        fun registerFocusedInputObserver(observer: FocusedInputObserver) {
            accessibilityEngine()?.registerFocusedInputObserver(observer)
        }

        fun unregisterFocusedInputObserver(observer: FocusedInputObserver) {
            accessibilityEngine()?.unregisterFocusedInputObserver(observer)
        }

        fun pasteToFocusedInput(
            text: String,
            replace: Boolean,
            allowCachedFallback: Boolean = true,
            requireFocused: Boolean = false
        ): PasteResult = accessibilityEngine()?.pasteToFocusedInput(
            text,
            replace,
            allowCachedFallback,
            requireFocused
        ) ?: PasteResult(false, "无障碍服务未就绪")

        fun hasEditableTarget(
            allowCachedFallback: Boolean = false,
            requireFocused: Boolean = false
        ): EditableTargetStatus = accessibilityEngine()?.hasEditableTarget(
            allowCachedFallback,
            requireFocused
        ) ?: EditableTargetStatus(false, "无障碍服务未就绪")

        fun inspectEditableTarget(allowCachedFallback: Boolean = false): EditableTargetDebug =
            accessibilityEngine()?.inspectEditableTarget(allowCachedFallback)
                ?: EditableTargetDebug(
                    found = false,
                    source = "service",
                    reason = "无障碍服务未就绪",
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

        fun goBack(): Boolean = accessibilityEngine()?.goBack() ?: false

        fun isEnabled(context: Context): Boolean =
            accessibilityEngine()?.isEnabled(context) ?: false

        fun accessibilityServiceComponentName(context: Context): String =
            accessibilityEngine()?.accessibilityServiceComponentName(context).orEmpty()

        fun enableIfPossible(context: Context): BnmAccessibilityEnableResult? =
            accessibilityEngine()?.enableIfPossible(context)
    }
}

private fun accessibilityEngine(): BnmAccessibilityEngine? =
    BnmHost.instanceOrNull()?.engines?.accessibilityOrNull()
