package com.beenm.bnm.plugins.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 手机内改文件（BnmFileBrowser）的纯逻辑测试：不依赖 Android，只验文件枚举 / 可编辑判定 / 读写回环。
 */
class BnmFileBrowserTest {

    private fun tempRoot(): File = Files.createTempDirectory("bnm-file-browser").toFile()

    @Test
    fun isText_acceptsEditableTextExtensions_andRejectsBinary() {
        val root = tempRoot()
        listOf("plugin.json", "page.js", "说明.txt", "colors.bct", "notes.md").forEach { name ->
            val f = File(root, name).apply { writeText("x") }
            assertTrue("应可编辑：" + name, BnmFileBrowser.isText(f))
        }
        listOf("classes.dex", "app.apk", "textures.zip", "icon.png").forEach { name ->
            val f = File(root, name).apply { writeBytes(ByteArray(16)) }
            assertFalse("不应可编辑：" + name, BnmFileBrowser.isText(f))
        }
    }

    @Test
    fun read_and_write_roundTrip() {
        val file = File(tempRoot(), "plugin.json").apply { writeText("{\"name\":\"旧名字\"}") }
        val (text, note) = BnmFileBrowser.read(file)
        assertEquals("{\"name\":\"旧名字\"}", text)
        assertTrue(note.isNotBlank())

        assertTrue(BnmFileBrowser.write(file, "{\"name\":\"新名字\"}"))
        assertEquals("{\"name\":\"新名字\"}", file.readText(Charsets.UTF_8))
    }

    @Test
    fun read_binaryReturnsNullWithReason() {
        val file = File(tempRoot(), "classes.dex").apply { writeBytes(ByteArray(32)) }
        val (text, reason) = BnmFileBrowser.read(file)
        assertNull(text)
        assertTrue("应说明原因：" + reason, reason.contains("不支持"))
    }

    @Test
    fun read_missingFileReportsNotExist() {
        val (text, reason) = BnmFileBrowser.read(File(tempRoot(), "nope.json"))
        assertNull(text)
        assertTrue(reason.contains("不存在"))
    }

    @Test
    fun list_returnsSortedRelativePaths_andSkipsSrcDirectory() {
        val root = tempRoot()
        File(root, "b/plugin.json").apply { parentFile?.mkdirs(); writeText("{}") }
        File(root, "a.js").writeText("//")
        File(root, "src/Internal.kt").apply { parentFile?.mkdirs(); writeText("class X") }

        val entries = BnmFileBrowser.list(root, maxDepth = 4)
        val labels = entries.map { it.label }
        assertEquals(listOf("a.js", "b/plugin.json"), labels)
        assertTrue("src 下的源码不应出现在列表里", labels.none { it.contains("src/") })
    }

    @Test
    fun validate_acceptsGoodJson_andReportsLineForBadJson() {
        assertNull(BnmFileBrowser.validate("plugin.json", "{\"a\":1}"))
        val error = BnmFileBrowser.validate("plugin.json", "{\n  \"a\": 1,\n  \"b\": }\n}")
        assertNotNull(error)
        assertTrue("应给出人话提示：" + error, error!!.contains("JSON"))
    }

    @Test
    fun validate_hintsMissingTopLevelKeysForLibraryFiles() {
        val hint = BnmFileBrowser.validate("命令.json", "{ \"枚举\": {} }")
        assertNotNull("缺少 命令 字段应给提示", hint)
        assertTrue(hint!!.contains("命令"))

        assertNull(BnmFileBrowser.validate("命令.json", "{ \"命令\": {} }"))
        assertNull(BnmFileBrowser.validate("commands.json", "{ \"commands\": {} }"))
        assertNull(BnmFileBrowser.validate("选择器.json", "{ \"selectors\": {} }"))
    }

    @Test
    fun validate_ignoresUnknownJsonFiles() {
        assertNull(BnmFileBrowser.validate("plugin.json", "{ \"任意\": 1 }"))
    }

