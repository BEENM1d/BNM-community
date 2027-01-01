package com.beenm.bnm.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.beenm.bnm.core.BnmHost
import org.json.JSONObject
import java.util.Locale

const val THEME_PRESET_PREF_KEY = "theme_preset_id"
const val DEFAULT_THEME_PRESET_ID = "ca_light"
const val DARK_THEME_PRESET_ID = "ca_dark"
const val SYSTEM_THEME_PRESET_ID = "system"

data class AppThemePreset(
    val id: String,
    val label: String,
    val lightColorScheme: ColorScheme,
    val darkColorScheme: ColorScheme,
    val previewColors: List<Color>
)

private fun Color.mixWith(other: Color, ratio: Float): Color {
    val clamped = ratio.coerceIn(0f, 1f)
    val inverse = 1f - clamped
    return Color(
        red = red * inverse + other.red * clamped,
        green = green * inverse + other.green * clamped,
        blue = blue * inverse + other.blue * clamped,
        alpha = alpha * inverse + other.alpha * clamped
    )
}

private fun Color.lighten(ratio: Float): Color = mixWith(Color.White, ratio)

private fun Color.darken(ratio: Float): Color = mixWith(Color.Black, ratio)

private fun buildKernelScheme(
    accent: Color,
    accentMuted: Color,
    accentStrong: Color
): Pair<ColorScheme, ColorScheme> {
    val lightBackground = Color(0xFFF7F8FA)
    val lightSurface = Color(0xFFFFFFFF)
    val lightSurfaceAlt = Color(0xFFF0F2F5)
    val lightSurfaceMuted = Color(0xFFE9EEEE)
    val lightOutline = Color(0xFFD7DFE0)
    val lightOutlineStrong = Color(0xFFC1CCCF)
    val lightTextPrimary = Color(0xFF1D2930)
    val lightTextSecondary = Color(0xFF667780)
    val darkBackground = Color(0xFF12161F)
    val darkSurface = Color(0xFF1B2130)
    val darkSurfaceAlt = Color(0xFF232B3D)
    val darkSurfaceMuted = Color(0xFF2C3548)
    val darkOutline = Color(0xFF2C3548)
    val darkOutlineStrong = Color(0xFF3A455A)

    val light = lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        secondary = accentMuted,
        onSecondary = Color.White,
        tertiary = accentStrong,
        onTertiary = Color.White,
        background = lightBackground,
        onBackground = lightTextPrimary,
        surface = lightSurface,
        onSurface = lightTextPrimary,
        surfaceTint = accent.copy(alpha = 0.04f),
        surfaceVariant = lightSurfaceAlt,
        onSurfaceVariant = lightTextSecondary,
        outline = lightOutline,
        outlineVariant = lightOutlineStrong,
        error = BnmDanger,
        onError = Color.White,
        primaryContainer = Color(0xFFDCE8EE),
        onPrimaryContainer = lightTextPrimary,
        secondaryContainer = lightSurfaceMuted,
        onSecondaryContainer = lightTextPrimary,
        tertiaryContainer = accent.lighten(0.72f),
        onTertiaryContainer = lightTextPrimary,
        errorContainer = BnmDanger.copy(alpha = 0.12f),
        onErrorContainer = BnmDanger
    )
    val dark = darkColorScheme(
        primary = accent.lighten(0.24f),
        onPrimary = Color(0xFF07271D),
        secondary = accentMuted.lighten(0.10f),
        onSecondary = Color.White,
        tertiary = accent.lighten(0.22f),
        onTertiary = Color.White,
        background = darkBackground,
        onBackground = BnmTextPrimary,
        surface = darkSurface,
        onSurface = BnmTextPrimary,
        surfaceVariant = darkSurfaceAlt,
        onSurfaceVariant = BnmTextSecondary,
        surfaceTint = accent.copy(alpha = 0.04f),
        outline = darkOutline,
        outlineVariant = darkOutlineStrong,
        error = BnmDanger,
        onError = Color.White,
        primaryContainer = darkSurfaceAlt,
        onPrimaryContainer = BnmTextPrimary,
        secondaryContainer = darkSurfaceMuted,
        onSecondaryContainer = BnmTextPrimary,
        tertiaryContainer = darkSurfaceAlt,
        onTertiaryContainer = BnmTextPrimary,
        errorContainer = BnmDanger.copy(alpha = 0.18f),
        onErrorContainer = Color(0xFFFFD6D1)
    )
    return light to dark
}
private fun preset(
    id: String,
    label: String,
    accent: Color,
    accentMuted: Color,
    accentStrong: Color,
    forceDark: Boolean = false,
    previewColors: List<Color>? = null
): AppThemePreset {
    val (light, dark) = buildKernelScheme(accent, accentMuted, accentStrong)
    return AppThemePreset(
        id = id,
        label = label,
        lightColorScheme = if (forceDark) dark else light,
        darkColorScheme = dark,
        previewColors = previewColors ?: listOf(accentStrong, accent, accentMuted)
    )
}

