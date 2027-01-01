package com.beenm.bnm.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BnmManifestParserTest {

    @Test
    fun `parses full plugin json with chinese contribution keys`() {
        val json = JSONObject(
            """
            {
              "id": "user.snowball",
              "name": "雪球菜单",
              "version": "2.1.0",
              "apiVersion": 1,
              "kind": "declarative",
              "描述": "自己写的菜单",
              "依赖": ["bnm.bct"],
              "需要": ["overlay"],
              "贡献": {
                "首页入口": { "标题": "雪球菜单", "分组": "玩法" },
                "命令库": ["commands/*.json"],
                "BCT预设": ["bct/snow.bct"],
                "主题": ["themes/night.json"],
                "AI提示词": ["prompts/menu.md"]
              },
              "设置": [
                { "键": "默认延迟", "类型": "int", "默认": "1", "说明": "刻" }
              ]
            }
            """.trimIndent()
        )

        val manifest = BnmManifestParser.parse(json, BnmPluginSource.EXTERNAL, BnmPluginKind.DECLARATIVE, null)

        assertEquals("user.snowball", manifest.id)
        assertEquals("雪球菜单", manifest.name)
        assertEquals("2.1.0", manifest.version)
        assertEquals(BnmPluginKind.DECLARATIVE, manifest.kind)
        assertEquals(listOf("bnm.bct"), manifest.dependsOn)
        assertEquals(listOf("overlay"), manifest.requires)
        assertEquals(1, manifest.settings.size)
        assertEquals("默认延迟", manifest.settings.first().title)
        assertEquals(BnmSettingType.INT, manifest.settings.first().type)
    }

    @Test
    fun `home tiles parse single object and array`() {
        val single = BnmManifestParser.contributes(
            JSONObject("""{ "贡献": { "首页入口": { "标题": "单人", "分组": "玩法", "说明": "副标题" } } }""")
        )
        val tiles = BnmManifestParser.homeTiles(single)
        assertEquals(1, tiles.size)
        assertEquals("单人", tiles.first().first)
        assertEquals("玩法", tiles.first().second)
        assertEquals("副标题", tiles.first().third)

        val array = BnmManifestParser.contributes(
            JSONObject("""{ "贡献": { "首页入口": [ { "标题": "A" }, { "标题": "B", "分组": "G" } ] } }""")
        )
        val list = BnmManifestParser.homeTiles(array)
        assertEquals(2, list.size)
        assertEquals("A", list[0].first)
        assertEquals("我的插件", list[0].second)
        assertEquals("G", list[1].second)
    }

    @Test
    fun `missing api version defaults to current kernel version`() {
        val manifest = BnmManifestParser.parse(
            JSONObject("""{ "id": "x.y" }"""), BnmPluginSource.EXTERNAL, BnmPluginKind.DECLARATIVE, null
        )
        assertEquals(BNM_PLUGIN_API_VERSION, manifest.apiVersion)
    }

    @Test
    fun `unknown requires and depends are preserved for the host to validate`() {
        val manifest = BnmManifestParser.parse(
            JSONObject("""{ "id": "x.y", "依赖": "bnm.bct", "需要": "network" }"""),
            BnmPluginSource.EXTERNAL, BnmPluginKind.DECLARATIVE, null
        )
        assertEquals(listOf("bnm.bct"), manifest.dependsOn)
        assertEquals(listOf("network"), manifest.requires)
        assertTrue(manifest.isExternal)
    }
}
