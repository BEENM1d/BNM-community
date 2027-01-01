package com.beenm.bnm.core.kernel

import org.json.JSONArray
import org.json.JSONObject

/**
 * 组合表里的一行：`{ id, entry, 启用, 顺序, 配置 }`。
 * 中英键都认（沿用 firstString/firstObject 的双语取值风格）。
 */
data class BnmRow(
    val id: String,
    val name: String? = null,
    val enabled: Boolean = true,
    val order: Int = 0,
    val orderSpecified: Boolean = false,
    val entry: String? = null,
    val version: String? = null,
    val config: JSONObject = JSONObject(),
    val source: String = "内置",
    /** 最终生效的这一行是被哪一层最后一次改到的（对标 dsh dump-config 的 `# == <层>`）。 */
    val layer: String = ""
)

/**
 * patch 操作（对标 dsh 的 `cordis.patch.yml`）：按 id 定位一行，
 * 替换整行配置 / 停用 / 改顺序 / 删行 / 插行。
 */
data class BnmPatch(
    val targetId: String,
    val enabled: Boolean? = null,
    val order: Int? = null,
    val config: JSONObject? = null,
    val remove: Boolean = false,
    val insert: BnmRow? = null
)

/**
 * 一层组合：一组行 + 一组 patch。
 *
 * 启动时按序叠加：越靠后的层优先级越高，可以覆盖、停用、插行前面的层。
 * 这就是「没有需要打补丁的特权内核」——想改什么，叠一层就行。
 */
class BnmLayer(
    val name: String,
    val rows: List<BnmRow> = emptyList(),
    val patches: List<BnmPatch> = emptyList()
)

object BnmLayers {

    /**
     * 把多层解析成最终插件树。
     *
     * 行覆盖规则：同 id 时后层覆盖前层（字段逐个覆盖，[BnmRow.config] 按键合并）。
     * patch 规则：显式操作，`config` 是**整行替换**（dsh 语义）。
     */
    fun apply(layers: List<BnmLayer>): List<BnmRow> {
        val rows = LinkedHashMap<String, BnmRow>()
        layers.forEach { layer ->
            layer.rows.forEach { row ->
                val existing = rows[row.id]
                val stamped = row.copy(layer = layer.name)
                rows[row.id] = if (existing == null) stamped else mergeRow(existing, stamped)
            }
            layer.patches.forEach { patch -> applyPatch(rows, patch, layer.name) }
        }
        return rows.values.sortedWith(compareBy({ it.order }, { it.id }))
    }

    private fun mergeRow(base: BnmRow, overlay: BnmRow): BnmRow = base.copy(
        name = overlay.name ?: base.name,
        enabled = overlay.enabled,
        order = if (overlay.orderSpecified) overlay.order else base.order,
        orderSpecified = base.orderSpecified || overlay.orderSpecified,
        entry = overlay.entry ?: base.entry,
        version = overlay.version ?: base.version,
        config = mergeJson(base.config, overlay.config)
    )

    private fun applyPatch(rows: LinkedHashMap<String, BnmRow>, patch: BnmPatch, layerName: String = "") {
        if (patch.remove) {
            rows.remove(patch.targetId)
            return
        }
        patch.insert?.let { inserted ->
            rows[inserted.id] = inserted.copy(layer = layerName)
            return
        }
        val target = rows[patch.targetId] ?: return
        rows[patch.targetId] = target.copy(
            enabled = patch.enabled ?: target.enabled,
            order = patch.order ?: target.order,
            orderSpecified = target.orderSpecified || patch.order != null,
            // patch 是整行替换：config 直接顶掉，不做深合并（dsh 语义）
            config = patch.config ?: target.config,
            layer = layerName.ifBlank { target.layer }
        )
    }

    fun mergeJson(base: JSONObject, patch: JSONObject): JSONObject {
        if (base.length() == 0) return JSONObject(patch.toString())
        if (patch.length() == 0) return JSONObject(base.toString())
        val out = JSONObject(base.toString())
        patch.keys().forEach { key -> out.put(key, patch.opt(key)) }
        return out
    }

    // ── 解析（中英键都认） ─────────────────────────────────────────────────

