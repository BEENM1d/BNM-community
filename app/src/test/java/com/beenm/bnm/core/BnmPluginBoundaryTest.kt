package com.beenm.bnm.core

import com.beenm.bnm.BuildConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BnmPluginBoundaryTest {
    @Test
    fun debugBuildKeepsLocalModdingTools() {
        if (BuildConfig.COMMUNITY_EDITION) {
            assertFalse(BnmBuildPolicy.allowCorePatch)
            assertFalse(BnmBuildPolicy.allowBuiltinOverride)
            assertFalse(BnmBuildPolicy.allowOnDeviceCompile)
        } else {
            assertTrue(BnmBuildPolicy.allowCorePatch)
            assertTrue(BnmBuildPolicy.allowBuiltinOverride)
            assertTrue(BnmBuildPolicy.allowOnDeviceCompile)
        }
        assertFalse(BnmBuildPolicy.requirePluginSignature)
    }

    @Test
    fun unpackPackagesRejectsZipSlipAndCleansTarget() {
        val base = Files.createTempDirectory("bnm-zipslip").toFile()
        try {
            val root = File(base, "plugins").apply { mkdirs() }
            val pkg = File(root, "evil.bnmpkg")
            ZipOutputStream(pkg.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("../escaped.txt"))
                zip.write("pwn".toByteArray())
                zip.closeEntry()
            }
            BnmExternalPlugins.unpackPackages(root)
            assertFalse(File(base, "escaped.txt").exists())
            assertFalse(File(root, "evil").exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun unpackPackagesAllowsDirectoryEntriesAndNestedFiles() {
        val base = Files.createTempDirectory("bnm-zip-ok").toFile()
        try {
            val root = File(base, "plugins").apply { mkdirs() }
            val pkg = File(root, "demo.bnmpkg")
            ZipOutputStream(pkg.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("plugin.json"))
                zip.write("{}".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("sub/"))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("sub/a.txt"))
                zip.write("ok".toByteArray())
                zip.closeEntry()
            }
            BnmExternalPlugins.unpackPackages(root)
            assertTrue(File(root, "demo/plugin.json").isFile)
            assertTrue(File(root, "demo/sub/a.txt").isFile)
        } finally {
            base.deleteRecursively()
        }
    }
}
