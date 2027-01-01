package com.beenm.bnm.plugins.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmAppShell
import com.beenm.bnm.core.BnmHomeTile
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest
import com.beenm.bnm.core.BnmRoute
import com.beenm.bnm.core.effectiveDetail
import com.beenm.bnm.plugins.data.BnmCommandSources
import com.beenm.bnm.plugins.overlayengine.CommandTextLanguage

/** Community Edition 首页：只展示已装载的非 BCT/非联网插件贡献的入口。 */
object BnmHomePlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.home",
        name = "首页",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "社区版首页：本地插件入口列表",
        author = "BEENM"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.reg.routes.add(
            ctx.pluginId,
            BnmRoute(
                id = "home",
                title = "首页",
                pageTitle = "BNM 社区版",
                group = "核心",
                order = 0,
                showBack = false,
                analyticsName = "home",
                content = { shell -> CommunityHome(shell) }
            )
        )
        ctx.reg.routes.add(
            ctx.pluginId,
            BnmRoute(
                id = "commands",
                title = "命令库",
                pageTitle = "内置命令库",
                group = "工具",
                order = 20,
                analyticsName = "commands",
                content = { CommunityCommandLibrary() }
            )
        )
        ctx.reg.homeTiles.add(
            ctx.pluginId,
            BnmHomeTile(
                id = "home.tile.commands",
                title = "命令库",
                group = "工具",
                order = 20,
                routeId = "commands",
                detail = "本地内置命令"
            )
        )
    }
}

@Composable
private fun CommunityCommandLibrary() {
    val context = LocalContext.current
    val commands = remember {
        runCatching {
            BnmCommandSources.effectiveLibrary(context, "command_library_default.json")
                .commandSnapshot(CommandTextLanguage.AUTO)
                .entries
                .sortedBy { it.key }
        }.getOrDefault(emptyList())
    }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        items(commands, key = { it.key }) { (name, description) ->
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text("/$name", style = MaterialTheme.typography.titleMedium)
                if (description.isNotBlank()) {
                    Text(description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun CommunityHome(shell: BnmAppShell) {
    val tiles = BnmHost.require().homeTiles()
        .sortedWith(compareBy({ it.group }, { it.order }, { it.id }))
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("BNM 社区版", style = MaterialTheme.typography.headlineSmall)
        Text(
            "本地功能 · 无 BCT · 无联网功能",
            style = MaterialTheme.typography.bodyMedium
        )
        if (tiles.isEmpty()) {
            Text("当前没有已装载的本地功能插件。", modifier = Modifier.padding(top = 12.dp))
        }
        tiles.forEach { tile ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable {
                    tile.onClick?.invoke() ?: tile.routeId?.let { shell.navigate(it) }
                }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(tile.title, style = MaterialTheme.typography.titleMedium)
                    if (tile.subtitle.isNotBlank()) {
                        Text(tile.subtitle, style = MaterialTheme.typography.bodySmall)
                    }
                    tile.effectiveDetail()?.let { detail ->
                        Text(detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
