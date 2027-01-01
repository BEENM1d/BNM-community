package com.beenm.bnm.core

import com.beenm.bnm.core.ui.BnmDeclarativePageScreen


/**
 * 把插件声明的【页面】注册成真实路由，并按需生成首页入口与设置分区。
 * 这样"不写代码"的插件也能加界面。
 */
object BnmDeclarativePages {

    fun register(ctx: BnmPluginContext, pages: List<BnmDeclarativePage>) {
        if (pages.isEmpty()) return
        pages.forEach { page ->
            ctx.reg.routes.add(
                ctx.pluginId,
                BnmRoute(
                    id = page.id,
                    title = page.title,
                    pageTitle = page.pageTitle,
                    group = page.group,
                    order = page.order,
                    showBack = page.showBack,
                    content = { shell -> BnmDeclarativePageScreen(page = page, pluginId = ctx.pluginId, shell = shell) }
                ),
                order = page.order
            )

            if (page.homeTile) {
                ctx.reg.homeTiles.add(
                    ctx.pluginId,
                    BnmHomeTile(
                        id = ctx.pluginId + ".tile." + page.id,
                        title = page.title,
                        subtitle = page.pageTitle,
                        group = page.group,
                        order = page.order,
                        routeId = page.id,
                        detail = "插件页"
                    ),
                    order = page.order
                )
            }

            if (page.settingsSection) {
                ctx.reg.settingsSections.add(
                    ctx.pluginId,
                    BnmSettingsSection(
                        id = ctx.pluginId + ".section." + page.id,
                        title = page.title,
                        summary = page.pageTitle,
                        group = "插件",
                        order = page.order,
                        routeId = page.id
                    ),
                    order = page.order
                )
            }
        }
        ctx.log("声明式页面已注册 " + pages.size + " 个：" + pages.joinToString { it.id })
    }
}
