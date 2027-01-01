package com.beenm.bnm.core

import com.beenm.bnm.core.BnmHost.Composition
import com.beenm.bnm.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 组合表资产体检：加载器靠 assets/plugins/composition.json 驱动装载，
 * 所以这里直接校验这份资产——id 唯一、每个内置插件都写了 entry 类名、类在 App 里真的存在。
 */
class BnmCompositionAssetTest {

    private fun assetFile(): File? {
        val candidates = if (BuildConfig.COMMUNITY_EDITION) {
            listOf(
                "src/community/assets/plugins/composition.json",
                "app/src/community/assets/plugins/composition.json"
            )
        } else {
            listOf(
                "src/official/assets/plugins/composition.json",
                "app/src/official/assets/plugins/composition.json"
            )
        }
        return candidates.map { File(it) }.firstOrNull { it.exists() }
    }

    @Test
    fun `composition asset lists every builtin plugin with an entry class`() {
        val file = assetFile()
        assertNotNull("找不到 composition.json 资产", file)

        val composition = Composition.parse(file!!.readText(Charsets.UTF_8))
        assertTrue("组合表不应为空", composition.entries.isNotEmpty())

        val ids = composition.entries.map { it.id }
        assertEquals("插件 id 不能重复", ids.size, ids.toSet().size)

        composition.entries.forEach { entry ->
            assertTrue("插件 id 应以 bnm. 开头：" + entry.id, entry.id.startsWith("bnm."))
            assertTrue("内置插件必须写 entry 类名：" + entry.id, !entry.entry.isNullOrBlank())
        }
    }

    @Test
    fun `every entry class exists and implements BnmPlugin`() {
        val file = assetFile() ?: return
        val composition = Composition.parse(file.readText(Charsets.UTF_8))

        composition.entries.forEach { entry ->
            val className = entry.entry ?: return@forEach
            val clazz = runCatching { Class.forName(className, false, javaClass.classLoader) }.getOrNull()
            assertNotNull("组合表里的类不存在：" + className, clazz)
            assertTrue(
                "入口类必须实现 BnmPlugin：" + className,
                BnmPlugin::class.java.isAssignableFrom(clazz!!)
            )
        }
    }

    @Test
    fun `composition order is unique so loading is deterministic`() {
        val file = assetFile() ?: return
        val composition = Composition.parse(file.readText(Charsets.UTF_8))
        val orders = composition.entries.map { it.order }
        assertEquals("顺序不能重复，否则装载次序不确定", orders.size, orders.toSet().size)
    }
}
