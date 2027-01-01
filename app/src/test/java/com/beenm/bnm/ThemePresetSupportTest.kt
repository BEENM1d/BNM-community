package com.beenm.bnm

import com.beenm.bnm.ui.theme.DEFAULT_THEME_PRESET_ID
import com.beenm.bnm.ui.theme.DARK_THEME_PRESET_ID
import com.beenm.bnm.ui.theme.SYSTEM_THEME_PRESET_ID
import com.beenm.bnm.ui.theme.appThemePresetOrDefault
import com.beenm.bnm.ui.theme.appThemePresets
import com.beenm.bnm.ui.theme.effectiveThemePresetId
import com.beenm.bnm.ui.theme.normalizeThemePresetId
import com.beenm.bnm.ui.theme.shouldUseDarkTheme
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemePresetSupportTest {
    @Test
    fun normalizeThemePresetIdOnlyKeepsLightThemeId() {
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId(DEFAULT_THEME_PRESET_ID))
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId(DARK_THEME_PRESET_ID))
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId(SYSTEM_THEME_PRESET_ID))
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId("forest_green"))
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId("ocean_blue"))
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId("missing_theme"))
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId(null))
    }

    @Test
    fun themePresetListOnlyExposesLightTheme() {
        val preset = appThemePresetOrDefault("neutral_gray")
        assertEquals(1, appThemePresets.size)
        assertEquals(DEFAULT_THEME_PRESET_ID, preset.id)
        assertEquals(DEFAULT_THEME_PRESET_ID, appThemePresetOrDefault(DARK_THEME_PRESET_ID).id)
        assertEquals(DEFAULT_THEME_PRESET_ID, appThemePresetOrDefault(SYSTEM_THEME_PRESET_ID).id)
    }

    @Test
    fun hiddenDarkAndSystemThemesResolveToLight() {
        assertEquals(DEFAULT_THEME_PRESET_ID, effectiveThemePresetId(SYSTEM_THEME_PRESET_ID, systemDark = false))
        assertEquals(DEFAULT_THEME_PRESET_ID, effectiveThemePresetId(SYSTEM_THEME_PRESET_ID, systemDark = true))
        assertEquals(false, shouldUseDarkTheme(SYSTEM_THEME_PRESET_ID, systemDark = false))
        assertEquals(false, shouldUseDarkTheme(SYSTEM_THEME_PRESET_ID, systemDark = true))
        assertEquals(false, shouldUseDarkTheme(DARK_THEME_PRESET_ID, systemDark = false))
    }
}
