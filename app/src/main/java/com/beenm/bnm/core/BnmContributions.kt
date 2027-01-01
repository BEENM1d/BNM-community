package com.beenm.bnm.core

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.view.View
import androidx.compose.runtime.Composable
import com.beenm.bnm.core.overlay.BnmOverlayHost
import com.beenm.bnm.core.overlay.BnmOverlayPalette
import org.json.JSONObject

/**
 * 全部扩展点的贡献模型。
 * 每个模型都刻意保持"数据为主 + 少量回调"，方便声明式插件（纯 JSON）与内置代码插件共用。
 */

// ── 页面路由 ────────────────────────────────────────────────────────────────

class BnmRoute(
    val id: String,
    val title: String,
    val pageTitle: String = "",
    val group: String = "功能",
    val order: Int = 0,
    val showBack: Boolean = true,
    /** true = 页面自带 Scaffold（例如 AI 聊天、在线音乐播放器），宿主不再套通用壳 */
    val hideShell: Boolean = false,
    val analyticsName: String? = null,
    val requires: List<String> = emptyList(),
    val content: @Composable (BnmAppShell) -> Unit
)

// ── 首页入口 ────────────────────────────────────────────────────────────────

class BnmHomeTile(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val group: String = "功能",
    val order: Int = 0,
    val routeId: String? = null,
    val requires: List<String> = emptyList(),
    val detail: String = "",
    /** 动态角标（例如音符区显示 已转 BCT/总记录 数）；为空则用 detail */
    val detailProvider: (() -> String?)? = null,
    val onClick: (() -> Unit)? = null
)

/** 首页入口最终展示的角标文案 */
fun BnmHomeTile.effectiveDetail(): String? {
    val provided = runCatching { detailProvider?.invoke() }.getOrNull()
    if (!provided.isNullOrBlank()) return provided
    return detail.ifBlank { null }
}

// ── 设置分区 ────────────────────────────────────────────────────────────────

class BnmSettingsSection(
    val id: String,
    val title: String,
    val summary: String = "",
    val group: String = "通用",
    val order: Int = 0,
    val routeId: String? = null,
    val requires: List<String> = emptyList(),
    val content: (@Composable (BnmAppShell) -> Unit)? = null
)

// ── 悬浮窗面板 / 气泡 ───────────────────────────────────────────────────────

/** 悬浮窗宿主提供给面板插件的能力集合（P3 会继续扩充） */
interface BnmOverlayPanelHost {
    val context: Context
    fun toast(message: String)
    fun requestClose()
    fun prefs(): BnmPrefs
    fun events(): BnmHost.EventBus
    /** 悬浮窗整体是否已经挂载 */
    fun isAttached(): Boolean

    /**
     * 面板插件拿回宿主 Service 实例，供“整壳渲染”插件使用。
     * 普通面板不要依赖它；这是给 bnm.overlay.shell 这类需要替换整个悬浮窗外壳的插件预留的逃生门。
     */
    fun overlayService(): Any? = null

    /** 当前主面板 View。整壳插件创建完自己的 View 后返回它，宿主就不再重复建默认外壳。 */
    fun mainPanelView(): View? = null
}

class BnmOverlayPanel(
    val id: String,
    val label: String,
    val prefValue: String,
    val order: Int = 0,
    val requires: List<String> = emptyList(),
    val createView: ((BnmOverlayPanelHost) -> View)? = null
)

class BnmOverlayBubble(
    val id: String,
    val label: String,
    val panelId: String? = null,
    val order: Int = 0,
    val requires: List<String> = emptyList()
)

/**
 * 第二悬浮窗宿主能力。
 *
 * 这个契约只描述“窗口能做什么”，不包含命令集/收藏等业务逻辑：
 * 具体导航、内容、菜单项由 overlay.secondary-windows 插件贡献。
 */
interface BnmOverlaySecondaryHost {
    val context: Context

