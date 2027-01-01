package com.beenm.bnm.core.handles

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmRegistry
import com.beenm.bnm.core.kernel.BnmDisposable
import com.beenm.bnm.core.kernel.disposableOf

/**
 * 挂载点（P2 / D4）：**给你容器，塞任意 View / Surface / Compose**。
 *
 * 对标 dsh：插件想画东西就直接画（没有"只能改文字"这种限制）。BNM 里宿主只
 * 提供"槽位 + 容器"，具体画什么、画多大、画几层全部由插件决定。
 *
 * 宿主当前承认的槽位（[BnmMountSlots]）：
 *   - `page.container`    页面容器（Compose；可以塞 Compose，也可以塞 View）
 *   - `overlay.layer`     覆盖层（全屏窗口容器；塞 View / Surface）
 *   - `overlay.panel`     悬浮窗主面板容器
 *   - `overlay.bubble`    悬浮气泡容器
 *
 * 承载能力（能塞什么）由**容器类型**决定：Compose 容器什么都能塞，
 * View 容器只能塞 View/Surface —— 塞不下时会在日志里明说，不静默丢弃。
 */
sealed class BnmMountContent {

    /** 任意 View（SurfaceView / TextureView / Canvas 自绘 View 都算）。 */
    class ViewContent(val view: View) : BnmMountContent()

    /** 任意 Compose 内容（只能放进 Compose 容器）。 */
    class ComposeContent(val content: @Composable () -> Unit) : BnmMountContent()
}

/** 宿主交给插件的容器句柄。 */
interface BnmMountTarget {
    val context: Context
    val slot: String

    /**
     * 覆盖层默认不接收触摸（免得挡住下面所有东西）；插件要交互就打开它。
     * 页面容器本来就交互，调用它没有副作用。
     */
    fun setInteractive(interactive: Boolean)

    /** 把内容放进容器（View 容器里放 Compose 内容会返回 false）。 */
    fun attach(content: BnmMountContent): Boolean
}

/**
 * 一条挂载（插件注册到扩展点 `render.mounts`）：
 * `create` 拿容器句柄，返回要画的东西；返回 null 表示这次不画。
 */
class BnmMount(
    val id: String,
    val slot: String,
    val label: String = id,
    val order: Int = 0,
    val requires: List<String> = emptyList(),
    val create: (BnmMountTarget) -> BnmMountContent?
)

/** 宿主承认的槽位（渲染点必须在这里面；写错槽位的挂载永远不会被画出来）。 */
object BnmMountSlots {
    const val PAGE_CONTAINER = "page.container"
    const val OVERLAY_LAYER = "overlay.layer"
    const val OVERLAY_PANEL = "overlay.panel"
    const val OVERLAY_BUBBLE = "overlay.bubble"

    val ALL = listOf(PAGE_CONTAINER, OVERLAY_LAYER, OVERLAY_PANEL, OVERLAY_BUBBLE)

    fun isKnown(slot: String): Boolean = slot in ALL
}

/** `render.mounts` 句柄：自省 + 取某个槽位当前可用的挂载。 */
class BnmMountsHandle(private val registryProvider: () -> BnmRegistry<BnmMount>?) {

    fun slots(): List<String> = BnmMountSlots.ALL

    fun all(): List<BnmMount> = registryProvider()?.all().orEmpty()

    fun of(slot: String): List<BnmMount> = all().filter { it.slot == slot }.sortedBy { it.order }

    fun count(): Int = all().size
}

/** 宿主侧的容器装配器（渲染点调它；内核里没有"某个功能"的专用代码）。 */
object BnmMountsHost {

    /** 某个槽位里当前该画的挂载（按 order；`requires` 没就绪的先不画）。 */
    fun attachments(host: BnmHost?, slot: String): List<BnmMount> {
        val h = host ?: return emptyList()
        return h.registries.mounts.all()
            .filter { it.slot == slot }
            .filter { mount -> mount.requires.all { h.isCapabilityReady(it) } }
            .sortedBy { it.order }
    }

    /**
     * 把一个 ViewGroup 容器登记成某个槽位的容器：容器里会按顺序装进该槽位的内容。
     * 返回的句柄撤销时把装进去的 View 全部移除。
     */
    fun attachInto(
        host: BnmHost?,
        container: ViewGroup,
        slot: String,
        onInteractiveChanged: ((Boolean) -> Unit)? = null
    ): BnmDisposable {
        val target = BnmViewMountTarget(container, slot, onInteractiveChanged)
        val added = ArrayList<View>(4)
        attachments(host, slot).forEach { mount ->
            val content = runCatching { mount.create(target) }.getOrNull() ?: return@forEach
            when (content) {
                is BnmMountContent.ViewContent -> if (target.attach(content)) added += content.view
                is BnmMountContent.ComposeContent -> host?.log(
                    "挂载 " + mount.id + " 想往 " + slot + " 塞 Compose 内容，但那是 View 容器（请改用页面槽位 " +
                        BnmMountSlots.PAGE_CONTAINER + "）"
                )
            }
        }
        return disposableOf { added.forEach { view -> runCatching { container.removeView(view) } } }
    }
}

private class BnmViewMountTarget(
    private val container: ViewGroup,
    override val slot: String,
    private val onInteractiveChanged: ((Boolean) -> Unit)?
) : BnmMountTarget {

    override val context: Context get() = container.context

    override fun setInteractive(interactive: Boolean) {
        onInteractiveChanged?.let { runCatching { it(interactive) } }
    }

    override fun attach(content: BnmMountContent): Boolean = when (content) {
        is BnmMountContent.ViewContent -> runCatching {
            container.addView(content.view)
            true
        }.getOrDefault(false)
        is BnmMountContent.ComposeContent -> false
    }
}
