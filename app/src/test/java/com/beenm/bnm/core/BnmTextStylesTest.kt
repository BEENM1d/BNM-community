package com.beenm.bnm.core

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 文字样式覆盖：插件贡献 / 用户文件 → 命中就给界面文字换颜色、加粗。 */
class BnmTextStylesTest {

    @After
    fun tearDown() {
        BnmTextStyles.revoke("test.plugin")
        BnmTextStyles.revoke("test.plugin2")
    }

    @Test
    fun `color parsing accepts rgb and argb and rejects junk`() {
        assertEquals(0xFFE53935.toInt(), BnmTextStyles.parseColor("#E53935"))
        assertEquals(0xFFE53935.toInt(), BnmTextStyles.parseColor("E53935"))
        assertEquals(0x80E53935.toInt(), BnmTextStyles.parseColor("#80E53935"))
        assertNull(BnmTextStyles.parseColor(null))
        assertNull(BnmTextStyles.parseColor(""))
        assertNull(BnmTextStyles.parseColor("#12345"))
        assertNull(BnmTextStyles.parseColor("红色"))
        assertNull(BnmTextStyles.parseColor("#GGGGGG"))
    }

    @Test
    fun `rules accept a bare color string`() {
        val rules = BnmTextStyles.parseRules(JSONObject("""{ "插件更新": "#E53935" }"""))
        assertEquals(1, rules.size)
        assertEquals("#E53935", rules["插件更新"]?.color)
        assertNull(rules["插件更新"]?.bold)
    }

    @Test
    fun `rules accept the object form with bilingual keys`() {
        val rules = BnmTextStyles.parseRules(
            JSONObject(
                """{ "插件更新": { "颜色": "#E53935", "加粗": true, "字号": 1.2 },
                     "在线插件": { "color": "#2563EB" },
                     "插件列表": { "bold": "true" } }"""
            )
        )
        assertEquals(3, rules.size)
        assertEquals("#E53935", rules["插件更新"]?.color)
        assertEquals(true, rules["插件更新"]?.bold)
        assertEquals(1.2f, rules["插件更新"]?.fontScale)
        assertEquals("#2563EB", rules["在线插件"]?.color)
        assertEquals(true, rules["插件列表"]?.bold)
    }

    @Test
    fun `wrapper key and junk entries are tolerated`() {
        val rules = BnmTextStyles.parseRules(
            JSONObject("""{ "文字样式": { "插件更新": "#E53935", "空的": {}, "没用的": 123, "  ": "#000000" } }""")
        )
        assertEquals(1, rules.size)
        assertTrue(rules.containsKey("插件更新"))
    }

    @Test
    fun `plugin contribution is visible and can be revoked`() {
        BnmTextStyles.provide(
            "test.plugin",
            mapOf("插件更新" to BnmTextStyle(color = "#E53935", bold = true))
        )
        assertNotNull(BnmTextStyles.styleFor(null, "插件更新"))
        assertEquals(0xFFE53935.toInt(), BnmTextStyles.colorArgb(null, "插件更新"))
        assertEquals(true, BnmTextStyles.boldOf(null, "插件更新"))

        // 没命中的原话保持原样
        assertNull(BnmTextStyles.styleFor(null, "别的字"))

        BnmTextStyles.revoke("test.plugin")
        assertNull(BnmTextStyles.styleFor(null, "插件更新"))
    }

    @Test
    fun `later plugin wins and revision changes on provide revoke`() {
        BnmTextStyles.provide("test.plugin", mapOf("插件更新" to BnmTextStyle(color = "#111111")))
        val afterFirst = BnmTextStyles.revision
        BnmTextStyles.provide("test.plugin2", mapOf("插件更新" to BnmTextStyle(color = "#222222")))
        assertTrue(BnmTextStyles.revision > afterFirst)
        assertEquals("#222222", BnmTextStyles.styleFor(null, "插件更新")?.color)

        BnmTextStyles.revoke("test.plugin2")
        assertEquals("#111111", BnmTextStyles.styleFor(null, "插件更新")?.color)
    }

    @Test
    fun `text is matched after trimming`() {
        BnmTextStyles.provide("test.plugin", mapOf("插件更新" to BnmTextStyle(color = "#E53935")))
        assertNotNull(BnmTextStyles.styleFor(null, "  插件更新  "))
    }
}
