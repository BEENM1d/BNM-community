package com.beenm.bnm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.beenm.bnm.ui.customization.UiAssetRef
import com.beenm.bnm.ui.customization.UiComponentStyle
import com.beenm.bnm.ui.customization.UiCustomizationCatalog
import com.beenm.bnm.ui.customization.UiCustomizationJson
import com.beenm.bnm.ui.customization.UiCustomizationProfile
import com.beenm.bnm.ui.customization.UiCustomizationValidator
import com.beenm.bnm.ui.customization.UiScreenOverride
import com.beenm.bnm.ui.customization.UiThemeTokens

class UiCustomizationProfileTest {
    @Test
    fun defaultProfileIsSafeDisabledFallback() {
        val profile = UiCustomizationProfile.defaultProfile()
        assertEquals(UiCustomizationProfile.DEFAULT_PROFILE_ID, profile.id)
        assertFalse(profile.enabled)
        assertFalse(profile.safeMode)
        assertEquals("默认 UI", profile.name)
    }

    @Test
    fun createdUserProfileContainsEditableComponentStyles() {
        val profile = UiCustomizationProfile.createUserProfile("我的 UI")
        assertTrue(profile.id.startsWith("ui_"))
        assertTrue(profile.enabled)
        assertTrue(profile.componentStyles.containsKey("overlay.panel"))
        assertTrue(profile.componentStyles.containsKey("app.card"))
    }

    @Test
    fun encodeDecodeProfileKeepsCoreFields() {
        val profile = UiCustomizationProfile.createUserProfile("导出测试").copy(
            themeTokens = UiThemeTokens(accent = "#112233", background = "#FDFDFD"),
            componentStyles = mapOf(
                "overlay.panel" to UiComponentStyle(
                    fillColor = "#010203",
                    radiusDp = 18f,
                    alphaPercent = 72,
                    backgroundAssetId = "asset_1"
                )
            ),
            assetLibrary = listOf(UiAssetRef("asset_1", "背景", "content://demo/bg.png"))
        )

        val decoded = UiCustomizationJson.decodeProfile(UiCustomizationJson.encodeProfile(profile))
        assertNotNull(decoded)
        decoded!!
        assertEquals(profile.id, decoded.id)
        assertEquals("导出测试", decoded.name)
        assertEquals("#112233", decoded.themeTokens.accent)
        assertEquals("#FDFDFD", decoded.themeTokens.background)
        assertEquals("#010203", decoded.componentStyles["overlay.panel"]?.fillColor)
        assertEquals(18f, decoded.componentStyles["overlay.panel"]?.radiusDp)
        assertEquals(72, decoded.componentStyles["overlay.panel"]?.alphaPercent)
        assertEquals("asset_1", decoded.assetLibrary.first().assetId)
    }

    @Test
    fun invalidJsonReturnsNull() {
        assertNull(UiCustomizationJson.decodeProfile("{ bad json"))
    }

    @Test
    fun validatorRejectsInvalidColorAndCriticalHiddenComponent() {
        val profile = UiCustomizationProfile.createUserProfile().copy(
            themeTokens = UiThemeTokens(accent = "blue"),
            screenOverrides = mapOf(
                UiCustomizationCatalog.SCREEN_OVERLAY to UiScreenOverride(
                    hiddenComponents = setOf("overlay.collapse")
                )
            )
        )
        val result = UiCustomizationValidator.validate(profile)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("accent") })
        assertTrue(result.errors.any { it.contains("overlay.collapse") })
    }

    @Test
    fun sanitizerClampsNumbersAndRestoresCriticalComponents() {
        val profile = UiCustomizationProfile.createUserProfile().copy(
            themeTokens = UiThemeTokens(fontScale = 9f, codeFontScale = 9f),
            componentStyles = mapOf(
                "app.card" to UiComponentStyle(
                    radiusDp = 999f,
                    alphaPercent = 1,
                    strokeWidthDp = 99f,
                    gradientAngle = 999
                )
            ),
            screenOverrides = mapOf(
                UiCustomizationCatalog.SCREEN_SETTINGS to UiScreenOverride(
                    hiddenComponents = setOf("app.settings.restoreDefault", "app.card")
                )
            )
        )
        val sanitized = UiCustomizationValidator.sanitize(profile)
        assertEquals(1.30f, sanitized.themeTokens.fontScale)
        assertEquals(1.40f, sanitized.themeTokens.codeFontScale)
        assertEquals(48f, sanitized.componentStyles["app.card"]?.radiusDp)
        assertEquals(20, sanitized.componentStyles["app.card"]?.alphaPercent)
        assertEquals(6f, sanitized.componentStyles["app.card"]?.strokeWidthDp)
        assertFalse(
            sanitized.screenOverrides[UiCustomizationCatalog.SCREEN_SETTINGS]
                ?.hiddenComponents
                .orEmpty()
                .contains("app.settings.restoreDefault")
        )
        assertTrue(
            sanitized.screenOverrides[UiCustomizationCatalog.SCREEN_SETTINGS]
                ?.hiddenComponents
                .orEmpty()
                .contains("app.card")
        )
    }
}
