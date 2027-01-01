package com.beenm.bnm.ui.customization

import android.content.SharedPreferences
import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import com.beenm.bnm.core.ui.toast

const val UI_CUSTOMIZATION_PROFILES_PREF_KEY = "ui_customization_profiles_json"
const val UI_CUSTOMIZATION_ACTIVE_PROFILE_PREF_KEY = "ui_customization_active_profile_id"
const val UI_CUSTOMIZATION_SCHEMA_VERSION = 1

val LocalBnmUiCustomization = staticCompositionLocalOf { UiCustomizationProfile.defaultProfile() }

data class UiCustomizationProfile(
    val id: String,
    val name: String,
    val description: String = "",
    val version: Int = UI_CUSTOMIZATION_SCHEMA_VERSION,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val themeTokens: UiThemeTokens = UiThemeTokens(),
    val screenOverrides: Map<String, UiScreenOverride> = emptyMap(),
    val overlayOverrides: Map<String, UiComponentStyle> = emptyMap(),
    val componentStyles: Map<String, UiComponentStyle> = emptyMap(),
    val assetLibrary: List<UiAssetRef> = emptyList(),
    val advancedDsl: String = "",
    val enabled: Boolean = false,
    val safeMode: Boolean = false
) {
    companion object {
        const val DEFAULT_PROFILE_ID = "builtin_default_ui"

        fun defaultProfile(): UiCustomizationProfile = UiCustomizationProfile(
            id = DEFAULT_PROFILE_ID,
            name = "默认 UI",
            description = "内置安全默认界面",
            enabled = false,
            safeMode = false
        )

        fun createUserProfile(name: String = "自定义 UI"): UiCustomizationProfile {
            val now = System.currentTimeMillis()
            return UiCustomizationProfile(
                id = "ui_$now",
                name = name.ifBlank { "自定义 UI" },
                description = "可视化 UI 编辑器配置",
                createdAt = now,
                updatedAt = now,
                enabled = true,
                themeTokens = UiThemeTokens(
                    accent = "#3B82F6",
                    background = "#F4F6F8",
                    surface = "#FFFFFF",
                    surfaceAlt = "#F7F8FA",
                    textPrimary = "#20242A",
                    textSecondary = "#52606D",
                    outline = "#D9DEE5"
                ),
                componentStyles = UiCustomizationCatalog.defaultComponentIds().associateWith {
                    UiComponentStyle()
                }
            )
        }
    }
}

data class UiThemeTokens(
    val accent: String = "#3B82F6",
    val accentText: String = "#FFFFFF",
    val background: String = "#F4F6F8",
    val surface: String = "#FFFFFF",
    val surfaceAlt: String = "#F7F8FA",
    val surfaceMuted: String = "#EEF1F4",
    val textPrimary: String = "#20242A",
    val textSecondary: String = "#52606D",
    val textMuted: String = "#7B8794",
    val outline: String = "#D9DEE5",
    val outlineStrong: String = "#B8C1CC",
    val success: String = "#16A34A",
    val warning: String = "#D97706",
    val error: String = "#DC2626",
    val info: String = "#2563EB",
    val fontScale: Float = 1f,
    val codeFontScale: Float = 1f,
    val compactMode: Boolean = false
)

data class UiScreenOverride(
    val componentOrder: List<String> = emptyList(),
    val hiddenComponents: Set<String> = emptySet(),
    val displayNames: Map<String, String> = emptyMap()
)

data class UiComponentStyle(
    val enabled: Boolean = true,
    val fillColor: String? = null,
    val textColor: String? = null,
    val secondaryTextColor: String? = null,
    val strokeColor: String? = null,
    val strokeWidthDp: Float? = null,
    val radiusDp: Float? = null,
    val alphaPercent: Int? = null,
    val paddingDp: Float? = null,
    val marginDp: Float? = null,
    val minHeightDp: Float? = null,
    val minWidthDp: Float? = null,
    val fontScale: Float? = null,
    val fontWeight: String? = null,
    val backgroundAssetId: String? = null,
    val backgroundImageMode: String? = null,
    val gradientStart: String? = null,
    val gradientEnd: String? = null,
    val gradientAngle: Int? = null,
    val selectedFillColor: String? = null,
    val selectedTextColor: String? = null,
    val pressedAlphaPercent: Int? = null,
    val disabledAlphaPercent: Int? = null,
    val shadowAlphaPercent: Int? = null,
    val shadowRadiusDp: Float? = null,
    val blurDp: Float? = null,
    val align: String? = null,
    val iconAssetId: String? = null
)

