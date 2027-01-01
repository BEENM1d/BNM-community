package com.beenm.bnm.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.handles.BnmMount
import com.beenm.bnm.core.handles.BnmMountContent
import com.beenm.bnm.core.handles.BnmMountTarget
import com.beenm.bnm.core.handles.BnmMountsHost

/**
 * 挂载槽位（P2 / D4）：插件注册到 `render.mounts` 的内容在这里被画出来。
 *
 * 渲染点只有这一句话：**给容器，塞任意 Compose 或任意 View/Surface**。
 * 槽位里没东西时什么都不画（不占位、不留空窗）。
 */
@Composable
fun BnmMountSlot(slot: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val host = BnmHost.instanceOrNull()
    var version by remember { mutableStateOf(0) }
    DisposableEffect(host) {
        val registry = host?.registries?.mounts
        val registration = registry?.addChangeListener { version++ }
        val bus = host?.events?.on("bnm.mount.slot", BnmHost.EVENT_MOUNTS_CHANGED) { version++ }
        onDispose {
            registration?.dispose()
            bus?.dispose()
        }
    }
    val mounts = remember(version, slot) { BnmMountsHost.attachments(host, slot) }
    if (mounts.isEmpty()) return
    Box(modifier = modifier) {
        mounts.forEach { mount ->
            key(mount.id) { BnmMountContentHost(mount = mount, slot = slot, context = context) }
        }
    }
}

@Composable
private fun BnmMountContentHost(mount: BnmMount, slot: String, context: Context) {
    val content = remember(mount, slot) {
        runCatching { mount.create(BnmComposeMountTarget(slot, context)) }.getOrNull()
    }
    when (content) {
        // View / Surface：直接塞进 Compose 树（AndroidView 就是那个"容器里的一个位置"）
        is BnmMountContent.ViewContent -> AndroidView(factory = { content.view })
        is BnmMountContent.ComposeContent -> content.content()
        null -> Unit
    }
}

/** Compose 槽位的容器句柄：内容由渲染器直接摆放，所以 [attach] 只做记账。 */
private class BnmComposeMountTarget(
    override val slot: String,
    override val context: Context
) : BnmMountTarget {

    /** 页面容器本来就吃触摸（要不要挡由插件的视图自己决定）。 */
    var interactive: Boolean = true
        private set

    override fun setInteractive(interactive: Boolean) {
        this.interactive = interactive
    }

    override fun attach(content: BnmMountContent): Boolean = false
}
