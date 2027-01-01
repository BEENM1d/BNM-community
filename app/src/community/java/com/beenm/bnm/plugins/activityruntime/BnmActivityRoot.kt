package com.beenm.bnm.plugins.activityruntime

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.beenm.bnm.core.BnmActivityRootHost
import com.beenm.bnm.core.BnmAppShell
import com.beenm.bnm.core.BnmCapability
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmPrefs
import com.beenm.bnm.core.LocalBnmAppShell
import com.beenm.bnm.core.ui.toast
import com.beenm.bnm.ui.customization.UiCustomizationStorage
import com.beenm.bnm.ui.theme.BNMTheme
import com.beenm.bnm.ui.theme.DEFAULT_THEME_PRESET_ID
import com.beenm.bnm.ui.theme.THEME_PRESET_PREF_KEY
import com.beenm.bnm.ui.theme.effectiveThemePresetId
import com.beenm.bnm.ui.theme.normalizeThemePresetId
import com.beenm.bnm.ui.theme.shouldUseDarkTheme

/**
 * Community Edition 主界面壳：只保留主题、路由、通用 Scaffold 与宿主壳，
 * 不包含 BCT、悬浮窗整壳、更新/远程库等官方能力。
 */
@Composable
internal fun BnmActivityRootContent(host: BnmActivityRootHost) {
    val context = LocalContext.current
    val prefs = host.prefs
    var themePresetId by remember {
        mutableStateOf(
            normalizeThemePresetId(
                prefs.getString(THEME_PRESET_PREF_KEY, DEFAULT_THEME_PRESET_ID)
            )
        )
    }
    val systemDark = isSystemInDarkTheme()
    val uiCustomizationProfile = remember { UiCustomizationStorage.getActiveProfile(prefs) }
    BNMTheme(
        darkTheme = shouldUseDarkTheme(themePresetId, systemDark),
        themePresetId = effectiveThemePresetId(themePresetId, systemDark),
        uiCustomizationProfile = uiCustomizationProfile
    ) {
        CommunityAppRoot(
            context = context,
            prefs = prefs,
            themePresetId = themePresetId,
            onThemePresetChange = { themePresetId = normalizeThemePresetId(it) }
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CommunityAppRoot(
    context: Context,
    prefs: SharedPreferences,
    themePresetId: String,
    onThemePresetChange: (String) -> Unit
) {
    var routeId by remember { mutableStateOf("home") }
    val routeStack = remember { mutableStateListOf<String>() }
    fun navigateTo(target: String) {
        if (target == routeId) return
        routeStack.add(routeId)
        routeId = target
    }
    fun goBack() {
        routeId = routeStack.removeLastOrNull() ?: "home"
    }

    val shell = object : BnmAppShell {
        override val context: Context = context
        override val prefs: SharedPreferences = prefs
        override val prefsStore: BnmPrefs = BnmPrefs(prefs)
        override val currentRouteId: String get() = routeId
        override fun navigate(routeId: String) = navigateTo(routeId)
        override fun goBack() = goBack()
        override fun isCapabilityReady(capability: String): Boolean =
            BnmHost.instanceOrNull()?.isCapabilityReady(capability) ?: false
        override fun toast(message: String) = toast(context, message)
        override fun binding(key: String): Any? = null
        override fun themePresetId(): String = themePresetId
        override fun setThemePresetId(id: String) = onThemePresetChange(id)
        override fun requestPluginsReload() { BnmHost.instanceOrNull()?.reload() }
    }

    val host = BnmHost.instanceOrNull()
    val route = host?.route(routeId)

    LaunchedEffect(Unit) {
        host?.capabilities?.setDirect(BnmCapability.THEME, true)
        host?.capabilities?.setDirect(BnmCapability.STORAGE, true)
        host?.capabilities?.setDirect(BnmCapability.OVERLAY, false)
        host?.capabilities?.setDirect(BnmCapability.NETWORK, false)
    }

    if (route?.hideShell == true) {
        Column(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalBnmAppShell provides shell) {
                route.content(shell)
            }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(route?.title ?: "BNM 社区版") },
                navigationIcon = {
                    if (routeStack.isNotEmpty()) {
                        TextButton(onClick = { goBack() }) { Text("返回") }
                    }
                }
            )
        },
        bottomBar = {
            BottomAppBar {
                TextButton(onClick = { navigateTo("home") }) { Text("首页") }
                TextButton(onClick = { navigateTo("settings") }) { Text("设置") }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            CompositionLocalProvider(LocalBnmAppShell provides shell) {
                if (route != null) {
                    route.content(shell)
                } else {
                    Text("页面不存在：$routeId", modifier = Modifier.padding(24.dp))
                }
            }
        }
    }
}
