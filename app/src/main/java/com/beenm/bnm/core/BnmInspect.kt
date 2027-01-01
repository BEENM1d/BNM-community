package com.beenm.bnm.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Cordis Inspect 机制。
 *
 * 这里只有"双平台 Provider 清单 + 只读查询 + 输入/输出 schema 校验"三件事；
 * 具体暴露哪些运行时信息（Config / Service / Event / Tool / Slots / Theme …）全部由插件贡献。
 *
 * 对标 dsh：
 *  - Host 与 Client 各自拥有独立 provider 目录，清单项带 `platform`；
 *  - 两个平台允许使用相同 provider id（例如各自的 Service / Event），查询按 platform 路由；
 *  - method 必须声明 `name / description / inputSchema / outputSchema`；
 *  - 查询只做只读数据投影，不调用业务方法、不修改运行时；
 *  - 插件卸载 / 热重载时，[BnmRegistry] 会按 provider 一次性撤销，不留半截。
 */
class BnmInspectMethodContribution(
    val name: String,
    val description: String,
    val inputSchema: JSONObject = emptyObjectSchema(),
    val outputSchema: JSONObject = anyJsonSchema(),
    val query: (Any?) -> Any?
) {
    init {
        require(name.isNotBlank()) { "inspect method name 不能为空" }
        require(description.isNotBlank()) { "inspect method $name 需要 description" }
    }
}

class BnmInspectProviderContribution(
    val id: String,
    val description: String,
    val methods: List<BnmInspectMethodContribution>
) {
    init {
        require(id.isNotBlank()) { "inspect provider id 不能为空" }
        require(description.isNotBlank()) { "inspect provider $id 需要 description" }
        val names = HashSet<String>()
        methods.forEach { method ->
            require(names.add(method.name)) { "inspect provider $id 重复声明 method ${method.name}" }
        }
    }
}

/**
 * 宿主提供的只读检查表；插件通过服务 key [SERVICE_KEY] 取用。
 *
 * Host provider 与 Client provider 分开存放，清单顺序固定为 Host 后 Client（对齐 dsh）；
 * 两个来源都可以随所属插件卸载而实时消失。
 */
class BnmInspectRegistry(
    private val hostProviderSource: () -> List<BnmInspectProviderContribution>,
    private val clientProviderSource: () -> List<BnmInspectProviderContribution>
) {
    /** 兼容只有 Host provider 的旧调用点与单测。 */
    constructor(providerSource: () -> List<BnmInspectProviderContribution>) :
        this(providerSource, { emptyList() })

    fun providers(): List<JSONObject> =
        source(PLATFORM_HOST).map { view(it, PLATFORM_HOST) } +
            source(PLATFORM_CLIENT).map { view(it, PLATFORM_CLIENT) }

    fun list(): JSONArray = JSONArray().apply { providers().forEach { put(it) } }

    /** 按平台取一个 provider 的公开视图。 */
    fun provider(platform: String, id: String): JSONObject? {
        val normalized = normalizePlatform(platform)
        return source(normalized).firstOrNull { it.id == id }?.let { view(it, normalized) }
    }

    /** 兼容旧调用：同名时返回 Host 的那一项。 */
    fun provider(id: String): JSONObject? =
        providers().firstOrNull { it.optString("id") == id }

    /**
     * 执行一次只读查询。
     *
     * [input] 允许 JSONObject / JSONArray / 字符串 / 数字 / 布尔 / null；
     * 省略输入时按空对象校验。返回值和输入一样必须是 JSON 可表达的数据。
     */
    fun query(
        platform: String,
        providerId: String,
        methodName: String,
        input: Any? = null
    ): Any {
        val normalizedPlatform = normalizePlatform(platform)
        val platformLabel = platformLabel(normalizedPlatform)
        val provider = source(normalizedPlatform).firstOrNull { it.id == providerId }
            ?: throw IllegalArgumentException("$platformLabel inspect provider \"$providerId\" 未注册")
        val method = provider.methods.firstOrNull { it.name == methodName }
            ?: throw IllegalArgumentException("inspect provider \"$providerId\" 没有 method \"$methodName\"")

        val normalizedInput = normalize(input ?: JSONObject(), "input")
        validateSchema(method.inputSchema, normalizedInput, "input")
        val data = method.query(normalizedInput)
            ?: throw IllegalStateException("$platformLabel inspect $providerId.$methodName 返回了 null")
        val normalizedOutput = normalize(data, "output")
            ?: throw IllegalStateException("$platformLabel inspect $providerId.$methodName 返回了非 JSON 值")
        validateSchema(method.outputSchema, normalizedOutput, "output")
        return normalizedOutput
    }

    private fun source(platform: String): List<BnmInspectProviderContribution> = when (platform) {
        PLATFORM_HOST -> hostProviderSource()
        PLATFORM_CLIENT -> clientProviderSource()
        else -> emptyList()
    }

    private fun normalizePlatform(platform: String): String = when (platform) {
        PLATFORM_HOST, PLATFORM_CLIENT -> platform
        else -> throw IllegalArgumentException(
            "未知 inspect platform \"$platform\"；只支持 \"$PLATFORM_HOST\" 或 \"$PLATFORM_CLIENT\""
        )
    }

    private fun platformLabel(platform: String): String = when (platform) {
        PLATFORM_CLIENT -> "Client"
        else -> "Host"
    }

    private fun view(provider: BnmInspectProviderContribution, platform: String): JSONObject = JSONObject().apply {
        put("platform", platform)
        put("id", provider.id)
        put("description", provider.description)
        put("methods", JSONArray().apply {
            provider.methods.forEach { method ->
                put(JSONObject().apply {
                    put("name", method.name)
                    put("description", method.description)
                    put("inputSchema", JSONObject(method.inputSchema.toString()))
                    put("outputSchema", JSONObject(method.outputSchema.toString()))
                })
            }
        })
    }

    companion object {
        const val SERVICE_KEY = "bnm.inspect"
        const val PLATFORM_HOST = "host"
        const val PLATFORM_CLIENT = "client"

        fun emptyObjectSchema(): JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject())
            .put("additionalProperties", false)

        fun anyJsonSchema(): JSONObject = JSONObject()
            .put("description", "JSON data owned by this inspect provider.")
    }
}

