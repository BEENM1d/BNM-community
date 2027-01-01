package com.beenm.bnm

import com.beenm.bnm.plugins.bnm_files.BnmFileOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 文件操作内核的边界测试。
 *
 * 重点验证两件必须挡住的事：
 *  1. 越界路径（`..` 往上跳、绝对路径）一律拒绝；
 *  2. 非法文件名（带 `/`、`..`、控制字符）一律拒绝，而不是悄悄替换。
 */
class BnmFileOpsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var root: File

    @Before
    fun setUp() {
        root = temp.newFolder("BNM")
    }

    // ── safeName：文件名净化 ──────────────────────────────────────────────

    @Test
    fun `safeName 接受普通名字`() {
        assertEquals("预设.txt", BnmFileOps.safeName("  预设.txt  ").getOrNull())
        assertEquals("a-b_c.json", BnmFileOps.safeName("a-b_c.json").getOrNull())
        assertEquals("带空格的名字.md", BnmFileOps.safeName("带空格的名字.md").getOrNull())
    }

    @Test
    fun `safeName 拒绝路径分隔符`() {
        assertTrue(BnmFileOps.safeName("../逃逸.txt").isFailure)
        assertTrue(BnmFileOps.safeName("子目录/文件.txt").isFailure)
        assertTrue(BnmFileOps.safeName("子目录\\文件.txt").isFailure)
        assertTrue(BnmFileOps.safeName("/data/local/tmp/x").isFailure)
    }

    @Test
    fun `safeName 拒绝点号与空名字`() {
        assertTrue(BnmFileOps.safeName(".").isFailure)
        assertTrue(BnmFileOps.safeName("..").isFailure)
        assertTrue(BnmFileOps.safeName("").isFailure)
        assertTrue(BnmFileOps.safeName("   ").isFailure)
    }

    @Test
    fun `safeName 拒绝非法字符与超长`() {
        assertTrue(BnmFileOps.safeName("a:b.txt").isFailure)
        assertTrue(BnmFileOps.safeName("a*b.txt").isFailure)
        assertTrue(BnmFileOps.safeName("a?b.txt").isFailure)
        assertTrue(BnmFileOps.safeName("a|b.txt").isFailure)
        assertTrue(BnmFileOps.safeName("a\u0000b.txt").isFailure)
        assertTrue(BnmFileOps.safeName("x".repeat(81)).isFailure)
    }

    // ── underRoot：越界判断 ──────────────────────────────────────────────

    @Test
    fun `underRoot 接受根内路径`() {
        val inner = File(root, "bct/预设.txt")
        assertTrue(BnmFileOps.underRoot(root, inner))
        assertTrue(BnmFileOps.underRoot(root, root))
    }

    @Test
    fun `underRoot 拒绝根外路径`() {
        val outside = File(temp.root, "别的目录/x.txt")
        assertFalse(BnmFileOps.underRoot(root, outside))
    }

    @Test
    fun `underRoot 拒绝用点点跳出去`() {
        val escape = File(root, "../逃逸.txt")
        assertFalse(BnmFileOps.underRoot(root, escape))
    }

    // ── createFile / createDirectory ─────────────────────────────────────

    @Test
    fun `createFile 成功并拒绝覆盖`() {
        val created = BnmFileOps.createFile(root, "新建.txt").getOrNull()
        assertTrue(created != null && created.isFile)
        assertTrue(BnmFileOps.createFile(root, "新建.txt").isFailure)
    }

    @Test
    fun `createFile 拒绝穿越名字`() {
        assertTrue(BnmFileOps.createFile(root, "../逃逸.txt").isFailure)
        assertFalse(File(temp.root, "逃逸.txt").exists())
    }

    @Test
    fun `createDirectory 成功并拒绝覆盖`() {
        assertTrue(BnmFileOps.createDirectory(root, "新目录").getOrNull()?.isDirectory == true)
        assertTrue(BnmFileOps.createDirectory(root, "新目录").isFailure)
    }

    // ── readText / writeText ─────────────────────────────────────────────

    @Test
    fun `writeText 后 readText 能读回中文`() {
        val file = File(root, "内容.txt")
        assertTrue(BnmFileOps.writeText(file, "你好，世界\n第二行").isSuccess)
        assertEquals("你好，世界\n第二行", BnmFileOps.readText(file).getOrNull())
    }

    @Test
    fun `readText 拒绝超大文件`() {
        val file = File(root, "大文件.bin")
        file.writeBytes(ByteArray((BnmFileOps.MAX_READ_BYTES + 1).toInt()))
        assertTrue(BnmFileOps.readText(file).isFailure)
    }

    @Test
    fun `writeText 拒绝超大内容`() {
        val huge = "x".repeat((BnmFileOps.MAX_WRITE_BYTES + 1).toInt())
        assertTrue(BnmFileOps.writeText(File(root, "溢出.txt"), huge).isFailure)
    }

    // ── rename ───────────────────────────────────────────────────────────

    @Test
    fun `rename 成功`() {
        val file = File(root, "旧名.txt")
        file.writeText("内容")
        val renamed = BnmFileOps.rename(file, "新名.txt").getOrNull()
        assertTrue(renamed != null && renamed.name == "新名.txt")
        assertTrue(renamed!!.readText() == "内容")
        assertFalse(file.exists())
    }

    @Test
    fun `rename 拒绝穿越与重名`() {
        val file = File(root, "原文件.txt")
        file.writeText("内容")
        assertTrue(BnmFileOps.rename(file, "../逃逸.txt").isFailure)
        File(root, "已存在.txt").writeText("别的")
        assertTrue(BnmFileOps.rename(file, "已存在.txt").isFailure)
    }

    // ── delete：最要紧的闸门 ─────────────────────────────────────────────

    @Test
    fun `delete 递归删除目录内所有内容`() {
        val dir = File(root, "子目录")
        dir.mkdirs()
        File(dir, "a.txt").writeText("a")
        File(dir, "嵌套").mkdirs()
        File(File(dir, "嵌套"), "b.txt").writeText("b")

        val removed = BnmFileOps.delete(root, dir).getOrNull()
        assertTrue(removed != null && removed >= 3)
        assertFalse(dir.exists())
    }

    @Test
    fun `delete 拒绝根目录本身`() {
        assertTrue(BnmFileOps.delete(root, root).isFailure)
        assertTrue(root.exists())
    }

    @Test
    fun `delete 拒绝根外路径`() {
        val outside = File(temp.root, "外部目录")
        outside.mkdirs()
        File(outside, "x.txt").writeText("x")

        assertTrue(BnmFileOps.delete(root, outside).isFailure)
        assertTrue(outside.exists())
        assertTrue(File(outside, "x.txt").exists())
    }

    @Test
    fun `delete 拒绝用点点跳出去`() {
        val escape = File(root, "../外部目录")
        escape.mkdirs()
        File(escape, "x.txt").writeText("x")

        assertTrue(BnmFileOps.delete(root, escape).isFailure)
        assertTrue(escape.exists())
    }

    // ── list / search ────────────────────────────────────────────────────

    @Test
    fun `list 文件夹排在前面`() {
        File(root, "z文件夹").mkdirs()
        File(root, "a文件.txt").writeText("a")
        val names = BnmFileOps.list(root).map { it.name }
        assertEquals("z文件夹", names.first())
    }

    @Test
    fun `search 按关键字找文件并跳过隐藏项`() {
        File(root, "bct").mkdirs()
        File(File(root, "bct"), "目标预设.txt").writeText("x")
        File(root, "无关.txt").writeText("x")
        File(root, ".隐藏.txt").writeText("x")

        val hits = BnmFileOps.search(root, "目标").map { it.name }
        assertTrue(hits.contains("目标预设.txt"))
        assertFalse(hits.contains("无关.txt"))
        assertFalse(hits.contains(".隐藏.txt"))
    }

    // ── normalizeKey ─────────────────────────────────────────────────────

    @Test
    fun `normalizeKey 忽略空白与全角`() {
        assertEquals(
            BnmFileOps.normalizeKey("我的 预设"),
            BnmFileOps.normalizeKey("我的预设")
        )
        assertEquals(
            BnmFileOps.normalizeKey("ＡＢＣ"),
            BnmFileOps.normalizeKey("ABC")
        )
    }
}