    fun parseLayer(text: String?, name: String, source: String = "内置"): BnmLayer {
        if (text.isNullOrBlank()) return BnmLayer(name)
        return runCatching {
            val root = JSONObject(text)
            BnmLayer(
                name = name,
                rows = parseRows(firstArray(root, "插件", "plugins", "列表", "list"), source),
                patches = parsePatches(firstArray(root, "补丁", "patch", "patches", "修改"))
            )
        }.getOrDefault(BnmLayer(name))
    }

    fun parseRows(array: JSONArray?, source: String): List<BnmRow> {
        if (array == null) return emptyList()
        val out = ArrayList<BnmRow>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = firstString(item, "id", "标识", "插件", "名称")
            if (id.isBlank()) continue
            val orderSpecified = item.has("顺序") || item.has("order") || item.has("排序")
            out += BnmRow(
                id = id,
                name = firstString(item, "name", "标题", "显示名").ifBlank { null },
                enabled = firstBoolean(item, true, "启用", "enabled", "开启"),
                order = if (orderSpecified) firstInt(item, i, "顺序", "order", "排序") else 1000 + i,
                orderSpecified = orderSpecified,
                entry = firstString(item, "entry", "类名", "入口").ifBlank { null },
                version = firstString(item, "version", "版本").ifBlank { null },
                config = firstObject(item, "配置", "config", "参数") ?: JSONObject(),
                source = source
            )
        }
        return out
    }

    fun parsePatches(array: JSONArray?): List<BnmPatch> {
        if (array == null) return emptyList()
        val out = ArrayList<BnmPatch>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val targetId = firstString(item, "id", "目标", "标识", "target")
            if (targetId.isBlank()) continue
            val insertJson = firstObject(item, "插入", "insert")
            val insert = insertJson?.let { parseRows(JSONArray().put(it), "patch").firstOrNull() }
            val enabledRaw = item.opt("启用") ?: item.opt("enabled")
            out += BnmPatch(
                targetId = targetId,
                enabled = if (enabledRaw is Boolean) enabledRaw else null,
                order = if (item.has("顺序") || item.has("order")) {
                    firstInt(item, 0, "顺序", "order")
                } else null,
                config = firstObject(item, "配置", "config"),
                remove = firstBoolean(item, false, "删除", "remove", "移除"),
                insert = insert
            )
        }
        return out
    }

    /** 自省输出：最终插件树（对应 `dsh --dump-config`）。 */
    fun dump(rows: List<BnmRow>): JSONObject {
        val root = JSONObject()
        val array = JSONArray()
        rows.forEach { row ->
            val item = JSONObject()
            item.put("id", row.id)
            if (!row.name.isNullOrBlank()) item.put("name", row.name)
            item.put("启用", row.enabled)
            item.put("顺序", row.order)
            if (!row.entry.isNullOrBlank()) item.put("entry", row.entry)
            item.put("来源", row.source)
            if (row.layer.isNotBlank()) item.put("层", row.layer)
            if (row.config.length() > 0) item.put("配置", row.config)
            array.put(item)
        }
        root.put("插件", array)
        return root
    }

    // ── 双语取值小工具（与现有 loader 同风格） ────────────────────────────

    fun firstString(obj: JSONObject, vararg keys: String): String {
        keys.forEach { key -> if (obj.has(key)) return obj.optString(key, "") }
        return ""
    }

    fun firstBoolean(obj: JSONObject, default: Boolean, vararg keys: String): Boolean {
        keys.forEach { key -> if (obj.has(key)) return obj.optBoolean(key, default) }
        return default
    }

    fun firstInt(obj: JSONObject, default: Int, vararg keys: String): Int {
        keys.forEach { key -> if (obj.has(key)) return obj.optInt(key, default) }
        return default
    }

    fun firstObject(obj: JSONObject, vararg keys: String): JSONObject? {
        keys.forEach { key -> obj.optJSONObject(key)?.let { return it } }
        return null
    }

    fun firstArray(obj: JSONObject, vararg keys: String): JSONArray? {
        keys.forEach { key -> obj.optJSONArray(key)?.let { return it } }
        return null
    }
}