private fun emptyObjectSchema(): JSONObject = BnmInspectRegistry.emptyObjectSchema()

private fun anyJsonSchema(): JSONObject = BnmInspectRegistry.anyJsonSchema()

/** 把插件返回的 Map / Collection 也收成 JSON，再交给 schema 校验。 */
private fun normalize(value: Any?, path: String): Any? = when (value) {
    null, JSONObject.NULL -> null
    is JSONObject -> JSONObject().apply {
        value.keys().forEach { key ->
            // 不能用 opt() 判断：显式 null 与“字段不存在”在 JSON 里必须区分。
            put(key, normalize(value.opt(key), "$path.$key") ?: JSONObject.NULL)
        }
    }
    is JSONArray -> JSONArray().apply {
        for (index in 0 until value.length()) {
            put(normalize(value.opt(index), "$path[$index]") ?: JSONObject.NULL)
        }
    }
    is Map<*, *> -> JSONObject().apply {
        value.forEach { (key, item) ->
            val name = key?.toString() ?: throw IllegalArgumentException("$path 含空 key")
            put(name, normalize(item, "$path.$name") ?: JSONObject.NULL)
        }
    }
    is Iterable<*> -> JSONArray().apply {
        value.forEachIndexed { index, item ->
            put(normalize(item, "$path[$index]") ?: JSONObject.NULL)
        }
    }
    is Array<*> -> JSONArray().apply {
        value.forEachIndexed { index, item ->
            put(normalize(item, "$path[$index]") ?: JSONObject.NULL)
        }
    }
    is String, is Boolean, is Number -> value
    else -> throw IllegalArgumentException("$path 不是 JSON 值：${value.javaClass.name}")
}

/**
 * 轻量 JSON Schema 校验（只覆盖 inspect 声明会用到的关键字）。
 * 不执行 default / format / 自定义 validator；遇到 `$ref` 明确拒绝，避免假装校验过。
 */
private fun validateSchema(schema: JSONObject, value: Any?, path: String) {
    if (schema.has("\$ref")) throw IllegalArgumentException("$path schema 使用了暂不支持的 \$ref")

    schema.optJSONArray("allOf")?.let { list ->
        for (index in 0 until list.length()) {
            validateSchema(list.optJSONObject(index) ?: continue, value, path)
        }
    }
    schema.optJSONArray("anyOf")?.let { list ->
        val passed = (0 until list.length()).any { index ->
            val child = list.optJSONObject(index) ?: return@any false
            runCatching { validateSchema(child, value, path) }.isSuccess
        }
        if (!passed) throw IllegalArgumentException("$path 不满足 anyOf")
    }
    schema.optJSONArray("oneOf")?.let { list ->
        val passed = (0 until list.length()).count { index ->
            val child = list.optJSONObject(index) ?: return@count false
            runCatching { validateSchema(child, value, path) }.isSuccess
        }
        if (passed != 1) throw IllegalArgumentException("$path 必须恰好满足 oneOf 的一项")
    }

    schema.opt("const")?.let { expected ->
        if (!jsonEquals(expected, value)) throw IllegalArgumentException("$path 必须等于 ${jsonText(expected)}")
    }
    schema.optJSONArray("enum")?.let { values ->
        val matched = (0 until values.length()).any { jsonEquals(values.opt(it), value) }
        if (!matched) throw IllegalArgumentException("$path 不在 enum 允许值内")
    }

    val type = schema.opt("type")
    if (type != null && type != JSONObject.NULL && !matchesType(type, value)) {
        throw IllegalArgumentException("$path 类型应为 ${jsonText(type)}，实际是 ${jsonType(value)}")
    }
    if (isJsonNull(value)) return

    when (value) {
        is JSONObject -> validateObject(schema, value, path)
        is JSONArray -> validateArray(schema, value, path)
        is String -> validateString(schema, value, path)
        is Number -> validateNumber(schema, value, path)
    }
}

