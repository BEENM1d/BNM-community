package com.beenm.bnm.plugins.bnm_files

import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmCapability
import com.beenm.bnm.core.BnmHomeTile
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest
import com.beenm.bnm.core.BnmRoute

/**
 * 文件管理插件：在 BNM 目录里直接浏览、新建、删除、重命名、编辑、搜索文件。
 *
 * 三个挂载点，全部用宿主现成的扩展点，**不新增任何内核代码**：
 *
 * | 功能 | 挂载点 | 说明 |
 * |---|---|---|
 * | 文件管理页 | `page.routes` + `home.tiles` | Compose 页面，走共享 UI kit |
 *
 * 目录必须放在 `/storage/emulated/0/BNM` 根内——这条由 [BnmFileOps.underRoot] 在内核层强制，
 * 页面层拿不到绕过它的路径。
 */
object BnmFilesPlugin : BnmPlugin {

    const val ROUTE_ID = "files"
    const val TILE_ID = "home.tile.files"

    override val manifest = BnmPluginManifest(
        id = "bnm.files",
        name = "文件管理",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "App 内浏览/新建/删除/重命名/编辑/搜索 BNM 目录文件",
        author = "BEENM",
        requires = listOf(BnmCapability.STORAGE)
    )

    override fun install(ctx: BnmPluginContext) {
        // 1) 页面 + 首页入口
        ctx.reg.routes.add(
            ctx.pluginId,
            BnmRoute(
                id = ROUTE_ID,
                title = "文件管理",
                pageTitle = "BNM 目录文件",
                group = "工具",
                order = 69,
                analyticsName = "files",
                content = { shell -> BnmFileManagerScreen(shell) }
            )
        )
        ctx.reg.homeTiles.add(
            ctx.pluginId,
            BnmHomeTile(
                id = TILE_ID,
                title = "文件管理",
                subtitle = "",
                group = "工具",
                order = 96,
                routeId = ROUTE_ID,
                detail = "BNM 目录"
            )
        )

        ctx.log("文件管理已装载：首页入口 $TILE_ID → $ROUTE_ID")
    }
}
