package com.beenm.bnm.core.kernel

import org.json.JSONArray
import org.json.JSONObject

/**
 * 配置模式（对标 Cordis 的 `Service.Config` / 插件上的 `Config` 字段，StandardSchemaV1 的 JSON 子集）。
 *
 * 插件声明"我的配置长什么样"，内核按它 **填默认值 + 校验**：
 * 校验不过 → 插件直接 FAILED（配置错误不该静默跑起来），错误信息写清哪一项不对。
 *
 * 支持的键（中英双语，沿用 firstString 的双语取值风格）：
 *   type / 类型      string | number | integer | boolean | object | array（中英都认）
 *   required / 必填   必填键名数组
 *   properties / 属性 每键的子模式（可嵌套）
 *   enum / 枚举       取值必须在列里
 *   default / 默认    缺省值（[applyDefaults] 递归填）
 *   items / 元素      数组元素模式
 *   min / max、minLength / maxLength、最小值 / 最大值、最小长度 / 最大长度
 *   transform / 转换  拿原始配置换一份新配置（对标 Cordis 的 `Config: (config) => T`）
 */
class BnmConfigSchema private constructor(val raw: JSONObject) {

    /** 校验，返回人话问题列表（空 = 通过）。 */
    fun validate(config: JSONObject?): List<String> =
        validateObject(raw, config ?: JSONObject(), "")

    /** 填默认值（递归，不改原对象）。 */
    fun applyDefaults(config: JSONObject?): JSONObject {
        val out = if (config == null) JSONObject() else JSONObject(config.toString())
        fillDefaults(raw, out)
        return out
    }

    /** 拿原始配置换一份新配置（对标 Cordis 的 Transform schema）。 */
    fun transform(config: JSONObject): JSONObject =
        raw.optJSONObject("transform")?.let { JSONObject(it.toString()) } ?: config

    // ── 校验 ───────────────────────────────────────────────────────────────

    private fun validateObject(schema: JSONObject, value: JSONObject, path: String): List<String> {
        val problems = ArrayList<String>()
        val type = typeOf(schema)
        if (type != null && type != "object") {
            problems += label(path) + " 应该是 " + type
            return problems
        }
        val properties = propertiesOf(schema)
        stringListOf(schema, "required", "必填").forEach { key ->
            val child = properties?.optJSONObject(key)
            val hasDefault = child?.let { it.has("default") || it.has("默认") } == true
            if (!value.has(key) && !hasDefault) problems += label(path + key) + " 是必填项"
        }
        properties?.keys()?.forEach { key ->
            val child = properties.optJSONObject(key) ?: return@forEach
            if (!value.has(key)) return@forEach
            problems += validateValue(child, value.opt(key), path + key + ".")
        }
        return problems
    }

    private fun validateValue(schema: JSONObject, value: Any?, path: String): List<String> {
        val problems = ArrayList<String>()
        val type = typeOf(schema)
        if (type != null && !matches(type, value)) {
            problems += label(path) + " 应该是 " + type + "，实际是 " + typeNameOf(value)
            return problems
        }
        val enumValues = schema.optJSONArray("enum") ?: schema.optJSONArray("枚举")
        if (enumValues != null) {
            val allowed = (0 until enumValues.length()).map { enumValues.opt(it) }
            if (allowed.none { it == value || it.toString() == value?.toString() }) {
                problems += label(path) + " 只能是 " + allowed.joinToString("/") + "，实际是 " + value
            }
        }
        when {
            value is JSONObject -> propertiesOf(schema)?.let { problems += validateObject(schema, value, path) }
            value is JSONArray -> {
                val items = schema.optJSONObject("items") ?: schema.optJSONObject("元素")
                if (items != null) {
                    for (i in 0 until value.length()) {
                        problems += validateValue(items, value.opt(i), path + "[" + i + "].")
                    }
                }
                numberBound(schema, "minItems", "最小个数")?.let { min ->
                    if (value.length() < min) problems += label(path) + " 至少 " + min.toInt() + " 项"
                }
                numberBound(schema, "maxItems", "最大个数")?.let { max ->
                    if (value.length() > max) problems += label(path) + " 最多 " + max.toInt() + " 项"
                }
            }
        }
        if (value is String) {
            numberBound(schema, "minLength", "最小长度")?.let { min ->
                if (value.length < min) problems += label(path) + " 至少 " + min.toInt() + " 个字符"
            }
            numberBound(schema, "maxLength", "最大长度")?.let { max ->
                if (value.length > max) problems += label(path) + " 最多 " + max.toInt() + " 个字符"
            }
        }
        if (value is Number) {
            numberBound(schema, "min", "最小值")?.let { min ->
                if (value.toDouble() < min) problems += label(path) + " 不能小于 " + min
            }
            numberBound(schema, "max", "最大值")?.let { max ->
                if (value.toDouble() > max) problems += label(path) + " 不能大于 " + max
            }
        }
        return problems
    }

    // ── 填默认值 ───────────────────────────────────────────────────────────

