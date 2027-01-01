package com.beenm.bnm.core.overlay

import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.TextView

/** 远程库明细行契约：面板插件构造，悬浮窗宿主只负责渲染。 */
data class RemoteLibraryLinePayload(
    val displayText: CharSequence,
    val actionText: String,
    val hasExecutableCommand: Boolean,
    val isCopyable: Boolean
)

/** 查询结果行契约：查询插件构造，预览与输入插件共同消费。 */
data class QueryResultRow(
    val id: String,
    val description: String,
    val sourceGroupKey: String = "",
    val sourceGroupLabel: String = "",
    val showSource: Boolean = false,
    val isHintRow: Boolean = false
)

/**
 * 悬浮窗配色令牌：宿主（OverlayService）统一决定，插件只消费不写死颜色。
 * 从 OverlayService 的私有内嵌类搬出来，作为插件与宿主共享的公开契约。
 */
data class BnmOverlayPalette(
    val themePresetId: String,
    val accentFill: Int,
    val accentStroke: Int,
    val accentText: Int,
    val bubbleFill: Int,
    val bubbleStroke: Int,
    val bg: Int,
    val surface: Int,
    val surfaceAlt: Int,
    val soft: Int,
    val softStroke: Int,
    val inactiveFill: Int,
    val inputFill: Int,
    val inputStroke: Int,
    val border: Int,
    val borderStrong: Int,
    val borderMuted: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val hintText: Int,
    val iconTint: Int,
    val notice: Int,
    val dangerFill: Int,
    val dangerStroke: Int,
    val dangerText: Int
)

/**
 * 悬浮窗宿主面：被搬到插件里的面板/页面只通过它访问宿主能力，
 * 不直接依赖 OverlayService 的私有成员。后续拆出的每个面板/页面都实现这个契约。
 */
interface BnmOverlayHost {
    val context: Context

    /** dp / sp：宿主按自己的缩放策略换算，插件不要自己乘密度 */
    fun dp(value: Int): Int
    fun sp(value: Float): Float

    /** 写悬浮窗日志（宿主统一 tag） */
    fun logLine(message: String)

    /** 弹提示（名字带 show 前缀，避免和宿主自己的 toast 重载打架） */
    fun showToast(message: String)

    /** 当前主题令牌 */
    fun palette(): BnmOverlayPalette

    /** 宿主统一风格的卡片背景 */
    fun cardBackground(fillColor: Int, strokeColor: Int): Drawable

    /** 宿主统一风格的胶囊按钮外观 */
    fun stylePill(
        view: TextView,
        active: Boolean = false,
        emphasis: Boolean = false,
        danger: Boolean = false,
        textSizeSp: Float = 12f
    )

    /** 宿主统一风格的面板内联输入框 */
    fun styleOverlayInlineInput(input: android.widget.EditText)

