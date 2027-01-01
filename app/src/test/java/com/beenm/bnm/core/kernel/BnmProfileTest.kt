package com.beenm.bnm.core.kernel

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1 体检（对标 dsh 的 Profile / Bundle / 分层顺序）：
 * profile 只回答"叠哪些 bundle"，patch 按 id 整行替换，bundle 声明路径不许逃出包目录。
 */
class BnmProfileTest {

    // ── B1：Profile ───────────────────────────────────────────────────────

    @Test
    fun `profile 解析：顶层写法 包一层写法 中文键都认`() {
        val plain = BnmProfiles.parse("""{"name":"手机版","bundles":["app","extra"]}""")
        assertEquals("手机版", plain.name)
        assertEquals(listOf("app", "extra"), plain.bundles)

        val wrapped = BnmProfiles.parse(
            """{"bnm":{"profile":{"bundles":["base","app"]}},"name":"忽略"}"""
        )
        assertEquals(listOf("base", "app"), wrapped.bundles)

        val dshStyle = BnmProfiles.parse("""{"dsh":{"profile":{"bundles":["dsh-base"]}}}""")
        assertEquals(listOf("dsh-base"), dshStyle.bundles)

        val cn = BnmProfiles.parse("""{"名字":"纯 CLI","组合包":["cli"],"补丁":"cli.patch.json"}""")
        assertEquals("纯 CLI", cn.name)
        assertEquals(listOf("cli"), cn.bundles)
        assertEquals("cli.patch.json", cn.patch)
    }

    @Test
    fun `profile 没有名字时用默认名，坏 JSON 不崩`() {
        assertEquals(BnmProfiles.DEFAULT_NAME, BnmProfiles.parse("""{"bundles":["app"]}""").name)
        assertEquals(BnmProfiles.DEFAULT_NAME, BnmProfiles.parse("{坏").name)
        assertTrue(BnmProfiles.parse(null).bundles.isEmpty())
    }

    // ── B2：bundle 包内路径校验（对标 dsh.bundle.patch） ────────────────────

    @Test
    fun `bundle 声明路径只允许包内相对路径`() {
        assertTrue(BnmBundlePath.isSafeRelative("patch.json"))
        assertTrue(BnmBundlePath.isSafeRelative("sub/dir/patch.json"))
        assertFalse(BnmBundlePath.isSafeRelative(null))
        assertFalse(BnmBundlePath.isSafeRelative(""))
        assertFalse(BnmBundlePath.isSafeRelative("/etc/passwd"))
        assertFalse(BnmBundlePath.isSafeRelative("C:\\Windows\\win.ini"))
        assertFalse(BnmBundlePath.isSafeRelative("../../外面.json"))
        assertFalse(BnmBundlePath.isSafeRelative("sub/../../外面.json"))
    }

    @Test
    fun `bundle 声明路径解析后不许逃出包目录`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "bnm-pkg").apply { mkdirs() }
        val inside = File(dir, "patch.json")
        inside.writeText("{}")
        assertEquals(inside.canonicalPath, BnmBundlePath.resolve(dir, "patch.json")?.canonicalPath)
        assertNull(BnmBundlePath.resolve(dir, "../外面.json"))
        assertNull(BnmBundlePath.resolve(dir, "/etc/passwd"))
    }

    @Test
    fun `plugin_json 的 bundle patch 声明三种写法都认`() {
        val nested = JSONObject("""{"bnm":{"bundle":{"patch":"bundle.patch.json"}}}""")
        assertEquals("bundle.patch.json", com.beenm.bnm.core.BnmManifestParser.bundlePatchOf(nested))

        val dsh = JSONObject("""{"dsh":{"bundle":{"patch":"cordis.patch.json"}}}""")
        assertEquals("cordis.patch.json", com.beenm.bnm.core.BnmManifestParser.bundlePatchOf(dsh))

        val cn = JSONObject("""{"组合补丁":"补丁.json"}""")
        assertEquals("补丁.json", com.beenm.bnm.core.BnmManifestParser.bundlePatchOf(cn))

        assertEquals(null, com.beenm.bnm.core.BnmManifestParser.bundlePatchOf(JSONObject("{}")))
    }

    // ── B3/B4：五层顺序 + 整行替换 + 层标记 ───────────────────────────────

    @Test
    fun `五层按顺序叠：后层覆盖前层，并记下最终生效层`() {
        val base = BnmLayers.parseLayer(
            """{"插件":[{"id":"a","配置":{"x":1,"y":1}}]}""",
            "base（随包）"
        )
        val bundle = BnmLayers.parseLayer(
            """{"补丁":[{"id":"a","配置":{"x":2}}]}""",
            "bundle:app"
        )
        val profilePatch = BnmLayers.parseLayer(
            """{"补丁":[{"id":"a","配置":{"x":3,"y":3}}]}""",
            "profile patch"
        )
        val home = BnmLayers.parseLayer(
            """{"补丁":[{"id":"a","配置":{"z":9}}]}""",
            "--patch 覆盖层"
        )
        val rows = BnmLayers.apply(listOf(base, bundle, profilePatch, home))
        assertEquals(1, rows.size)
        // patch 是整行替换：只留最后一层写的键
        assertEquals(setOf("z"), rows[0].config.keys().asSequence().toSet())
        assertEquals(9, rows[0].config.getInt("z"))
        assertEquals("--patch 覆盖层", rows[0].layer)
    }

    @Test
    fun `层标记跟着最后改到它的那一层走`() {
        val bundle = BnmLayers.parseLayer("""{"插件":[{"id":"a"},{"id":"b"}]}""", "bundle:app")
        val home = BnmLayers.parseLayer("""{"补丁":[{"id":"a","启用":false}]}""", "用户补丁")
        val rows = BnmLayers.apply(listOf(bundle, home))
        assertEquals("bundle:app", rows.first { it.id == "b" }.layer)
        assertEquals("用户补丁", rows.first { it.id == "a" }.layer)
        assertFalse(rows.first { it.id == "a" }.enabled)
    }

    @Test
    fun `dump 带上层名，能看出每行来自哪一层`() {
        val layer = BnmLayers.parseLayer("""{"插件":[{"id":"a","name":"甲"}]}""", "bundle:app")
        val dumped = BnmLayers.dump(BnmLayers.apply(listOf(layer)))
        val item = dumped.getJSONArray("插件").getJSONObject(0)
        assertEquals("bundle:app", item.getString("层"))
        assertEquals("甲", item.getString("name"))
        assertTrue(dumped.has("插件"))
    }

    @Test
    fun `插行与删行在层里也记来源`() {
        val base = BnmLayers.parseLayer("""{"插件":[{"id":"a"}]}""", "base")
        val user = BnmLayers.parseLayer(
            """{"补丁":[{"id":"a","删除":true},{"id":"b","插入":{"id":"b","顺序":1}}]}""",
            "用户"
        )
        val rows = BnmLayers.apply(listOf(base, user))
        assertEquals(listOf("b"), rows.map { it.id })
        assertEquals("用户", rows[0].layer)
    }
}