    private fun fillDefaults(schema: JSONObject, value: JSONObject) {
        val type = typeOf(schema)
        if (type != null && type != "object") return
        propertiesOf(schema)?.keys()?.forEach { key ->
            val child = propertiesOf(schema)?.optJSONObject(key) ?: return@forEach
            if (!value.has(key)) {
                val fallback = child.opt("default") ?: child.opt("默认")
                if (fallback != null && fallback != JSONObject.NULL) {
                    value.put(key, fallback)
                } else if (typeOf(child) == "object") {
                    value.put(key, JSONObject())
                } else {
                    return@forEach
                }
            }
            val current = value.opt(key)
            if (current is JSONObject) fillDefaults(child, current)
        }
    }

    // ── 小工具 ─────────────────────────────────────────────────────────────

    /** 中英键双语取值（沿用项目里 firstString 的风格）。 */
    private fun firstString(obj: JSONObject, vararg keys: String): String? {
        keys.forEach { key ->
            if (obj.has(key)) {
                val text = obj.optString(key, "")
                if (text.isNotEmpty()) return text
            }
        }
        return null
    }

    private fun typeOf(schema: JSONObject): String? {
        val raw = firstString(schema, "type", "类型") ?: return null
        return when (raw.trim().lowercase()) {
            "string", "字符串", "文本" -> "string"
            "number", "数字", "数值" -> "number"
            "integer", "int", "整数" -> "integer"
            "boolean", "bool", "布尔", "开关" -> "boolean"
            "object", "对象" -> "object"
            "array", "数组", "列表" -> "array"
            else -> null
        }
    }

    private fun matches(type: String, value: Any?): Boolean = when (type) {
        "string" -> value is String
        "number" -> value is Number
        "integer" -> value is Int || value is Long || (value is Number && value.toDouble() % 1.0 == 0.0)
        "boolean" -> value is Boolean
        "object" -> value is JSONObject
        "array" -> value is JSONArray
        else -> true
    }

    private fun typeNameOf(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "空缺"
        is String -> "字符串"
        is Number -> "数字"
        is Boolean -> "布尔"
        is JSONObject -> "对象"
        is JSONArray -> "数组"
        else -> value.javaClass.simpleName
    }

    private fun propertiesOf(schema: JSONObject): JSONObject? =
        schema.optJSONObject("properties") ?: schema.optJSONObject("属性")

    private fun numberBound(schema: JSONObject, key: String, cn: String): Double? {
        if (schema.has(key)) return schema.optDouble(key, Double.NaN).takeIf { !it.isNaN() }
        if (schema.has(cn)) return schema.optDouble(cn, Double.NaN).takeIf { !it.isNaN() }
        return null
    }

    private fun stringListOf(schema: JSONObject, key: String, cn: String): List<String> {
        val array = schema.optJSONArray(key) ?: schema.optJSONArray(cn) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf { text -> text.isNotBlank() } }
    }

    private fun label(path: String): String = if (path.isEmpty()) "配置" else "\"" + path.removeSuffix(".") + "\""

    companion object {
        fun of(json: JSONObject): BnmConfigSchema = BnmConfigSchema(json)

        fun parse(text: String?): BnmConfigSchema? =
            text?.takeIf { it.isNotBlank() }
                ?.let { runCatching { BnmConfigSchema(JSONObject(it)) }.getOrNull() }

        /**
         * 从一段 JSON（plugin.json / composition 行）里找配置模式：
         * `Config` / `config` / `schema` / `配置模式` 其中之一，值是对象或字符串（字符串当 JSON 解析）。
         */
        fun fromJson(obj: JSONObject?): BnmConfigSchema? {
            if (obj == null) return null
            listOf("Config", "config", "schema", "配置模式", "configSchema").forEach { key ->
                val value = obj.opt(key) ?: return@forEach
                when (value) {
                    is JSONObject -> return of(value)
                    is String -> parse(value)?.let { return it }
                }
            }
            return null
        }

        /** 从插件对象上找静态声明：`Config` / `schema` / `配置模式`（支持 object 与 companion object）。 */
        fun fromPlugin(plugin: Any): BnmConfigSchema? {
            if (plugin is JSONObject) return fromJson(plugin)
            val owner = plugin.javaClass
            val holders = ArrayList<Any?>()
            generateSequence(owner) { it.superclass }.forEach { type ->
                holders += null
                runCatching { type.getDeclaredField("Companion").get(null) }.getOrNull()?.let { holders += it }
            }
            holders.forEach { holder ->
                val type = holder?.javaClass ?: owner
                listOf("Config", "config", "schema", "配置模式").forEach { name ->
                    val field = runCatching { type.getDeclaredField(name) }.getOrNull() ?: return@forEach
                    field.isAccessible = true
                    val value = runCatching {
                        if (java.lang.reflect.Modifier.isStatic(field.modifiers)) field.get(null) else field.get(holder)
                    }.getOrNull()
                    when (value) {
                        is JSONObject -> return of(value)
                        is String -> parse(value)?.let { return it }
                    }
                }
            }
            return null
        }
    }
}
