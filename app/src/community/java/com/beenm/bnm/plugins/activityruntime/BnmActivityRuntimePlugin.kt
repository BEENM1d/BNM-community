package com.beenm.bnm.plugins.activityruntime

import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmActivityRootContribution
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest

/** Community Edition 主界面运行时：只注册社区版路由壳。 */
object BnmActivityRuntimePlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.activity.runtime",
        name = "主界面运行时",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "社区版 Activity 根组件：主题、导航栈与通用页面壳"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.reg.activityRoots.add(
            providerId = ctx.pluginId,
            item = BnmActivityRootContribution(
                id = "app.activity-root.community",
                content = { host -> BnmActivityRootContent(host) }
            ),
            order = 0
        )
    }
}