    @Test
    fun validate_rejectsTrailingContentAfterFirstJsonValue() {
        // org.json 宽松解析会只吃第一个值，这里必须自己判"后面还有内容"
        val error = BnmFileBrowser.validate("plugin.json", "{\n}\n{a:}")
        assertNotNull("多个 JSON 拼在一起应判为不合法", error)
        assertTrue(error!!.contains("多余内容"))

        assertNull(BnmFileBrowser.validate("plugin.json", "{\n  \"a\": 1\n}\n   \n"))
    }

    @Test
    fun validate_ignoresNonJsonFiles_andRejectsEmptyJson() {
        assertNull(BnmFileBrowser.validate("page.js", "this is not json at all {{"))
        assertNotNull(BnmFileBrowser.validate("plugin.json", "   "))
    }

    @Test
    fun create_checksNameAndAvoidsOverwrite() {
        val root = tempRoot()
        val (ok1, msg1) = BnmFileBrowser.create(root, "my.json", "{}")
        assertTrue(msg1, ok1)
        assertTrue(File(root, "my.json").isFile)

        val (ok2, msg2) = BnmFileBrowser.create(root, "my.json", "{}")
        assertFalse("同名不应覆盖", ok2)
        assertTrue(msg2.contains("已经存在"))

        assertFalse(BnmFileBrowser.create(root, "a/b.json", "{}").first)
        assertFalse(BnmFileBrowser.create(root, "noext", "{}").first)
        assertFalse(BnmFileBrowser.create(root, "  ", "{}").first)
    }

    @Test
    fun delete_removesFile_andRefusesDirectory() {
        val root = tempRoot()
        val file = File(root, "temp.js").apply { writeText("//") }
        assertTrue(BnmFileBrowser.delete(file).first)
        assertFalse(file.exists())

        val dir = File(root, "sub").apply { mkdirs() }
        assertFalse(BnmFileBrowser.delete(dir).first)
    }

    @Test
    fun rename_movesFile_andRefusesExistingTarget() {
        val root = tempRoot()
        val file = File(root, "old.js").apply { writeText("// v1") }
        val (ok, msg) = BnmFileBrowser.rename(file, "new.js")
        assertTrue(msg, ok)
        assertFalse(file.exists())
        assertEquals("// v1", File(root, "new.js").readText())

        File(root, "taken.js").writeText("x")
        assertFalse(BnmFileBrowser.rename(File(root, "new.js"), "taken.js").first)
        assertFalse(BnmFileBrowser.rename(File(root, "new.js"), "bad/name.js").first)
    }

    @Test
    fun copy_createsVariant_withoutTouchingOriginal() {
        val root = tempRoot()
        val file = File(root, "base.json").apply { writeText("{\"a\":1}") }
        val (ok, msg) = BnmFileBrowser.copy(file, "base-copy.json")
        assertTrue(msg, ok)
        assertTrue(file.isFile)
        assertEquals("{\"a\":1}", File(root, "base-copy.json").readText())
        assertFalse("重名不应覆盖", BnmFileBrowser.copy(file, "base.json").first)
    }
    @Test
    fun sizeLabel_showsBytesBelowOneKb_andKbAbove() {
        val root = tempRoot()
        File(root, "small.js").writeText("x".repeat(512))
        File(root, "big.js").writeText("x".repeat(4096))

        val entries = BnmFileBrowser.list(root)
        assertEquals("512B", entries.first { it.label == "small.js" }.sizeLabel)
        assertEquals("4KB", entries.first { it.label == "big.js" }.sizeLabel)
    }

    @Test
    fun list_onMissingRootReturnsEmpty() {
        val entries = BnmFileBrowser.list(File(tempRoot(), "not-there"))
        assertTrue(entries.isEmpty())
    }

    @Test
    fun list_marksEditableFlagAndSize() {
        val root = tempRoot()
        File(root, "page.js").writeText("bnm.log('hi');")
        File(root, "classes.dex").writeBytes(ByteArray(2048))

        val entries = BnmFileBrowser.list(root)
        val js = entries.first { it.label == "page.js" }
        val dex = entries.first { it.label == "classes.dex" }
        assertTrue(js.editable)
        assertNotNull(js.sizeKb)
        assertFalse(dex.editable)
    }
}