data class UiAssetRef(
    val assetId: String,
    val name: String,
    val uri: String,
    val type: String = "image",
    val createdAt: Long = System.currentTimeMillis()
)

data class UiCustomizationValidationResult(
    val valid: Boolean,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList()
)

data class UiCustomizationImportResult(
    val ok: Boolean,
    val profile: UiCustomizationProfile? = null,
    val message: String
)

object UiCustomizationCatalog {
    const val SCREEN_HOME = "screen.home"
    const val SCREEN_SETTINGS = "screen.settings"
    const val SCREEN_AI_AGENT = "screen.ai_agent"
    const val SCREEN_BCT = "screen.bct"
    const val SCREEN_COMMAND_LIBRARY = "screen.command_library"
    const val SCREEN_OVERLAY = "screen.overlay"

    val screens: List<Pair<String, String>> = listOf(
        SCREEN_HOME to "首页",
        SCREEN_SETTINGS to "设置页",
        SCREEN_AI_AGENT to "AI Agent",
        SCREEN_BCT to "BCT 页",
        "screen.music" to "音符区",
        SCREEN_COMMAND_LIBRARY to "命令库",
        "screen.public_bct" to "公共 BCT 库",
        "screen.auth" to "登录注册页",
        SCREEN_OVERLAY to "悬浮窗主页",
        "overlay.command" to "命令页签",
        "overlay.query" to "ID 查询页签",
        "overlay.bct" to "BCT 页签",
        "overlay.music" to "音符页签",
        "overlay.keypad" to "按键控制页签",
        "overlay.completion" to "命令补全面板",
        "overlay.external_completion" to "外部输入补全面板"
    )

    val componentLabels: List<Pair<String, String>> = listOf(
        "app.card" to "App 卡片",
        "app.primary_button" to "主按钮",
        "app.secondary_button" to "次按钮",
        "app.input" to "输入框",
        "app.dialog" to "弹窗",
        "app.tab" to "页签",
        "app.toast" to "Toast",
        "editor.bct" to "BCT 编辑器",
        "editor.command" to "命令编辑器",
        "overlay.bubble" to "悬浮球",
        "overlay.panel" to "悬浮窗主面板",
        "overlay.title_bar" to "悬浮窗标题栏",
        "overlay.collapse" to "收起按钮",
        "overlay.tab_bar" to "悬浮窗页签栏",
        "overlay.command_input" to "命令输入框",
        "overlay.completion_item" to "补全候选项",
        "overlay.keypad_button" to "按键控制按钮",
        "overlay.bct_toast" to "BCT 执行提示",
        "app.navigation.back" to "返回按钮",
        "app.settings.restoreDefault" to "恢复默认 UI",
        "app.permission.keyAuth" to "关键权限入口"
    )

    val criticalComponentIds: Set<String> = setOf(
        "overlay.collapse",
        "app.navigation.back",
        "app.settings.restoreDefault",
        "app.permission.keyAuth"
    )

    fun defaultComponentIds(): List<String> = componentLabels.map { it.first }

    fun isKnownComponentId(componentId: String): Boolean {
        return defaultComponentIds().contains(componentId)
    }
}