val appThemePresets: List<AppThemePreset> = listOf(
    preset(
        id = "ca_light",
        label = "浅色经典",
        accent = Color(0xFF4B7B9A),
        accentMuted = Color(0xFF6C91A8),
        accentStrong = Color(0xFF1D2930)
    )
)

// ── 外部主题（插件贡献） ────────────────────────────────────────────────
//
// 主题现在也是插件贡献点：往 BNM/插件/<id>/themes/*.json 放一份主题 JSON，
// 重启或重新加载插件后就会出现在主题选择里，不需要改代码。
// JSON 支持中英文键：id/标识、title/名称、accent/主色、accentMuted/次色、accentStrong/深色。

private var externalThemeCacheKey: String = ""
private var externalThemeCache: List<AppThemePreset> = emptyList()

fun externalThemePresets(): List<AppThemePreset> {
    val contributions = BnmHost.instanceOrNull()?.registries?.themes?.all().orEmpty()
    if (contributions.isEmpty()) {
        externalThemeCacheKey = ""
        externalThemeCache = emptyList()
        return emptyList()
    }
    val key = contributions.joinToString("|") { it.id + "#" + it.json.hashCode() }
    if (key == externalThemeCacheKey) return externalThemeCache
    val parsed = contributions.mapNotNull { item -> parseExternalTheme(item.id, item.title, item.json) }
    externalThemeCacheKey = key
    externalThemeCache = parsed
    return parsed
}

/** 内置主题 + 插件主题 */
fun allThemePresets(): List<AppThemePreset> = appThemePresets + externalThemePresets()

internal fun parseExternalTheme(contributionId: String, fallbackTitle: String, jsonText: String): AppThemePreset? {
    val json = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
    val rawId = json.optString("id").ifBlank { json.optString("标识") }.ifBlank { contributionId }
    val id = rawId.trim().lowercase(Locale.US)
    if (id.isBlank()) return null
    val accent = parseThemeColor(json.optString("accent").ifBlank { json.optString("主色") }) ?: return null
    val accentMuted = parseThemeColor(json.optString("accentMuted").ifBlank { json.optString("次色") }) ?: accent
    val accentStrong = parseThemeColor(json.optString("accentStrong").ifBlank { json.optString("深色") }) ?: accent
    val label = json.optString("title").ifBlank { json.optString("名称") }.ifBlank { fallbackTitle }
    return preset(id = id, label = label, accent = accent, accentMuted = accentMuted, accentStrong = accentStrong)
}

/** 支持 #RRGGBB / #AARRGGBB / RRGGBB / AARRGGBB */
internal fun parseThemeColor(raw: String?): Color? {
    val text = raw?.trim().orEmpty()
    if (text.isBlank()) return null
    val hex = text.removePrefix("#")
    val value = hex.toLongOrNull(16) ?: return null
    return when (hex.length) {
        6 -> Color(0xFF000000L or value)
        8 -> Color(value)
        else -> null
    }
}

fun appThemePresetOrDefault(rawId: String?): AppThemePreset {
    val normalized = normalizeThemePresetId(rawId)
    val all = allThemePresets()
    return all.firstOrNull { it.id == normalized }
        ?: all.first { it.id == DEFAULT_THEME_PRESET_ID }
}

fun normalizeThemePresetId(rawId: String?): String {
    val normalized = rawId
        ?.trim()
        ?.lowercase(Locale.US)
        .orEmpty()
    if (normalized == DEFAULT_THEME_PRESET_ID) return normalized
    // 插件贡献的主题同样算合法 id（这样用户自己加的主题能被真正选中并持久化）
    if (externalThemePresets().any { it.id == normalized }) return normalized
    return DEFAULT_THEME_PRESET_ID
}

fun isSystemThemePreset(rawId: String?): Boolean {
    return normalizeThemePresetId(rawId) == SYSTEM_THEME_PRESET_ID
}

fun shouldUseDarkTheme(rawId: String?, systemDark: Boolean): Boolean {
    return when (normalizeThemePresetId(rawId)) {
        DARK_THEME_PRESET_ID -> true
        SYSTEM_THEME_PRESET_ID -> systemDark
        else -> false
    }
}

fun effectiveThemePresetId(rawId: String?, systemDark: Boolean): String {
    return when (normalizeThemePresetId(rawId)) {
        SYSTEM_THEME_PRESET_ID -> if (systemDark) DARK_THEME_PRESET_ID else DEFAULT_THEME_PRESET_ID
        DARK_THEME_PRESET_ID -> DARK_THEME_PRESET_ID
        else -> DEFAULT_THEME_PRESET_ID
    }
}
