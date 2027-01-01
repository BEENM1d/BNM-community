package com.beenm.bnm.core

/**
 * 宿主全局常量：原来放在 MainActivity.kt 里，现在提到契约层，插件可直接 import。
 */
internal const val PREFS_NAME = "bnm_prefs"
internal const val VALUE_BUBBLE_ICON_BNM_LOGO = "bnm_logo"
internal const val LATEST_MC_VERSION = "BE 1.21.x"
internal const val SECURITY_TAG = "BNM_Security"
internal const val REMOTE_POLICY_REFRESH_INTERVAL_MS = 3 * 60 * 1000L
internal const val NOTIFY_PERMISSION_REQUEST_COOLDOWN_MS = 20 * 60 * 1000L
internal const val DEFAULT_BCT_GLOBAL_ACTION_DELAY_MS = 0L
internal const val NOTIFICATION_PERMISSION_REQUEST_CODE = 1001
internal const val SHIZUKU_PERMISSION_REQUEST_CODE = 2008