object UiCustomizationStorage {
    fun readProfiles(prefs: SharedPreferences): List<UiCustomizationProfile> {
        val raw = prefs.getString(UI_CUSTOMIZATION_PROFILES_PREF_KEY, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val obj = array.optJSONObject(index) ?: continue
                    UiCustomizationJson.profileFromJson(obj)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveProfiles(prefs: SharedPreferences, profiles: List<UiCustomizationProfile>) {
        val array = JSONArray()
        profiles.forEach { array.put(UiCustomizationJson.profileToJson(it)) }
        prefs.edit().putString(UI_CUSTOMIZATION_PROFILES_PREF_KEY, array.toString()).apply()
    }

    fun activeProfileId(prefs: SharedPreferences): String? {
        return prefs.getString(UI_CUSTOMIZATION_ACTIVE_PROFILE_PREF_KEY, null)
    }

    fun getActiveProfile(prefs: SharedPreferences): UiCustomizationProfile {
        val activeId = activeProfileId(prefs).orEmpty()
        return readProfiles(prefs).firstOrNull { it.id == activeId && it.enabled && !it.safeMode }
            ?: UiCustomizationProfile.defaultProfile()
    }

    fun upsertProfile(
        prefs: SharedPreferences,
        profile: UiCustomizationProfile,
        makeActive: Boolean
    ): UiCustomizationProfile {
        val normalized = profile.copy(updatedAt = System.currentTimeMillis())
        val profiles = readProfiles(prefs).filterNot { it.id == normalized.id } + normalized
        saveProfiles(prefs, profiles)
        if (makeActive) {
            prefs.edit().putString(UI_CUSTOMIZATION_ACTIVE_PROFILE_PREF_KEY, normalized.id).apply()
        }
        return normalized
    }

    fun setActiveProfile(prefs: SharedPreferences, profileId: String?) {
        val edit = prefs.edit()
        if (profileId.isNullOrBlank() || profileId == UiCustomizationProfile.DEFAULT_PROFILE_ID) {
            edit.remove(UI_CUSTOMIZATION_ACTIVE_PROFILE_PREF_KEY)
        } else {
            edit.putString(UI_CUSTOMIZATION_ACTIVE_PROFILE_PREF_KEY, profileId)
        }
        edit.apply()
    }

    fun deleteProfile(prefs: SharedPreferences, profileId: String) {
        val profiles = readProfiles(prefs).filterNot { it.id == profileId }
        saveProfiles(prefs, profiles)
        if (activeProfileId(prefs) == profileId) {
            prefs.edit().remove(UI_CUSTOMIZATION_ACTIVE_PROFILE_PREF_KEY).apply()
        }
    }

    fun importProfile(prefs: SharedPreferences, rawJson: String): UiCustomizationImportResult {
        val parsed = UiCustomizationJson.decodeProfile(rawJson)
            ?: return UiCustomizationImportResult(false, message = "JSON 解析失败，未导入")
        val validation = UiCustomizationValidator.validate(parsed)
        if (!validation.valid) {
            return UiCustomizationImportResult(false, parsed, validation.errors.joinToString("\n"))
        }
        val existingNames = readProfiles(prefs).map { it.name }.toSet()
        var imported = parsed.copy(
            id = if (parsed.id.startsWith("ui_")) parsed.id else "ui_${System.currentTimeMillis()}",
            name = uniqueName(parsed.name.ifBlank { "导入 UI" }, existingNames),
            updatedAt = System.currentTimeMillis()
        )
        if (readProfiles(prefs).any { it.id == imported.id }) {
            imported = imported.copy(id = "ui_${System.currentTimeMillis()}")
        }
        upsertProfile(prefs, imported, makeActive = false)
        return UiCustomizationImportResult(true, imported, "已导入：${imported.name}")
    }

    private fun uniqueName(baseName: String, existing: Set<String>): String {
        if (!existing.contains(baseName)) return baseName
        var index = 1
        while (existing.contains("$baseName 副本$index")) index++
        return "$baseName 副本$index"
    }
}

object UiCustomizationValidator {
    fun validate(profile: UiCustomizationProfile): UiCustomizationValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (profile.version != UI_CUSTOMIZATION_SCHEMA_VERSION) {
            errors += "schemaVersion/version 必须是 $UI_CUSTOMIZATION_SCHEMA_VERSION"
        }
        if (profile.id.isBlank()) errors += "id 不能为空"
        if (profile.name.isBlank()) errors += "名称不能为空"
        validateTokens(profile.themeTokens, errors, warnings)
        profile.componentStyles.forEach { (componentId, style) ->
            if (!UiCustomizationCatalog.isKnownComponentId(componentId)) {
                warnings += "未知组件 ID：$componentId，将按源码模式保留但不会应用"
            }
            validateStyle("组件 $componentId", style, errors, warnings)
        }
        profile.overlayOverrides.forEach { (componentId, style) ->
            validateStyle("悬浮窗 $componentId", style, errors, warnings)
        }
        profile.screenOverrides.forEach { (screenId, override) ->
            val illegalHidden = override.hiddenComponents.intersect(UiCustomizationCatalog.criticalComponentIds)
            if (illegalHidden.isNotEmpty()) {
                errors += "$screenId 不能隐藏关键组件：${illegalHidden.joinToString()}"
            }
        }
        val assetIds = profile.assetLibrary.map { it.assetId }.toSet()
        (profile.componentStyles.values + profile.overlayOverrides.values).forEach { style ->
            listOfNotNull(style.backgroundAssetId, style.iconAssetId).forEach { assetId ->
                if (!assetIds.contains(assetId)) {
                    warnings += "资源 $assetId 不存在，应用时会回退默认背景"
                }
            }
        }
        return UiCustomizationValidationResult(errors.isEmpty(), errors, warnings.distinct())
    }

    fun sanitize(profile: UiCustomizationProfile): UiCustomizationProfile {
        return profile.copy(
            themeTokens = profile.themeTokens.copy(
                fontScale = profile.themeTokens.fontScale.coerceIn(0.85f, 1.30f),
                codeFontScale = profile.themeTokens.codeFontScale.coerceIn(0.85f, 1.40f)
            ),
            componentStyles = profile.componentStyles.mapValues { (_, style) -> sanitizeStyle(style) },
            overlayOverrides = profile.overlayOverrides.mapValues { (_, style) -> sanitizeStyle(style) },
            screenOverrides = profile.screenOverrides.mapValues { (_, override) ->
                override.copy(
                    hiddenComponents = override.hiddenComponents - UiCustomizationCatalog.criticalComponentIds
                )
            }
        )
    }

    private fun sanitizeStyle(style: UiComponentStyle): UiComponentStyle {
        return style.copy(
            strokeWidthDp = style.strokeWidthDp?.coerceIn(0f, 6f),
            radiusDp = style.radiusDp?.coerceIn(0f, 48f),
            alphaPercent = style.alphaPercent?.coerceIn(20, 100),
            paddingDp = style.paddingDp?.coerceIn(0f, 48f),
            marginDp = style.marginDp?.coerceIn(0f, 48f),
            minHeightDp = style.minHeightDp?.coerceIn(0f, 320f),
            minWidthDp = style.minWidthDp?.coerceIn(0f, 480f),
            fontScale = style.fontScale?.coerceIn(0.75f, 1.60f),
            pressedAlphaPercent = style.pressedAlphaPercent?.coerceIn(20, 100),
            disabledAlphaPercent = style.disabledAlphaPercent?.coerceIn(10, 100),
            shadowAlphaPercent = style.shadowAlphaPercent?.coerceIn(0, 100),
            shadowRadiusDp = style.shadowRadiusDp?.coerceIn(0f, 48f),
            blurDp = style.blurDp?.coerceIn(0f, 32f),
            gradientAngle = style.gradientAngle?.let { normalizeAngle(it) }
        )
    }

    private fun validateTokens(tokens: UiThemeTokens, errors: MutableList<String>, warnings: MutableList<String>) {
        listOf(
            "accent" to tokens.accent,
            "accentText" to tokens.accentText,
            "background" to tokens.background,
            "surface" to tokens.surface,
            "surfaceAlt" to tokens.surfaceAlt,
            "surfaceMuted" to tokens.surfaceMuted,
            "textPrimary" to tokens.textPrimary,
            "textSecondary" to tokens.textSecondary,
            "textMuted" to tokens.textMuted,
            "outline" to tokens.outline,
            "outlineStrong" to tokens.outlineStrong,
            "success" to tokens.success,
            "warning" to tokens.warning,
            "error" to tokens.error,
            "info" to tokens.info
        ).forEach { (name, color) ->
            if (!isColor(color)) errors += "主题颜色 $name 非法：$color"
        }
        if (tokens.fontScale !in 0.85f..1.30f) warnings += "字体缩放会被限制到 85%-130%"
        if (tokens.codeFontScale !in 0.85f..1.40f) warnings += "代码字体缩放会被限制到 85%-140%"
    }

    private fun validateStyle(prefix: String, style: UiComponentStyle, errors: MutableList<String>, warnings: MutableList<String>) {
        listOf(
            "fillColor" to style.fillColor,
            "textColor" to style.textColor,
            "secondaryTextColor" to style.secondaryTextColor,
            "strokeColor" to style.strokeColor,
            "gradientStart" to style.gradientStart,
            "gradientEnd" to style.gradientEnd,
            "selectedFillColor" to style.selectedFillColor,
            "selectedTextColor" to style.selectedTextColor
        ).forEach { (name, color) ->
            if (color != null && !isColor(color)) errors += "$prefix 的 $name 颜色非法：$color"
        }
        if ((style.alphaPercent ?: 100) < 20) warnings += "$prefix 透明度过低，保存时会限制到 20%"
        if ((style.radiusDp ?: 0f) > 48f) warnings += "$prefix 圆角过大，保存时会限制到 48dp"
    }

    fun isColor(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        return Regex("""^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$""").matches(value.trim())
    }

    private fun normalizeAngle(value: Int): Int {
        val positive = ((value % 360) + 360) % 360
        return listOf(0, 45, 90, 135, 180, 225, 270, 315).minBy { kotlin.math.abs(it - positive) }
    }
}

object UiCustomizationJson {
    fun encodeProfile(profile: UiCustomizationProfile, pretty: Boolean = true): String {
        val obj = profileToJson(profile)
        return if (pretty) obj.toString(2) else obj.toString()
    }

