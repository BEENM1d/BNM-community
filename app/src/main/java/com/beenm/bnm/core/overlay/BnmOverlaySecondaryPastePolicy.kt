package com.beenm.bnm.core.overlay

/**
 * 第二悬浮窗快速粘贴策略。
 *
 * 只描述"直贴失败后能不能复制"，不执行粘贴、不访问无障碍服务，
 * 方便单元测试和插件/控制器共用同一套规范化规则。
 */
object BnmOverlaySecondaryPastePolicy {
    const val DIRECT_WITH_COPY_FALLBACK = "direct_with_copy_fallback"
    const val FORCE_DIRECT = "force_direct"

    fun normalize(mode: String?): String =
        if (mode == FORCE_DIRECT) FORCE_DIRECT else DIRECT_WITH_COPY_FALLBACK

    /** 默认模式允许失败后复制；强制直贴模式禁止任何复制降级。 */
    fun allowsCopyFallback(mode: String?): Boolean = normalize(mode) != FORCE_DIRECT
}
