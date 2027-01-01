package com.beenm.bnm.core.kernel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 组合包分层 + patch 体检：越靠后的层优先级越高，
 * patch 可以按 id 替换整行配置 / 停用 / 改顺序 / 删行 / 插行。
 */
class BnmLayersTest {

    private fun layer(name: String, json: String): BnmLayer =
        BnmLayers.parseLayer(json, name)

    @Test
    fun `后层按 id 覆盖前层的字段`() {
        val base = layer(
            "内置",
            """{"插件":[{"id":"a","name":"内置名","启用":true,"顺序":10,"entry":"com.A"}]}"""
        )
        val user = layer("用户", """{"插件":[{"id":"a","name":"用户名","启用":false}]}""")

        val rows = BnmLayers.apply(listOf(base, user))
        assertEquals(1, rows.size)
        assertEquals("用户名", rows[0].name)
        assertFalse(rows[0].enabled)
        assertEquals(10, rows[0].order)
        assertEquals("com.A", rows[0].entry)
    }

    @Test
    fun `配置按键合并，同键以高层为准`() {
        val base = layer(
            "内置",
            """{"插件":[{"id":"a","配置":{"x":1,"y":2}}]}"""
        )
        val user = layer("用户", """{"插件":[{"id":"a","配置":{"y":9,"z":3}}]}""")

        val config = BnmLayers.apply(listOf(base, user))[0].config
        assertEquals(1, config.getInt("x"))
        assertEquals(9, config.getInt("y"))
        assertEquals(3, config.getInt("z"))
    }

    @Test
    fun `patch 按 id 替换整行配置`() {
        val base = layer("内置", """{"插件":[{"id":"a","配置":{"x":1,"y":2}}]}""")
        val patch = layer("补丁", """{"补丁":[{"id":"a","配置":{"only":true}}]}""")

        val config = BnmLayers.apply(listOf(base, patch))[0].config
        assertEquals(1, config.length())
        assertTrue(config.getBoolean("only"))
    }

    @Test
    fun `patch 可以停用与改顺序`() {
        val base = layer("内置", """{"插件":[{"id":"a","顺序":10}]}""")
        val patch = layer("补丁", """{"补丁":[{"id":"a","启用":false,"顺序":99}]}""")

        val row = BnmLayers.apply(listOf(base, patch))[0]
        assertFalse(row.enabled)
        assertEquals(99, row.order)
    }

    @Test
    fun `patch 可以删行与插行`() {
        val base = layer("内置", """{"插件":[{"id":"a"},{"id":"b"}]}""")
        val patch = layer(
            "补丁",
            """{"补丁":[{"id":"a","删除":true},{"id":"c","插入":{"id":"c","顺序":5}}]}"""
        )

        val rows = BnmLayers.apply(listOf(base, patch))
        assertEquals(listOf("c", "b"), rows.map { it.id })
    }

    @Test
    fun `patch 指向不存在的 id 时安静跳过`() {
        val base = layer("内置", """{"插件":[{"id":"a"}]}""")
        val patch = layer("补丁", """{"补丁":[{"id":"不存在","启用":false}]}""")
        assertEquals(1, BnmLayers.apply(listOf(base, patch)).size)
    }

    @Test
    fun `排序按 order 升序，同 order 按 id`() {
        val base = layer(
            "内置",
            """{"插件":[{"id":"z","顺序":1},{"id":"a","顺序":1},{"id":"m","顺序":0}]}"""
        )
        assertEquals(listOf("m", "a", "z"), BnmLayers.apply(listOf(base)).map { it.id })
    }

    @Test
    fun `英文键与中文键都认`() {
        val en = layer("en", """{"plugins":[{"id":"a","name":"A","enabled":false,"order":7}]}""")
        val row = BnmLayers.apply(listOf(en))[0]
        assertEquals("A", row.name)
        assertFalse(row.enabled)
        assertEquals(7, row.order)
    }

    @Test
    fun `坏 JSON 退化成空层而不是崩溃`() {
        val broken = BnmLayers.parseLayer("{ 这不是 json", "坏层")
        assertTrue(broken.rows.isEmpty())
        assertTrue(broken.patches.isEmpty())
    }

    @Test
    fun `没有 id 的行被跳过`() {
        val base = layer("内置", """{"插件":[{"name":"没有 id"},{"id":"ok"}]}""")
        assertEquals(listOf("ok"), BnmLayers.apply(listOf(base)).map { it.id })
    }

    @Test
    fun `dump 输出最终插件树`() {
        val base = layer(
            "内置",
            """{"插件":[{"id":"a","name":"甲","顺序":3,"entry":"com.A","配置":{"k":1}}]}"""
        )
        val json = BnmLayers.dump(BnmLayers.apply(listOf(base)))
        val item = json.getJSONArray("插件").getJSONObject(0)
        assertEquals("a", item.getString("id"))
        assertEquals("甲", item.getString("name"))
        assertEquals(3, item.getInt("顺序"))
        assertEquals("com.A", item.getString("entry"))
        assertEquals(1, item.getJSONObject("配置").getInt("k"))
    }

    @Test
    fun `用户层不写顺序时保持内置顺序`() {
        val base = layer("内置", """{"插件":[{"id":"a","顺序":42}]}""")
        val user = layer("用户", """{"插件":[{"id":"a","启用":true}]}""")
        assertEquals(42, BnmLayers.apply(listOf(base, user))[0].order)
    }

    @Test
    fun `mergeJson 空对象互不破坏`() {
        val empty = BnmLayers.mergeJson(JSONObject(), JSONObject("""{"a":1}"""))
        assertEquals(1, empty.getInt("a"))
        val keep = BnmLayers.mergeJson(JSONObject("""{"a":1}"""), JSONObject())
        assertEquals(1, keep.getInt("a"))
    }
}
