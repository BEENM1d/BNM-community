package com.beenm.bnm.core.overlay


/**
 * 命令面板内部路由（从 OverlayService 搬出来的公共模型）。
 *
 * 为什么搬到 core：被外迁的悬浮窗页面（社区/远程库等）需要"我现在在哪一页"这个信息，
 * 以及页面自己的参数（用户名、库 id、baseUrl…），它们必须与宿主共享同一个路由类型。
 */
sealed class BnmCommandPanelRoute {
    data object CommandHome : BnmCommandPanelRoute()
    data object LibraryHub : BnmCommandPanelRoute()
    data object PublicLibraries : BnmCommandPanelRoute()
    data object MinecraftWikiRoute : BnmCommandPanelRoute()
    data object JsonEditorRoute : BnmCommandPanelRoute()
    data class RemoteLibraryDetailRoute(val libraryId: Int, val baseUrl: String) : BnmCommandPanelRoute()
    data class RemoteAuthorLibrariesRoute(val authorUsername: String, val baseUrl: String) : BnmCommandPanelRoute()
    data class RemoteUserProfileRoute(val username: String, val baseUrl: String) : BnmCommandPanelRoute()
    data class RemoteUserListRoute(
        val username: String,
        val title: String,
        val mode: String,
        val baseUrl: String
    ) : BnmCommandPanelRoute()

    data class RemoteLibraryCommentsRoute(
        val libraryId: Int,
        val baseUrl: String,
        val libraryTitle: String
    ) : BnmCommandPanelRoute()

    data class RemoteReportRoute(
        val baseUrl: String,
        val targetType: String,
        val targetId: Int,
        val targetTitle: String
    ) : BnmCommandPanelRoute()
}
