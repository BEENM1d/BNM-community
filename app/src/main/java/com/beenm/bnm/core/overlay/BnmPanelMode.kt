package com.beenm.bnm.core.overlay


/**
 * 悬浮窗面板形态（从 OverlayService 搬出来的公共模型）。
 * 外迁的页面需要它来适配"半屏/全屏"两套排版。
 */
enum class BnmPanelMode {
    FULL,
    HALF;
}
