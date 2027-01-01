package com.beenm.bnm.plugins.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 配置包打包规则（带哪些插件文件）——纯逻辑，无需 Android */
class BnmConfigPackTest {

    private fun tempRoot(): File = Files.createTempDirectory("bnm-pack").toFile()

    @Test
    fun includesTextFilesSoSharedPluginsActuallyWork() {
        val root = tempRoot()
        listOf("plugin.json", "page.js", "demo.bct", "命令.json", "notes.md", "MyPlugin.java", "说明.txt").forEach { name ->
            assertTrue(name + " 应打进包", BnmConfigPack.shouldIncludePluginFile(File(root, name)))
        }
    }

    @Test
    fun skipsBinariesToKeepPackSmall() {
        val root = tempRoot()
        listOf("classes.dex", "classes2.dex", "plug.apk", "big.zip", "icon.png", "music.wav").forEach { name ->
            assertFalse(name + " 不应打进包", BnmConfigPack.shouldIncludePluginFile(File(root, name)))
        }
    }

    @Test
    fun extensionCheckIsCaseInsensitive() {
        val root = tempRoot()
        assertTrue(BnmConfigPack.shouldIncludePluginFile(File(root, "PLUGIN.JSON")))
        assertFalse(BnmConfigPack.shouldIncludePluginFile(File(root, "CLASSES.DEX")))
    }
}