    /**
     * 面板搜索框：参照悬浮窗的圆角搜索条，和表单输入框区分开。
     * 只改外观，不改变调用方的输入法/单行/多行行为。
     */
    fun styleOverlaySearchInput(input: android.widget.EditText) {
        val colors = palette()
        input.setTextColor(colors.textPrimary)
        input.setHintTextColor(colors.hintText)
        input.textSize = sp(12.5f)
        input.setPadding(dp(10), dp(6), dp(10), dp(6))
        input.minHeight = dp(30)
        input.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(colors.inputFill)
            setStroke(maxOf(1, dp(1)), colors.inputStroke)
        }
    }

    fun appPrefs(): SharedPreferences
    fun dataPrefs(): SharedPreferences

    /** 通过授权引擎发一个按键（keyCode 用 android.view.KeyEvent 常量） */
    fun sendKeyCode(keyCode: Int)

    /** 收起当前悬浮面板 */
    fun closePanel()

    /** 页面/面板容器（插件把自己的 View 挂到这里） */
    fun panelRoot(): View?

    /** 宿主统一风格的小动作按钮（"打开/复制"这类） */
    fun makeActionButton(label: String, onClick: () -> Unit): View

    /** WebView 用的控件底色（宿主按主题算好） */
    fun webViewBackgroundColor(): Int

    /** 本地命令库已知的命令名（零记忆规则：插件只能用这里的） */
    fun knownCommands(): Set<String>

    // ── 通用 UI 能力（从 OverlayService 暴露给插件页面） ──────────────────

    /** 弹窗里列表的合适高度（按屏幕比例夹在 min/max 之间） */
    fun dialogListHeightPx(minDp: Int, maxDp: Int, fraction: Float): Int

    /** 列表去掉不透明装饰（透明背景/缓存色/选中色） */
    fun clearListOpacity(listView: android.widget.AbsListView)

    /** 宿主统一风格的弹窗输入框（宿主侧私有实现叫 styleDialogInput，这里换个名字避免重载冲突） */
    fun styleOverlayDialogInput(input: android.widget.EditText, multiline: Boolean = false)

    /** 宿主统一风格的"小动作按钮"（带右边距控制） */
    fun hubActionButton(
        parent: android.widget.LinearLayout,
        label: String,
        hasRightMargin: Boolean = true,
        onClick: () -> Unit
    )

    /** 后台执行 + 主线程回调（宿主侧私有实现叫 runAsync，这里换个名字避免重载冲突） */
    fun <T> runOnBackground(
        task: () -> T,
        onSuccess: (T) -> Unit = {},
        onError: (Throwable) -> Unit = {},
        showErrorToast: Boolean = true
    ) {
        // 默认实现：没有宿主线程设施时直接同步执行（插件可覆盖）
        runCatching { task() }.onSuccess(onSuccess).onFailure(onError)
    }

    /** 公共库后端地址（插件可覆盖，宿主给默认值） */
    fun libraryBaseUrl(): String

    /** 社区显示名：昵称 (@用户名) */
    fun formatUserDisplayName(displayName: String, username: String): String

    /** 这个后端地址是不是远程公共库 */
    fun isRemoteLibraryUrl(baseUrl: String): Boolean

    /** 把远程库里的一行文本转成可渲染的负载（插件页面用它填详情列表） */
    fun makeRemoteLibraryLinePayload(raw: String): RemoteLibraryLinePayload

    /** 指令行语法高亮（宿主统一配色） */
    fun highlightLibraryLine(text: String, widthPx: Int?): CharSequence

    /** 复制文本到剪贴板（宿主带提示；宿主侧私有实现同名，这里换个名字） */
    fun copyToClipboard(label: String, text: String)

    /** 上报"复制了一次远程指令"（用于后端计数） */
    fun recordRemoteCopyView()

    /** 处理点击某一行远程指令（宿主的复制/粘贴策略：能粘贴就粘贴，否则复制） */
    fun onRemoteLineTapped(line: String)

    /** 套用宿主统一的弹窗外观 */
    fun styleOverlayDialog(dialog: android.app.AlertDialog, focusInput: android.widget.EditText? = null)

    /** 后端（命令/更新服务）地址 */
    fun commandServerBaseUrl(): String

    /** 命令库变化后同步悬浮窗里的相关视图 */
    fun syncOverlayViews()

    /** 异步重新加载命令库 */
    fun reloadCommandLibraryAsync()

    // ── 面板布局与懒创建（音乐/查询/BCT 等面板共用） ─────────────────────

    /** 面板里的子视图布局参数（宿主按当前悬浮窗形态算） */
    fun musicPanelChildLayoutParams(): android.widget.FrameLayout.LayoutParams

    /** 懒创建面板视图并打点（宿主统一埋点） */
    fun <T : View> tracePanelCreate(name: String, factory: () -> T): T

    /** 收起软键盘（用给定视图的窗口令牌） */
    fun hideSoftInput(anchor: View)

    /** 当前是不是横屏 BCT 工作区（决定面板内边距等） */
    fun isLandscapeWorkspace(): Boolean

    /** 面板内容容器（插件把面板视图 addView 到这里） */
    fun panelContentHost(): android.view.ViewGroup?

    /** 子页面内容容器（命令库 / BCT / 音乐 / 插件面板） */
    fun panelPageContentHost(): android.view.ViewGroup?

    /** 当前主面板 id（用于日志与"我是不是当前面板"判断） */
    fun currentPanelId(): String

    /** 在 UI 线程执行（音乐面板的定时刷新/菜单都要用它） */
    fun postToUi(block: () -> Unit): Boolean

    /** UI 线程延迟执行 */
    fun postDelayedToUi(delayMs: Long, block: () -> Unit): Boolean

    /** 从 UI 线程摘掉回调 */
    fun removeUiCallbacks(token: Any)

    /** 音乐 → BCT 的智能排版（宿主里依赖 BCT 编辑器模型，先用 Any 传参以免插件依赖宿主内部类型） */
    fun resolveMusicSmartLayout(text: String, match: Any, placement: Any): String?

    // ── 面板通用构件（查询/BCT/命令面板共用） ──────────────────────────────

    /** 宿主统一的面板卡片容器 */
    fun sectionCard(): android.widget.LinearLayout

    /** 查询面板的页签容器（返回 主容器 to 滚动宿主；宿主有同名字段，这里换个名字） */
    fun makeQueryTabContainer(singleLine: Boolean): Pair<android.view.ViewGroup, android.view.ViewGroup>

    /** 重刷面板背景视觉 */
    fun applyPanelBackground()

    /** 命令使用次数统计（零记忆补全的排序依据；宿主侧同名私有方法，这里换个名字） */
    fun recordIdUsage(id: String)

    fun idUsageRank(id: String): Int

    /** 当前授权引擎 id */
    fun keyAuthProviderId(): String

    /** 主面板是否正在显示（可恢复也算） */
    fun isPanelShowing(): Boolean

    // ── 预览行（查询面板与命令补全列表共用） ─────────────────────────────

    fun previewRowHolder(parent: android.view.ViewGroup): Any

    fun bindPreviewRow(
        holder: Any,
        text: CharSequence,
        previewDrawable: android.graphics.drawable.Drawable?,
        textColor: Int,
        textSizeSp: Float,
        maxLines: Int,
        minLines: Int,
        paddingHorizontalDp: Int,
        paddingVerticalDp: Int,
        secondaryText: CharSequence? = null,
        secondaryTextColor: Int? = null,
        reserveSecondarySpace: Boolean = false,
        monospaceBoldTitle: Boolean = false,
        dividerTopMarginDp: Int = 0
    ): android.view.View

    fun previewDrawable(queryRow: QueryResultRow?): android.graphics.drawable.Drawable?

    /** 面板控件挂上 IME 避让（输入框焦点变化时宿主自动调整面板位置） */
    fun attachPanelImeAvoidance(input: android.widget.EditText)

    /** 当前是不是全屏（半屏）面板形态 */
    fun panelModeIsFull(): Boolean

    /** 命令库是否正在重载 */
    fun isLibraryReloading(): Boolean

    /** 当前主面板 id 是否等于给定值 */
    fun isCurrentPanel(panelId: String): Boolean

    /** 强制把主面板各层的可见标记设为给定值（页面自愈用） */
    fun setPanelVisibleFlags(visible: Boolean)

    /** 模式切换动画期间保持主面板可触摸 */
    fun keepPanelTouchableForModeSwitch()
}