    fun decodeProfile(rawJson: String): UiCustomizationProfile? {
        return runCatching {
            val obj = JSONObject(rawJson)
            profileFromJson(obj)
        }.getOrNull()
    }

    fun profileToJson(profile: UiCustomizationProfile): JSONObject {
        return JSONObject().apply {
            put("schemaVersion", UI_CUSTOMIZATION_SCHEMA_VERSION)
            put("id", profile.id)
            put("name", profile.name)
            put("description", profile.description)
            put("version", profile.version)
            put("createdAt", profile.createdAt)
            put("updatedAt", profile.updatedAt)
            put("themeTokens", themeTokensToJson(profile.themeTokens))
            put("screenOverrides", screenOverridesToJson(profile.screenOverrides))
            put("overlayOverrides", styleMapToJson(profile.overlayOverrides))
            put("componentStyles", styleMapToJson(profile.componentStyles))
            put("assetLibrary", assetsToJson(profile.assetLibrary))
            put("advancedDsl", profile.advancedDsl)
            put("enabled", profile.enabled)
            put("safeMode", profile.safeMode)
        }
    }

    fun profileFromJson(obj: JSONObject): UiCustomizationProfile? {
        val version = obj.optInt("schemaVersion", obj.optInt("version", UI_CUSTOMIZATION_SCHEMA_VERSION))
        val id = obj.optString("id").trim()
        val name = obj.optString("name").trim()
        if (id.isBlank() || name.isBlank()) return null
        return UiCustomizationProfile(
            id = id,
            name = name,
            description = obj.optString("description"),
            version = version,
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
            themeTokens = themeTokensFromJson(obj.optJSONObject("themeTokens")),
            screenOverrides = screenOverridesFromJson(obj.optJSONObject("screenOverrides")),
            overlayOverrides = styleMapFromJson(obj.optJSONObject("overlayOverrides")),
            componentStyles = styleMapFromJson(obj.optJSONObject("componentStyles")),
            assetLibrary = assetsFromJson(obj.optJSONArray("assetLibrary")),
            advancedDsl = obj.optString("advancedDsl"),
            enabled = obj.optBoolean("enabled", true),
            safeMode = obj.optBoolean("safeMode", false)
        )
    }

