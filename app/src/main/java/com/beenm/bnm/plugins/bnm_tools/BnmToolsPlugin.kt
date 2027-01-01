package com.beenm.bnm.plugins.tools

import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest

/**
 * 命令库 / 配置 / 文件 / 清单 / 插件脚手架工具。
 *
 * 这些是面向用户的具体编辑与备份功能，不是内核机制；设置页和 CLI 都属于插件，
 * 它们直接依赖本插件提供的纯工具对象。宿主只在 app.start 后触发一次清单生成。
 */
object BnmToolsPlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.tools",
        name = "本地工具",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "命令/枚举/选择器编辑、配置包、文件浏览、可覆盖清单与插件脚手架"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.on(BnmHost.EVENT_APP_START) {
            Thread {
                runCatching { BnmInventory.ensure(ctx.hostContext) }
                    .onFailure { ctx.log("生成可覆盖清单失败：" + (it.message ?: it.javaClass.simpleName)) }
            }.apply {
                isDaemon = true
                name = "bnm-inventory"
            }.start()
        }
        ctx.log("本地工具插件已装载（命令库编辑 / 配置包 / 文件浏览 / 插件骨架 / 可覆盖清单）")
    }
}
