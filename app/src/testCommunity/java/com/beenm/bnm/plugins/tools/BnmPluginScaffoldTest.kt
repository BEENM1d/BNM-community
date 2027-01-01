package com.beenm.bnm.plugins.tools

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BnmPluginScaffoldTest {
    private fun json(name: String, template: BnmPluginScaffold.Template): JSONObject =
        JSONObject(BnmPluginScaffold.pluginJson("user.p1", name, template))

    @Test
    fun basicTemplateBuildsPageAndScript() {
        val root = json("基础插件", BnmPluginScaffold.Template.BASIC)
        assertTrue(root.has("脚本"))
        assertTrue(BnmPluginScaffold.scriptJs("user.p1", "基础插件").contains("definePage"))
    }

    @Test
    fun commandTemplateHasNoBctAction() {
        val root = json("命令链", BnmPluginScaffold.Template.COMMAND)
        val blocks = root.getJSONArray("页面").getJSONObject(0).getJSONArray("块").toString()
        assertTrue(blocks.contains("执行命令"))
        assertFalse("社区版不应生成 BCT 动作", blocks.contains("执行BCT"))
    }

    @Test
    fun settingsTemplateBuildsPage() {
        val root = json("设置面板", BnmPluginScaffold.Template.SETTINGS)
        val blocks = root.getJSONArray("页面").getJSONObject(0).getJSONArray("块").toString()
        assertTrue(blocks.contains("开关"))
        assertTrue(blocks.contains("输入"))
    }

    @Test
    fun commandLibraryAndReadmeAreValid() {
        assertNull(BnmFileBrowser.validate("commands.json", BnmPluginScaffold.commandLibraryJson("X")))
        assertNotNull(BnmPluginScaffold.readmeText("X", BnmPluginScaffold.Template.COMMAND))
    }
}