    private fun themeTokensToJson(tokens: UiThemeTokens): JSONObject = JSONObject().apply {
        put("accent", tokens.accent)
        put("accentText", tokens.accentText)
        put("background", tokens.background)
        put("surface", tokens.surface)
        put("surfaceAlt", tokens.surfaceAlt)
        put("surfaceMuted", tokens.surfaceMuted)
        put("textPrimary", tokens.textPrimary)
        put("textSecondary", tokens.textSecondary)
        put("textMuted", tokens.textMuted)
        put("outline", tokens.outline)
        put("outlineStrong", tokens.outlineStrong)
        put("success", tokens.success)
        put("warning", tokens.warning)
        put("error", tokens.error)
        put("info", tokens.info)
        put("fontScale", tokens.fontScale)
        put("codeFontScale", tokens.codeFontScale)
        put("compactMode", tokens.compactMode)
    }

    private fun themeTokensFromJson(obj: JSONObject?): UiThemeTokens {
        val defaults = UiThemeTokens()
        if (obj == null) return defaults
        return UiThemeTokens(
            accent = obj.optString("accent", defaults.accent),
            accentText = obj.optString("accentText", defaults.accentText),
            background = obj.optString("background", defaults.background),
            surface = obj.optString("surface", defaults.surface),
            surfaceAlt = obj.optString("surfaceAlt", defaults.surfaceAlt),
            surfaceMuted = obj.optString("surfaceMuted", defaults.surfaceMuted),
            textPrimary = obj.optString("textPrimary", defaults.textPrimary),
            textSecondary = obj.optString("textSecondary", defaults.textSecondary),
            textMuted = obj.optString("textMuted", defaults.textMuted),
            outline = obj.optString("outline", defaults.outline),
            outlineStrong = obj.optString("outlineStrong", defaults.outlineStrong),
            success = obj.optString("success", defaults.success),
            warning = obj.optString("warning", defaults.warning),
            error = obj.optString("error", defaults.error),
            info = obj.optString("info", defaults.info),
            fontScale = obj.optDouble("fontScale", defaults.fontScale.toDouble()).toFloat(),
            codeFontScale = obj.optDouble("codeFontScale", defaults.codeFontScale.toDouble()).toFloat(),
            compactMode = obj.optBoolean("compactMode", defaults.compactMode)
        )
    }