private fun validateObject(schema: JSONObject, value: JSONObject, path: String) {
    val properties = schema.optJSONObject("properties") ?: JSONObject()
    schema.optJSONArray("required")?.let { required ->
        for (index in 0 until required.length()) {
            val key = required.optString(index)
            if (key.isNotBlank() && !value.has(key)) {
                throw IllegalArgumentException("$path 缺少必填字段 $key")
            }
        }
    }
    value.keys().forEach { key ->
        val child = properties.optJSONObject(key)
        if (child != null) {
            validateSchema(child, value.opt(key), "$path.$key")
            return@forEach
        }
        when (val extra = schema.opt("additionalProperties")) {
            false -> throw IllegalArgumentException("$path 不允许字段 $key")
            is JSONObject -> validateSchema(extra, value.opt(key), "$path.$key")
        }
    }
}

private fun validateArray(schema: JSONObject, value: JSONArray, path: String) {
    val items = schema.optJSONObject("items") ?: return
    for (index in 0 until value.length()) {
        validateSchema(items, value.opt(index), "$path[$index]")
    }
}

private fun validateString(schema: JSONObject, value: String, path: String) {
    schema.optInt("minLength", -1).takeIf { it >= 0 }?.let { min ->
        if (value.length < min) throw IllegalArgumentException("$path 长度不能小于 $min")
    }
    schema.optInt("maxLength", -1).takeIf { it >= 0 }?.let { max ->
        if (value.length > max) throw IllegalArgumentException("$path 长度不能大于 $max")
    }
    schema.optString("pattern", "").takeIf { it.isNotBlank() }?.let { pattern ->
        if (!runCatching { Regex(pattern).matches(value) }.getOrDefault(false)) {
            throw IllegalArgumentException("$path 不匹配 pattern")
        }
    }
}

private fun validateNumber(schema: JSONObject, value: Number, path: String) {
    val number = value.toDouble()
    schema.optDouble("minimum", Double.NEGATIVE_INFINITY).takeUnless { it.isNaN() }?.let { min ->
        if (number < min) throw IllegalArgumentException("$path 不能小于 $min")
    }
    schema.optDouble("maximum", Double.POSITIVE_INFINITY).takeUnless { it.isNaN() }?.let { max ->
        if (number > max) throw IllegalArgumentException("$path 不能大于 $max")
    }
}

private fun matchesType(type: Any, value: Any?): Boolean {
    val names = when (type) {
        is JSONArray -> (0 until type.length()).map { type.optString(it) }
        else -> listOf(type.toString())
    }
    return names.any { name ->
        when (name) {
            "null" -> isJsonNull(value)
            "object" -> value is JSONObject
            "array" -> value is JSONArray
            "string" -> value is String
            "boolean" -> value is Boolean
            "number" -> value is Number
            "integer" -> value is Number && value.toDouble() % 1.0 == 0.0
            else -> true
        }
    }
}

private fun jsonType(value: Any?): String = when (value) {
    null, JSONObject.NULL -> "null"
    is JSONObject -> "object"
    is JSONArray -> "array"
    is String -> "string"
    is Boolean -> "boolean"
    is Number -> if (value.toDouble() % 1.0 == 0.0) "integer" else "number"
    else -> value.javaClass.simpleName
}

private fun isJsonNull(value: Any?): Boolean = value == null || value == JSONObject.NULL

private fun jsonEquals(left: Any?, right: Any?): Boolean = when {
    left == null || left == JSONObject.NULL -> right == null || right == JSONObject.NULL
    left is Number && right is Number -> left.toDouble() == right.toDouble()
    left is JSONObject && right is JSONObject -> left.length() == right.length() &&
        left.keys().asSequence().all { key ->
            right.has(key) && jsonEquals(left.opt(key), right.opt(key))
        }
    left is JSONArray && right is JSONArray -> left.length() == right.length() &&
        (0 until left.length()).all { index -> jsonEquals(left.opt(index), right.opt(index)) }
    else -> left == right
}

private fun jsonText(value: Any?): String = when (value) {
    null, JSONObject.NULL -> "null"
    else -> value.toString()
}
