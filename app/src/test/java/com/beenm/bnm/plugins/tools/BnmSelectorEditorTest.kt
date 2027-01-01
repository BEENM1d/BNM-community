package com.beenm.bnm.plugins.tools

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 选择器可视化编辑的纯逻辑测试（真实结构：选择器名 -> {名称, 支持反向, 建议...}） */
class BnmSelectorEditorTest {

    private fun library(): JSONObject = JSONObject(
        """
        {
          "x":    { "名称": "X 坐标" },
          "type": { "名称": "实体类型", "建议": "entity", "支持反向": true },
          "hasitem": { "名称": "携带物品过滤", "字段建议": { "item": "item" } }
        }
        """.trimIndent()
    )

    @Test
    fun list_readsLabelsAndExtras() {
        val list = BnmSelectorEditor.list(library())
        assertEquals(listOf("hasitem", "type", "x"), list.map { it.name })
        assertEquals("实体类型", list.first { it.name == "type" }.label)
        assertTrue("应提示支持反向与建议", list.first { it.name == "type" }.extras.contains("支持反向"))
        assertTrue(list.first { it.name == "hasitem" }.extras.contains("字段建议"))
        assertEquals(3, BnmSelectorEditor.count(library()))
    }

    @Test
    fun add_remove_and_setLabel_keepOtherFields() {
        val (added, msg) = BnmSelectorEditor.add(library(), "mydist", "我的距离")
        assertTrue(msg, BnmSelectorEditor.has(added, "mydist"))
        assertEquals("我的距离", added.getJSONObject("mydist").getString("名称"))
        assertEquals(4, BnmSelectorEditor.count(added))

        val (renamed, _) = BnmSelectorEditor.setLabel(added, "type", "实体类型（改）")
        assertEquals("实体类型（改）", renamed.getJSONObject("type").getString("名称"))
        assertEquals("entity", renamed.getJSONObject("type").getString("建议"))
        assertTrue(renamed.getJSONObject("type").getBoolean("支持反向"))

        val (removed, _) = BnmSelectorEditor.remove(renamed, "mydist")
        assertFalse(BnmSelectorEditor.has(removed, "mydist"))
        assertEquals(3, BnmSelectorEditor.count(removed))
    }

    @Test
    fun search_matchesNameOrLabel() {
        val root = library()
        assertEquals(3, BnmSelectorEditor.search(root, "").size)
        assertEquals(listOf("type"), BnmSelectorEditor.search(root, "实体").map { it.name })
        assertEquals(listOf("x"), BnmSelectorEditor.search(root, "X 坐").map { it.name })
        assertTrue(BnmSelectorEditor.search(root, "找不到").isEmpty())
    }
}
