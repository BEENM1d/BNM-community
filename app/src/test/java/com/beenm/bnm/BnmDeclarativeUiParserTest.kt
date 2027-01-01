package com.beenm.bnm

import com.beenm.bnm.core.BnmAction
import com.beenm.bnm.core.BnmCondition
import com.beenm.bnm.core.BnmDeclarativeUiParser
import com.beenm.bnm.core.BnmUiBlock
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 声明式页面解析：不写代码的插件靠它生成界面与动作。
 */
class BnmDeclarativeUiParserTest {

    @Test
    fun `parses a page with chinese keys`() {
        val json = JSONObject(
            """
            {
              "id": "user.mypage",
              "标题": "我的工具",
              "页面标题": "自建页面",
              "分组": "我的插件",
              "顺序": 42,
              "首页入口": true,
              "设置分区": false,
              "块": [
                { "类型": "标题", "文本": "常用操作" },
                { "类型": "说明", "文本": "点下面按钮执行" },
                { "类型": "按钮", "文本": "打个招呼", "说明": "会弹提示", "角标": "试试",
                  "动作": [ { "类型": "提示", "文本": "你好 {pref:名字}" } ] },
                { "类型": "跳转", "文本": "去音符区", "路由": "music" }
              ]
            }
            """.trimIndent()
        )

        val page = BnmDeclarativeUiParser.parsePage(json)

        assertEquals("user.mypage", page.id)
        assertEquals("我的工具", page.title)
        assertEquals(42, page.order)
        assertTrue(page.homeTile)
        assertEquals(4, page.blocks.size)
        assertTrue(page.blocks[0] is BnmUiBlock.Heading)
        assertTrue(page.blocks[2] is BnmUiBlock.Button)
        val button = page.blocks[2] as BnmUiBlock.Button
        assertEquals("打个招呼", button.text)
        assertEquals(1, button.actions.size)
        assertEquals("你好 {pref:名字}", (button.actions[0] as BnmAction.Toast).text)
        assertEquals("music", (page.blocks[3] as BnmUiBlock.Nav).route)
    }

    @Test
    fun `parses all action types`() {
        val json = JSONObject(
            """
            {
              "id": "user.actions",
              "块": [
                { "类型": "按钮", "文本": "全都要", "动作": [
                  { "类型": "提示", "文本": "hi" },
                  { "类型": "跳转", "路由": "settings" },
                  { "类型": "设置", "键": "计数", "值": "1" },
                  { "类型": "复制", "文本": "abc" },
                  { "类型": "开链接", "链接": "https://example.com" },
                  { "类型": "执行命令", "命令": "say hi" },
                  { "类型": "执行BCT", "预设": "演示" },
                  { "类型": "发按键", "按键": "KEYCODE_ESCAPE" },
                  { "类型": "插件动作", "名称": "custom", "参数": "x" },
                  { "类型": "如果", "条件": { "键": "计数", "判断": "大于", "值": "0" },
                    "则": [ { "类型": "提示", "文本": "有值" } ],
                    "否则": [ { "类型": "提示", "文本": "没值" } ] }
                ] }
              ]
            }
            """.trimIndent()
        )

        val page = BnmDeclarativeUiParser.parsePage(json)
        val actions = (page.blocks[0] as BnmUiBlock.Button).actions

        assertEquals(10, actions.size)
        assertTrue(actions[0] is BnmAction.Toast)
        assertTrue(actions[1] is BnmAction.Navigate)
        assertTrue(actions[2] is BnmAction.SetPref)
        assertTrue(actions[3] is BnmAction.Copy)
        assertTrue(actions[4] is BnmAction.OpenUrl)
        assertTrue(actions[5] is BnmAction.RunCommand)
        assertTrue(actions[6] is BnmAction.RunBct)
        assertTrue(actions[7] is BnmAction.SendKey)
        assertTrue(actions[8] is BnmAction.Custom)
        val ifAction = actions[9] as BnmAction.If
        assertTrue(ifAction.condition is BnmCondition.PrefCompare)
        assertEquals(1, ifAction.thenActions.size)
        assertEquals(1, ifAction.elseActions.size)
    }

    @Test
    fun `parses input toggle choice and list blocks`() {
        val json = JSONObject(
            """
            {
              "id": "user.blocks",
              "块": [
                { "类型": "开关", "键": "开启", "标题": "总开关", "默认": true },
                { "类型": "输入", "键": "名字", "标题": "名字", "默认": "@s", "数值": false },
                { "类型": "单选", "键": "模式", "标题": "模式", "选项": [ "严格", { "值": "宽松", "文本": "宽松模式" } ] },
                { "类型": "列表", "标题": "快捷操作", "条目": [ { "类型": "按钮", "文本": "A" }, { "类型": "按钮", "文本": "B" } ] },
                { "类型": "动态文字", "标题": "状态", "模板": "现在是 {time}" }
              ]
            }
            """.trimIndent()
        )

        val page = BnmDeclarativeUiParser.parsePage(json)

        assertTrue((page.blocks[0] as BnmUiBlock.Toggle).defaultValue)
        assertEquals("@s", (page.blocks[1] as BnmUiBlock.Input).defaultValue)
        assertEquals(2, (page.blocks[2] as BnmUiBlock.Choice).options.size)
        assertEquals("宽松模式", (page.blocks[2] as BnmUiBlock.Choice).options[1].second)
        assertEquals(2, (page.blocks[3] as BnmUiBlock.ListBlock).items.size)
        assertEquals("现在是 {time}", (page.blocks[4] as BnmUiBlock.DynamicText).template)
    }

    @Test
    fun `unknown block types are ignored instead of crashing`() {
        val json = JSONObject("""{ "id": "user.x", "块": [ { "类型": "不存在的块" }, { "类型": "标题", "文本": "ok" } ] }""")
        val page = BnmDeclarativeUiParser.parsePage(json)
        assertEquals(1, page.blocks.size)
    }
}