    fun dp(value: Int): Int
    fun sp(value: Float): Float
    fun palette(): BnmOverlayPalette
    fun toast(message: String)
    fun prefs(): BnmPrefs

    /** 宿主 Service 实例；普通内容插件不要依赖它，留给需要复用宿主能力的插件。 */
    fun overlayService(): Any? = null

    /** 左右窗口当前是否展开。 */
    fun isOpen(): Boolean

    /** 第二悬浮球是否存在（与左右窗口独立）。 */
    fun isBubbleVisible(): Boolean

    fun showBubble()
    fun hideBubble()
    fun openWindows()
    fun closeWindows()
    fun toggleWindows()

    /** 右侧内容 id；具体 id 由 [BnmOverlaySecondaryWindow.contentIds] 声明。 */
    fun currentContentId(): String
    fun showContent(contentId: String)

    /** 当前右侧内容的显示标题。 */
    fun contentTitle(contentId: String = currentContentId()): String

    fun isEditMode(): Boolean
    fun setEditMode(enabled: Boolean)
    fun resetLayout()

    /** 复制到剪贴板并给出统一提示。 */
    fun copyText(label: String, text: String)

    /** 按 commandbook_paste_mode 执行直贴/复制降级，不关闭窗口。 */
    fun pasteCommand(text: String): BnmOverlayPasteResult

    /** 把文本填进主命令悬浮窗输入框（不会自动执行）。 */
    fun fillMainOverlay(text: String): Boolean

    /** 展开主命令悬浮窗。 */
    fun openMainOverlay()

    /** 打开主界面路由（例如 command.studio / settings.data）。 */
    fun openRoute(routeId: String)

    /** 打开命令库登录入口。 */
    fun openLogin()

    /** 重新加载右侧内容（插件数据变化后调用）。 */
    fun refreshContent()
}

/** 快速粘贴结果：success=已直贴；copied=失败后复制降级。 */
data class BnmOverlayPasteResult(
    val success: Boolean,
    val copied: Boolean,
    val message: String
)

/**
 * 第二悬浮窗定义。插件只负责给左右两个 View 和内容工厂，
 * 窗口位置、缩放、拖动、旋转、编辑模式由通用控制器负责。
 */
class BnmOverlaySecondaryWindow(
    val id: String,
    val label: String,
    val order: Int = 100,
    val requires: List<String> = emptyList(),
    /** 右侧内容 id 与标题；第一个为默认内容。 */
    val contentIds: List<Pair<String, String>> = emptyList(),
    val createBubbleIconView: ((BnmOverlaySecondaryHost) -> View)? = null,
    val createNavView: (BnmOverlaySecondaryHost) -> View,
    val createContentView: (BnmOverlaySecondaryHost, String) -> View,
    /** 主命令悬浮窗工具菜单追加项；控制器只追加，不改宿主原有顺序。 */
    val menuActions: List<BnmOverlayMenuAction> = emptyList()
) {
    fun defaultContentId(): String = contentIds.firstOrNull()?.first.orEmpty()

    fun titleOf(contentId: String): String =
        contentIds.firstOrNull { it.first == contentId }?.second
            ?: contentIds.firstOrNull()?.second
            ?: label
}

/**
 * 主命令悬浮窗工具菜单扩展项。图标沿用宿主现有 drawable，
 * onClick 由插件决定；宿主只负责在原有菜单项之后追加。
 */
class BnmOverlayMenuAction(
    val id: String,
    val label: String,
    val iconResId: Int,
    val order: Int = 100,
    val requires: List<String> = emptyList(),
    val visible: () -> Boolean = { true },
    val labelProvider: (() -> String)? = null,
    val onClick: () -> Unit
)

// ── 命令目录聚合 ────────────────────────────────────────────────────────────

data class BnmCatalogLibrary(
    val id: Int,
    val title: String,
    val description: String,
    val author: String,
    val commandCount: Int,
    val favorited: Boolean,
    val unlocked: Boolean = true,
    val status: String = ""
)

