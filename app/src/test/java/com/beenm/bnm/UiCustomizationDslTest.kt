package com.beenm.bnm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.beenm.bnm.ui.customization.UiComponentStyle
import com.beenm.bnm.ui.customization.UiCustomizationJson
import com.beenm.bnm.ui.customization.UiCustomizationProfile
import com.beenm.bnm.ui.customization.UiCustomizationValidator
import com.beenm.bnm.ui.customization.asNormalizedUiColorOrNull

class UiCustomizationDslTest {
    @Test
    fun dslAcceptsValidProfile() {
        val profile = UiCustomizationProfile.createUserProfile("源码模式").copy(
            componentStyles = mapOf(
                "overlay.panel" to UiComponentStyle(
                    fillColor = "#FFFFFF",
                    textColor = "#20242A",
                    radiusDp = 12f
                )
            )
        )
        val decoded = UiCustomizationJson.decodeProfile(UiCustomizationJson.encodeProfile(profile))
        val result = UiCustomizationValidator.validate(decoded!!)
        assertTrue(result.errors.joinToString(), result.valid)
    }

    @Test
    fun dslRejectsWrongSchemaVersion() {
        val raw = UiCustomizationJson.encodeProfile(UiCustomizationProfile.createUserProfile("版本错误"))
            .replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        val decoded = UiCustomizationJson.decodeProfile(raw)
        val result = UiCustomizationValidator.validate(decoded!!)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("schemaVersion") || it.contains("version") })
    }

    @Test
    fun dslKeepsUnknownComponentAsWarningNotFatal() {
        val profile = UiCustomizationProfile.createUserProfile("未知组件").copy(
            componentStyles = mapOf("plugin.future.card" to UiComponentStyle(fillColor = "#111111"))
        )
        val result = UiCustomizationValidator.validate(profile)
        assertTrue(result.valid)
        assertTrue(result.warnings.any { it.contains("未知组件 ID") })
    }

    @Test
    fun colorNormalizationAcceptsSixAndEightDigitHex() {
        assertEquals("#AABBCC", "#aabbcc".asNormalizedUiColorOrNull())
        assertEquals("#80AABBCC", "#80aabbcc".asNormalizedUiColorOrNull())
        assertEquals(null, "red".asNormalizedUiColorOrNull())
    }
}