    private fun screenOverridesToJson(map: Map<String, UiScreenOverride>): JSONObject = JSONObject().apply {
        map.forEach { (key, value) ->
            put(key, JSONObject().apply {
                put("componentOrder", JSONArray(value.componentOrder))
                put("hiddenComponents", JSONArray(value.hiddenComponents.toList()))
                put("displayNames", JSONObject(value.displayNames))
            })
        }
    }

    private fun screenOverridesFromJson(obj: JSONObject?): Map<String, UiScreenOverride> {
        if (obj == null) return emptyMap()
        return buildMap {
            obj.keys().forEach { key ->
                val item = obj.optJSONObject(key) ?: return@forEach
                put(
                    key,
                    UiScreenOverride(
                        componentOrder = item.optJSONArray("componentOrder").toStringList(),
                        hiddenComponents = item.optJSONArray("hiddenComponents").toStringList().toSet(),
                        displayNames = item.optJSONObject("displayNames").toStringMap()
                    )
                )
            }
        }
    }

    private fun styleMapToJson(map: Map<String, UiComponentStyle>): JSONObject = JSONObject().apply {
        map.forEach { (key, value) -> put(key, styleToJson(value)) }
    }

    private fun styleMapFromJson(obj: JSONObject?): Map<String, UiComponentStyle> {
        if (obj == null) return emptyMap()
        return buildMap {
            obj.keys().forEach { key ->
                obj.optJSONObject(key)?.let { put(key, styleFromJson(it)) }
            }
        }
    }

    private fun styleToJson(style: UiComponentStyle): JSONObject = JSONObject().apply {
        put("enabled", style.enabled)
        putNullable("fillColor", style.fillColor)
        putNullable("textColor", style.textColor)
        putNullable("secondaryTextColor", style.secondaryTextColor)
        putNullable("strokeColor", style.strokeColor)
        putNullable("strokeWidthDp", style.strokeWidthDp)
        putNullable("radiusDp", style.radiusDp)
        putNullable("alphaPercent", style.alphaPercent)
        putNullable("paddingDp", style.paddingDp)
        putNullable("marginDp", style.marginDp)
        putNullable("minHeightDp", style.minHeightDp)
        putNullable("minWidthDp", style.minWidthDp)
        putNullable("fontScale", style.fontScale)
        putNullable("fontWeight", style.fontWeight)
        putNullable("backgroundAssetId", style.backgroundAssetId)
        putNullable("backgroundImageMode", style.backgroundImageMode)
        putNullable("gradientStart", style.gradientStart)
        putNullable("gradientEnd", style.gradientEnd)
        putNullable("gradientAngle", style.gradientAngle)
        putNullable("selectedFillColor", style.selectedFillColor)
        putNullable("selectedTextColor", style.selectedTextColor)
        putNullable("pressedAlphaPercent", style.pressedAlphaPercent)
        putNullable("disabledAlphaPercent", style.disabledAlphaPercent)
        putNullable("shadowAlphaPercent", style.shadowAlphaPercent)
        putNullable("shadowRadiusDp", style.shadowRadiusDp)
        putNullable("blurDp", style.blurDp)
        putNullable("align", style.align)
        putNullable("iconAssetId", style.iconAssetId)
    }