data class BnmCatalogLine(
    val text: String,
    val executable: Boolean = true
)

data class BnmCatalogLibraryDetail(
    val id: Int,
    val title: String,
    val description: String,
    val author: String,
    val favorited: Boolean,
    val lines: List<BnmCatalogLine>
)

/** 本地命令库里的单条命令定义；syntax 是命令库 JSON 推导出的首个语法模板。 */
data class BnmCatalogLocalCommand(
    val name: String,
    val description: String,
    val syntax: String,
    val patternCount: Int
)

/** 命令工坊命令链/收藏/历史，或用户导入的本地集合。 */
data class BnmCatalogCollection(
    val id: String,
    val title: String,
    val commands: List<String>,
    val kind: String = "chain",
    val description: String = ""
)

/**
 * 命令目录只读聚合契约。
 *
 * 实现方可以访问远程库/命令工坊/命令库；消费方（第二悬浮窗内容插件）
 * 只认这个接口，不直接依赖 RemoteLibraryApi 或命令库私有存储。
 */
interface BnmCommandCatalog {
    val id: String

    fun isLoggedIn(): Boolean

    /** 远程公共命令库；不要求登录。网络失败应返回空列表而不是伪造数据。 */
    fun publicLibraries(): List<BnmCatalogLibrary>

    /** 我的远程命令库；未登录返回空列表。 */
    fun myLibraries(): List<BnmCatalogLibrary>

    /** 远程收藏库；未登录返回空列表。 */
    fun favoriteLibraries(): List<BnmCatalogLibrary>

    fun libraryDetail(libraryId: Int): BnmCatalogLibraryDetail?

    fun setLibraryFavorite(libraryId: Int, favorite: Boolean): Boolean

    /** 本地命令库定义（来自 JSON 命令库）。 */
    fun localCommands(): List<BnmCatalogLocalCommand>

    /** 命令工坊命令链、历史、收藏和用户导入集合。 */
    fun localCollections(): List<BnmCatalogCollection>

    /** 本地收藏命令（命令工坊收藏）。 */
    fun localFavorites(): List<String>

    /** 切换本地收藏，返回切换后的收藏状态。 */
    fun toggleLocalFavorite(command: String): Boolean

    /** 导入多行命令，count=实际写入的命令数。 */
    fun importCommands(title: String, lines: List<String>): Int

    /** 另存为本地集合；返回新建集合或 null。 */
    fun saveCollection(title: String, lines: List<String>): BnmCatalogCollection?
}

/**
 * 整壳渲染器：负责创建整个悬浮主面板（标题栏、页签、内容容器、输入区）。
 *
 * 默认实现仍在插件 modules/overlay_shell；外部 DEX 插件可以注册同 id 的实现，
 * 宿主每次建面板时优先使用它。create 返回的 View 必须同时已经通过
 * [BnmOverlayPanelHost.mainPanelView] 暴露给宿主，宿主才认为接管成功。
 */
class BnmOverlayShellRenderer(
    val id: String,
    val label: String = "悬浮窗界面",
    val order: Int = 0,
    val requires: List<String> = emptyList(),
    val create: (BnmOverlayPanelHost) -> View?
)

/**
 * 主面板内容工厂：插件可以返回面板视图子类，
 * 宿主按 id 取第一个工厂，否则回退内置实现。
 */
class BnmOverlayContentFactory(
    val id: String,
    val order: Int = 0,
    val create: (BnmOverlayHost) -> Any?
)

/**
 * 悬浮窗 IME 控制器工厂：插件返回 BnmImeController 的子类。
 * 宿主按 id 只取第一个；插件 HMR 后由 resetImeController() 丢弃旧实例。
 */
class BnmOverlayImeControllerFactory(
    val id: String,
    val order: Int = 100,
    // 传宿主 Service 实例；core 不依赖插件类，故用 Any 承载，插件侧自行转成 OverlayService。
    val create: (Any) -> Any?
)

