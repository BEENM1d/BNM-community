package com.beenm.bnm.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.beenm.bnm.ui.customization.LocalBnmUiCustomization
import com.beenm.bnm.ui.customization.UiCustomizationProfile
import kotlin.math.min

private val AppShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
)

private const val BASE_APP_UI_SCALE = 1f

@Composable
fun BNMTheme(
    darkTheme: Boolean = false,
    themePresetId: String = DEFAULT_THEME_PRESET_ID,
    uiCustomizationProfile: UiCustomizationProfile = UiCustomizationProfile.defaultProfile(),
    content: @Composable () -> Unit
) {
    val colorScheme = bnmColorScheme(darkTheme, themePresetId, uiCustomizationProfile)
    val view = LocalView.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val stableUiScale = stableAppUiScale(
        widthDp = configuration.screenWidthDp,
        heightDp = configuration.screenHeightDp
    )
    val stableDensity = Density(
        density = density.density,
        fontScale = 1f
    )

    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            view.isForceDarkAllowed = false
            window.decorView.isForceDarkAllowed = false
        }
        window.statusBarColor = Color.Transparent.toArgb()
        window.navigationBarColor = Color.Transparent.toArgb()
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !darkTheme
        controller.isAppearanceLightNavigationBars = !darkTheme
    }

    CompositionLocalProvider(
        LocalDensity provides stableDensity,
        LocalBnmUiCustomization provides uiCustomizationProfile
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = appTypography(stableUiScale),
            shapes = AppShapes,
            content = content
        )
    }
}

/** 当前会真正交给 MaterialTheme 的颜色表；Inspect 等只读投影复用它，避免两套主题算法。 */
internal fun bnmColorScheme(
    darkTheme: Boolean,
    themePresetId: String,
    uiCustomizationProfile: UiCustomizationProfile
): androidx.compose.material3.ColorScheme {
    val preset = appThemePresetOrDefault(themePresetId)
    val baseColorScheme = if (darkTheme) preset.darkColorScheme else preset.lightColorScheme
    return if (uiCustomizationProfile.enabled && !uiCustomizationProfile.safeMode) {
        buildUiCustomizationColorScheme(baseColorScheme, uiCustomizationProfile)
    } else {
        baseColorScheme
    }
}

private fun buildUiCustomizationColorScheme(
    base: androidx.compose.material3.ColorScheme,
    profile: UiCustomizationProfile
): androidx.compose.material3.ColorScheme {
    val tokens = profile.themeTokens
    return base.copy(
        primary = tokens.accent.toColorOr(base.primary),
        onPrimary = tokens.accentText.toColorOr(base.onPrimary),
        background = tokens.background.toColorOr(base.background),
        onBackground = tokens.textPrimary.toColorOr(base.onBackground),
        surface = tokens.surface.toColorOr(base.surface),
        onSurface = tokens.textPrimary.toColorOr(base.onSurface),
        surfaceVariant = tokens.surfaceAlt.toColorOr(base.surfaceVariant),
        onSurfaceVariant = tokens.textSecondary.toColorOr(base.onSurfaceVariant),
        outline = tokens.outline.toColorOr(base.outline),
        outlineVariant = tokens.outlineStrong.toColorOr(base.outlineVariant),
        primaryContainer = tokens.surfaceAlt.toColorOr(base.primaryContainer),
        onPrimaryContainer = tokens.textPrimary.toColorOr(base.onPrimaryContainer),
        secondaryContainer = tokens.surfaceMuted.toColorOr(base.secondaryContainer),
        onSecondaryContainer = tokens.textPrimary.toColorOr(base.onSecondaryContainer),
        error = tokens.error.toColorOr(base.error),
        onError = tokens.accentText.toColorOr(base.onError),
        errorContainer = tokens.error.toColorOr(base.errorContainer).copy(alpha = 0.16f),
        onErrorContainer = tokens.error.toColorOr(base.onErrorContainer)
    )
}

private fun String.toColorOr(fallback: Color): Color {
    val raw = trim().removePrefix("#")
    return runCatching {
        val value = raw.toLong(16)
        when (raw.length) {
            6 -> Color(
                red = ((value shr 16) and 0xFF) / 255f,
                green = ((value shr 8) and 0xFF) / 255f,
                blue = (value and 0xFF) / 255f,
                alpha = 1f
            )
            8 -> Color(
                alpha = ((value shr 24) and 0xFF) / 255f,
                red = ((value shr 16) and 0xFF) / 255f,
                green = ((value shr 8) and 0xFF) / 255f,
                blue = (value and 0xFF) / 255f
            )
            else -> fallback
        }
    }.getOrDefault(fallback)
}

private fun stableAppUiScale(widthDp: Int, heightDp: Int): Float {
    return BASE_APP_UI_SCALE
}