    private fun styleFromJson(obj: JSONObject): UiComponentStyle = UiComponentStyle(
        enabled = obj.optBoolean("enabled", true),
        fillColor = obj.optNullableString("fillColor"),
        textColor = obj.optNullableString("textColor"),
        secondaryTextColor = obj.optNullableString("secondaryTextColor"),
        strokeColor = obj.optNullableString("strokeColor"),
        strokeWidthDp = obj.optNullableFloat("strokeWidthDp"),
        radiusDp = obj.optNullableFloat("radiusDp"),
        alphaPercent = obj.optNullableInt("alphaPercent"),
        paddingDp = obj.optNullableFloat("paddingDp"),
        marginDp = obj.optNullableFloat("marginDp"),
        minHeightDp = obj.optNullableFloat("minHeightDp"),
        minWidthDp = obj.optNullableFloat("minWidthDp"),
        fontScale = obj.optNullableFloat("fontScale"),
        fontWeight = obj.optNullableString("fontWeight"),
        backgroundAssetId = obj.optNullableString("backgroundAssetId"),
        backgroundImageMode = obj.optNullableString("backgroundImageMode"),
        gradientStart = obj.optNullableString("gradientStart"),
        gradientEnd = obj.optNullableString("gradientEnd"),
        gradientAngle = obj.optNullableInt("gradientAngle"),
        selectedFillColor = obj.optNullableString("selectedFillColor"),
        selectedTextColor = obj.optNullableString("selectedTextColor"),
        pressedAlphaPercent = obj.optNullableInt("pressedAlphaPercent"),
        disabledAlphaPercent = obj.optNullableInt("disabledAlphaPercent"),
        shadowAlphaPercent = obj.optNullableInt("shadowAlphaPercent"),
        shadowRadiusDp = obj.optNullableFloat("shadowRadiusDp"),
        blurDp = obj.optNullableFloat("blurDp"),
        align = obj.optNullableString("align"),
        iconAssetId = obj.optNullableString("iconAssetId")
    )

    private fun assetsToJson(assets: List<UiAssetRef>): JSONArray = JSONArray().apply {
        assets.forEach { asset ->
            put(JSONObject().apply {
                put("assetId", asset.assetId)
                put("name", asset.name)
                put("uri", asset.uri)
                put("type", asset.type)
                put("createdAt", asset.createdAt)
            })
        }
    }

    private fun assetsFromJson(array: JSONArray?): List<UiAssetRef> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                val assetId = obj.optString("assetId")
                val uri = obj.optString("uri")
                if (assetId.isBlank() || uri.isBlank()) continue
                add(
                    UiAssetRef(
                        assetId = assetId,
                        name = obj.optString("name", assetId),
                        uri = uri,
                        type = obj.optString("type", "image"),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
    }

    private fun JSONObject.putNullable(key: String, value: Any?) {
        if (value == null) {
            put(key, JSONObject.NULL)
        } else {
            put(key, value)
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() }
    }

    private fun JSONObject.optNullableFloat(key: String): Float? {
        if (!has(key) || isNull(key)) return null
        return optDouble(key).toFloat()
    }

    private fun JSONObject.optNullableInt(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return optInt(key)
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) {
                optString(index).trim().takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
    }

    private fun JSONObject?.toStringMap(): Map<String, String> {
        if (this == null) return emptyMap()
        return buildMap {
            keys().forEach { key ->
                optString(key).takeIf { it.isNotBlank() }?.let { put(key, it) }
            }
        }
    }
}

fun String.asNormalizedUiColorOrNull(): String? {
    val value = trim()
    return if (UiCustomizationValidator.isColor(value)) value.uppercase(Locale.US) else null
}
