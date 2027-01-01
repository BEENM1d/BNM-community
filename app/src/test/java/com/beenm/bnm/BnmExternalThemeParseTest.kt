package com.beenm.bnm

import com.beenm.bnm.ui.theme.DEFAULT_THEME_PRESET_ID
import com.beenm.bnm.ui.theme.appThemePresets
import com.beenm.bnm.ui.theme.normalizeThemePresetId
import com.beenm.bnm.ui.theme.parseExternalTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 外部主题（插件贡献的 themes 目录里的 JSON）解析测试。
 * 用户往 BNM/插件/<id>/themes 目录放一份 JSON 就应该能选到自己的主题。
 */
class BnmExternalThemeParseTest {

    @Test
    fun `parses english keys and derives schemes`() {
        val preset = parseExternalTheme(
            contributionId = "user.custom.theme.theme.ocean",
            fallbackTitle = "海洋",
            jsonText = """{ "id": "user.ocean", "title": "海洋蓝", "accent": "#2E7BE0", "accentMuted": "#8FB6E8", "accentStrong": "#12427F" }"""
        )

        assertNotNull(preset)
        assertEquals("user.ocean", preset!!.id)
        assertEquals("海洋蓝", preset.label)
        assertEquals(3, preset.previewColors.size)
    }

    @Test
    fun `parses chinese keys and falls back on missing muted-strong`() {
        val preset = parseExternalTheme(
            contributionId = "user.theme.a",
            fallbackTitle = "备用名",
            jsonText = """{ "标识": "user.dark.ocean", "名称": "深海", "主色": "2E7BE0" }"""
        )

        assertNotNull(preset)
        assertEquals("user.dark.ocean", preset!!.id)
        assertEquals("深海", preset.label)
    }

    @Test
    fun `missing accent returns null instead of crashing`() {
        assertNull(parseExternalTheme("a", "标题", """{ "id": "user.broken" }"""))
        assertNull(parseExternalTheme("a", "标题", "不是 json"))
    }

    @Test
    fun `contribution id is used when json has no id`() {
        val preset = parseExternalTheme("user.theme.fallback", "回退标题", """{ "accent": "#112233" }""")
        assertEquals("user.theme.fallback", preset!!.id)
        assertEquals("回退标题", preset.label)
    }

    @Test
    fun `builtin list stays untouched and unknown ids still fall back`() {
        // 单测环境没有插件内核 -> 外部主题为空，行为与改造前一致
        assertEquals(1, appThemePresets.size)
        assertEquals(DEFAULT_THEME_PRESET_ID, normalizeThemePresetId("user.ocean"))
    }
}
