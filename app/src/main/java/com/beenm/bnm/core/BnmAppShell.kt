package com.beenm.bnm.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 宿主壳层：插件页面通过它拿宿主能力与宿主状态，而不是直接引用 MainActivity。
 *
 * 宿主在渲染根组件时提供一次（CompositionLocalProvider），插件页面用
 *   LocalBnmAppShell.current.navigate("music")
 * 这样插件不需要知道 MainActivity / Route 枚举的存在。
 */
interface BnmAppShell {
    val context: Context
    val prefs: SharedPreferences
    val prefsStore: BnmPrefs

    /** 当前页面路由 id（来自插件注册表） */
    val currentRouteId: String

    /** 跳转到某个插件路由（不存在时忽略并记录日志） */
    fun navigate(routeId: String)

    /** 返回上一页（宿主维护路由栈） */
    fun goBack()

    /** 宿主状态查询：某个能力是否就绪（overlay / accessibility / shizuku / storage 等） */
    fun isCapabilityReady(capability: String): Boolean

    /** 宿主统一气泡提示 */
    fun toast(message: String)

    /**
     * 宿主绑定：宿主把页面所需的既有状态/回调打包成不可变对象，插件页面按 key 取用。
     * 类型化访问器在 plugins/bridge/BnmShellBridge.kt（BnmBridge.home(shell) 等）。
     */
    fun binding(key: String): Any?

    /** 主题预设 id / 切换 */
    fun themePresetId(): String
    fun setThemePresetId(id: String)

    /** 宿主主动要求插件目录重载（插件管理页用） */
    fun requestPluginsReload()
}

/** 宿主提供给插件页面的 CompositionLocal */
val LocalBnmAppShell = androidx.compose.runtime.staticCompositionLocalOf<BnmAppShell> {
    error("BnmAppShell 未提供：插件页面必须由 BNM 宿主渲染")
}

/**
 * Activity 根组件的宿主句柄。
 *
 * `MainActivity` 只负责创建 Compose 容器并把真实 Activity / 偏好 / 外部 intent
 * 交给第一个 `app.activity-roots` 贡献；主题、导航、首页壳、启动迁移全部由插件实现。
 */
interface BnmActivityRootHost {
    val activity: Activity
    val prefs: SharedPreferences
    val externalLaunchIntent: Intent?
    fun consumeExternalLaunchIntent()
}

/** 可替换的 Activity 根组件。与页面路由一样，注册即可参与，停用即消失。 */
class BnmActivityRootContribution(
    val id: String,
    val content: @Composable (BnmActivityRootHost) -> Unit
)

/** 组合根唯一入口：从插件注册表取根组件；没有插件时给出可诊断的兜底页。 */
@Composable
fun BnmActivityRootSlot(
    activity: Activity,
    prefs: SharedPreferences,
    externalLaunchIntent: Intent?,
    onExternalLaunchIntentConsumed: () -> Unit
) {
    val root = BnmHost.instanceOrNull()?.registries?.activityRoots?.all()?.firstOrNull()
    if (root == null) {
        Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("BNM 主界面插件未加载")
        }
        return
    }
    root.content(
        object : BnmActivityRootHost {
            override val activity: Activity = activity
            override val prefs: SharedPreferences = prefs
            override val externalLaunchIntent: Intent? = externalLaunchIntent
            override fun consumeExternalLaunchIntent() = onExternalLaunchIntentConsumed()
        }
    )
}

@Composable
fun bnmShell(): BnmAppShell = LocalBnmAppShell.current

/** 宿主能力 id 常量（插件在 plugin.json 的 需要 字段里写这些） */
object BnmCapability {
    const val OVERLAY = "overlay"
    const val ACCESSIBILITY = "accessibility"
    const val SHIZUKU = "shizuku"
    const val STORAGE = "storage"
    const val NETWORK = "network"
    const val THEME = "theme"
}
