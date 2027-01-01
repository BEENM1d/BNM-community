package com.beenm.bnm.plugins.data

import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmCommandSource
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest


/**
 * 数据类插件：命令库、主题、安全。
 *
 * P1 先把"贡献"注册出来（管理页可见），P2 起让消费端真正只认注册表：
 *   - bnm.command.library → 命令库来源（内置资产 + 外部插件增量）
 *   - bnm.theme           → 主题预设
 *   - bnm.security        → 安全校验与防篡改
 */

/** 命令库来源（内置资产） */
object BnmCommandLibraryPlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.command.library",
        name = "命令库",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "整合安装包内置命令库与外部插件提供的命令库增量"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.reg.commandSources.add(
            ctx.pluginId,
            BnmCommandSource(
                id = "commands.bundled",
                title = "安装包内置命令库",
                order = 0,
                description = "command_library_default.json",
                load = { context ->
                    runCatching {
                        context.assets.open("command_library_default.json")
                            .bufferedReader(Charsets.UTF_8).use { it.readText() }
                    }.getOrNull()
                }
            ),
            order = 0
        )
    }
}

/** 主题 */
object BnmThemePlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.theme",
        name = "主题与界面",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "主题预设、UI 自定义配置；主界面与悬浮窗共用同一套主题"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.log("主题插件已装载（主题预设列表由 builtin 主题 + 外部主题插件共同提供）")
    }
}

/** 安全 */
object BnmSecurityPlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.security",
        name = "安全加固",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "签名校验、运行环境检查、崩溃取证；插件化不降低这里的强度"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.log("安全插件已装载（payload / 签名 / SecurityGuard 逻辑不在插件层，保持原有强度）")
    }
}
