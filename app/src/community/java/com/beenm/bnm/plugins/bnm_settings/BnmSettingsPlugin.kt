package com.beenm.bnm.plugins.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.beenm.bnm.BuildConfig
import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.core.BnmAppShell
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest
import com.beenm.bnm.core.BnmRoute

/** Community Edition 设置：只展示插件注册的本地设置分区。 */
object BnmSettingsPlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.settings",
        name = "设置",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "社区版本地设置"
    )

    override fun install(ctx: BnmPluginContext) {
        ctx.reg.routes.add(
            ctx.pluginId,
            BnmRoute(
                id = "settings",
                title = "设置",
                pageTitle = "社区版设置",
                group = "系统",
                order = 60,
                analyticsName = "settings",
                content = { shell -> CommunitySettings(shell) }
            )
        )
    }
}

@Composable
private fun CommunitySettings(shell: BnmAppShell) {
    val sections = BnmHost.require().settingsSections()
        .sortedWith(compareBy({ it.group }, { it.order }, { it.id }))
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("设置", style = MaterialTheme.typography.headlineSmall)
        Text(
            "BNM 社区版 ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "社区版不包含 BCT、联网、远程库、自动更新与 AI 功能。",
            style = MaterialTheme.typography.bodySmall
        )
        sections.forEach { section ->
            Button(
                onClick = { section.routeId?.let { shell.navigate(it) } },
                enabled = section.routeId != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(section.title)
            }
        }
    }
}
