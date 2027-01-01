package com.beenm.bnm.plugins.tools

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 命令库可视化编辑的纯逻辑测试（增删改 + 保留其它字段 + 中英键兼容） */
class BnmCommandEditorTest {

    private fun library(): JSONObject = JSONObject(
        """
        {
          "命令": {
            "give": { "描述": "给东西", "patterns": { "give": { "描述": "给东西", "params": ["@s"] } } },
            "say":  { "描述": "说话" }
          },
          "枚举": { "模式": { "values": ["a"] } },
          "配置": { "说明": "别人的配置，不能动" }
        }
        """.trimIndent()
    )

    @Test
    fun list_readsNamesAndDescriptions_sorted() {
        val list = BnmCommandEditor.list(library())
        assertEquals(listOf("give", "say"), list.map { it.name })
        assertEquals("给东西", list.first { it.name == "give" }.description)
        assertEquals(2, BnmCommandEditor.count(library()))
    }

    @Test
    fun add_createsCommandWithPattern_andKeepsOtherSections() {
        val (root, msg) = BnmCommandEditor.add(library(), "mycmd", "我的命令", listOf("@s"))
        assertTrue(msg, BnmCommandEditor.has(root, "mycmd"))
        val entry = root.getJSONObject("命令").getJSONObject("mycmd")
        assertEquals("我的命令", entry.getString("描述"))
        assertTrue(entry.getJSONObject("patterns").has("mycmd"))
        assertEquals(1, entry.getJSONObject("patterns").getJSONObject("mycmd").getJSONArray("params").length())
        // 其它字段必须原样保留
        assertTrue(root.has("枚举"))
        assertEquals("别人的配置，不能动", root.getJSONObject("配置").getString("说明"))
        assertEquals(3, BnmCommandEditor.count(root))
    }

    @Test
    fun add_rejectsBadOrDuplicateNames() {
        assertEquals(2, BnmCommandEditor.count(BnmCommandEditor.add(library(), "  ", "x").first))
        assertEquals(2, BnmCommandEditor.count(BnmCommandEditor.add(library(), "two words", "x").first))
        // 重名不覆盖
        val (root, _) = BnmCommandEditor.add(library(), "give", "另一个")
        assertEquals("给东西", root.getJSONObject("命令").getJSONObject("give").getString("描述"))
    }

    @Test
    fun remove_and_setDescription_work() {
        val (removed, _) = BnmCommandEditor.remove(library(), "say")
        assertFalse(BnmCommandEditor.has(removed, "say"))
        assertEquals(1, BnmCommandEditor.count(removed))

        val (renamed, _) = BnmCommandEditor.setDescription(library(), "say", "换个说法")
        assertEquals("换个说法", renamed.getJSONObject("命令").getJSONObject("say").getString("描述"))
    }

    @Test
    fun search_matchesNameOrDescription_andHandlesEmptyKeyword() {
        val root = library()
        assertEquals(2, BnmCommandEditor.search(root, "").size)
        assertEquals(listOf("give"), BnmCommandEditor.search(root, "giv").map { it.name })
        assertEquals("按名字大小写不敏感", listOf("say"), BnmCommandEditor.search(root, "SAY").map { it.name })
        assertEquals("中文描述也要能搜到", listOf("give"), BnmCommandEditor.search(root, "给东").map { it.name })
        assertTrue(BnmCommandEditor.search(root, "不存在的命令").isEmpty())
    }

    @Test
    fun flatStructure_isSupported_likeTheBundledLibrary() {
        // 官方随包库是扁平结构：根就是命令表，模式键叫「模式」，参数是对象数组
        val flat = JSONObject(
            """
            {
              "ability": {
                "描述": "设置能力",
                "description": "设置能力",
                "模式": { "ability_01": { "描述": "设置能力", "描述2": "", "参数": [ { "类型": "selector", "名称": "player" } ] } }
              },
              "agent": { "描述": "控制 Agent" }
            }
            """.trimIndent()
        )
        assertEquals(listOf("ability", "agent"), BnmCommandEditor.list(flat).map { it.name })
        assertEquals("设置能力", BnmCommandEditor.list(flat).first().description)

        val (added, msg) = BnmCommandEditor.add(flat, "mycmd", "我的命令", listOf("@s"))
        assertTrue(msg, BnmCommandEditor.has(added, "mycmd"))
        val entry = added.getJSONObject("mycmd")
        assertEquals("我的命令", entry.getString("描述"))
        assertTrue("扁平结构应写「模式」", entry.has("模式"))
        val param = entry.getJSONObject("模式").getJSONObject("mycmd_01").getJSONArray("参数").getJSONObject(0)
        assertEquals("@s", param.getString("名称"))
        assertEquals(3, BnmCommandEditor.count(added))

        val (removed, _) = BnmCommandEditor.remove(added, "mycmd")
        assertEquals(2, BnmCommandEditor.count(removed))
    }

    @Test
    fun englishKeys_areAccepted() {
        val root = JSONObject("{\"commands\":{\"hello\":{\"description\":\"hi\"}}}")
        assertEquals(1, BnmCommandEditor.count(root))
        assertEquals("hi", BnmCommandEditor.list(root).first().description)
        val (added, _) = BnmCommandEditor.add(root, "bye", "再见")
        assertTrue(added.getJSONObject("commands").has("bye"))
        assertFalse("不应混出中文键", added.has("命令"))
    }
}
