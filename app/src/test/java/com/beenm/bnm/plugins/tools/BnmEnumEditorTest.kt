package com.beenm.bnm.plugins.tools

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 枚举库可视化编辑的纯逻辑测试（真实结构：枚举名 -> {值: 中文标签}） */
class BnmEnumEditorTest {

    private fun library(): JSONObject = JSONObject(
        """
        {
          "gamemode": { "survival": "生存", "creative": "创造" },
          "weather": { "clear": "晴天" }
        }
        """.trimIndent()
    )

    @Test
    fun list_readsEnumsAndValues_sorted() {
        val list = BnmEnumEditor.list(library())
        assertEquals(listOf("gamemode", "weather"), list.map { it.name })
        assertEquals(2, list.first().valueCount)
        assertEquals("生存", list.first().values.first { it.first == "survival" }.second)
        assertEquals(2, BnmEnumEditor.count(library()))
    }

    @Test
    fun addAndRemoveEnum_work() {
        val (added, msg1) = BnmEnumEditor.addEnum(library(), "mymode", "a", "甲")
        assertTrue(msg1, BnmEnumEditor.has(added, "mymode"))
        assertEquals(1, BnmEnumEditor.list(added).first { it.name == "mymode" }.valueCount)
        assertEquals(3, BnmEnumEditor.count(added))

        // 重名被拒，数量不变
        assertEquals(3, BnmEnumEditor.count(BnmEnumEditor.addEnum(added, "mymode").first))
        assertEquals(3, BnmEnumEditor.count(BnmEnumEditor.addEnum(added, "bad name").first))

        val (removed, _) = BnmEnumEditor.removeEnum(added, "mymode")
        assertEquals(2, BnmEnumEditor.count(removed))
    }

    @Test
    fun addAndRemoveValue_workAndRejectDuplicates() {
        val (added, msg) = BnmEnumEditor.addValue(library(), "gamemode", "hardcore", "极限")
        assertTrue(msg, added.getJSONObject("gamemode").has("hardcore"))
        assertEquals("极限", added.getJSONObject("gamemode").getString("hardcore"))

        val (dup, dupMsg) = BnmEnumEditor.addValue(added, "gamemode", "hardcore", "别的")
        assertEquals("极限", dup.getJSONObject("gamemode").getString("hardcore"))
        assertTrue(dupMsg.contains("已经有"))

        val (gone, _) = BnmEnumEditor.removeValue(added, "gamemode", "hardcore")
        assertFalse(gone.getJSONObject("gamemode").has("hardcore"))
    }

    @Test
    fun search_matchesEnumNameOrValueOrLabel() {
        val root = library()
        assertEquals(2, BnmEnumEditor.search(root, "").size)
        assertEquals(listOf("gamemode"), BnmEnumEditor.search(root, "game").map { it.name })
        assertEquals(listOf("weather"), BnmEnumEditor.search(root, "clear").map { it.name })
        assertEquals(listOf("weather"), BnmEnumEditor.search(root, "晴天").map { it.name })
        assertTrue(BnmEnumEditor.search(root, "不存在").isEmpty())
    }
}