/**
 * 悬浮窗窗口控制器工厂：插件返回 BnmOverlayWindow 的子类，负责面板显示/隐藏、
 * 重建、提示与路由 UI。宿主按 id 取第一个，失败回退内置实现。
 */
class BnmOverlayWindowControllerFactory(
    val id: String,
    val order: Int = 100,
    val create: (Any) -> Any?
)

/**
 * 悬浮窗面板路由控制器工厂：插件返回 BnmPanelRouting 的子类。
 * 负责主面板切换、BCT 编辑器进出、补全候选/历史/引导页等路由 UI。
 */
class BnmOverlayPanelRoutingFactory(
    val id: String,
    val order: Int = 100,
    val create: (Any) -> Any?
)

// ── 数据类贡献 ──────────────────────────────────────────────────────────────

/**
 * 命令库来源：返回与 command_library_default.json 同结构的 JSON 文本。
 * 多个来源按 order 顺序合并（内置资产默认 order = 0）。
 */
class BnmCommandSource(
    val id: String,
    val title: String,
    val order: Int = 100,
    val description: String = "",
    val load: (Context) -> String?
)

/** 预设来源：返回预设组 JSON。 */
class BnmBctSource(
    val id: String,
    val title: String,
    val order: Int = 100,
    val load: (Context) -> String?
)

/** 主题贡献 */
class BnmThemeContribution(
    val id: String,
    val title: String,
    val json: String,
    val order: Int = 100
)

/** 后端/接口源贡献（命令库、BCT 库、更新、AI 中转等） */
class BnmBackendContribution(
    val id: String,
    val title: String,
    val kind: String,
    val baseUrl: String,
    val order: Int = 100
) {
    companion object {
        const val KIND_COMMAND_LIBRARY = "command_library"
        const val KIND_BCT_LIBRARY = "bct_library"
        const val KIND_UPDATE = "update"
        const val KIND_AI = "ai"
    }
}

/** 密钥授权引擎贡献（Shizuku / AXManager …） */
class BnmKeyAuthProviderContribution(
    val id: String,
    val title: String,
    val packageName: String,
    val order: Int = 100
)

/**
 * BCT 变换贡献：在 BCT 文本进入编译/执行链之前做一次文本改写。
 * 让"改文本处理逻辑"也能靠插件/脚本完成。
 * 约定：输入原文，返回改写后的文本；抛异常时宿主会跳过它并记日志。
 */
class BnmBctTransformContribution(
    val id: String,
    val title: String,
    val order: Int = 100,
    val transform: (String) -> String
)

/**
 * 自定义动作贡献：代码插件注册一个"动作名"，声明式页面/按钮就能用
 * {"类型":"插件动作","名称":"xxx","参数":"..."} 调它，实现任意逻辑。
 */
class BnmActionHandlerContribution(
    val name: String,
    val description: String = "",
    val handler: (String) -> String
)

/** AI Agent 工具贡献 */
class BnmAiToolContribution(
    val name: String,
    val description: String,
    val parametersJson: String,
    val order: Int = 100,
    val handler: (JSONObject) -> String
)

/** AI 提示词包贡献（可追加片段或覆盖整套预设） */
class BnmAiPromptPackContribution(
    val id: String,
    val title: String,
    val text: String,
    val order: Int = 100
)

// ── 外部入口（adb / 命令行 / 其它 App 拉起） ────────────────────────────────

/**
 * 外部启动入口处理器：宿主不再自己解析 intent extra，
 * MainActivity 只按顺序问一遍注册表，谁认领谁处理。
 *
 * 这样"命令行导出配置包 / 换图标 / 改文案 / 建插件骨架"这些都是插件行为，
 * 关掉对应插件即彻底消失，宿主里不留功能代码。
 */
interface BnmIntentEntry {
    val id: String

    /** 已处理返回 true（宿主不再继续问下一个入口）。 */
    fun handle(context: Context, intent: Intent, prefs: SharedPreferences): Boolean
}
