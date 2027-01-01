package com.beenm.bnm.core.kernel

import org.json.JSONArray
import org.json.JSONObject

/**
 * Profile（对标 dsh 的 `$DSH_HOME/profiles/<name>`）：只回答"叠哪些 bundle、按什么顺序"。
 *
 * BNM 的等价物：`BNM/组合/<名字>.json`。字段语义与 dsh 逐条对齐：
 *   - `bundles` / `组合包`：bundle 列表（**按列表顺序**叠层，等价 `dsh.profile.bundles`）
 *   - `patch` / `补丁`：profile 自己的 patch 层（等价 profile 的 `cordis.patch.yml`）
 * dsh 的 profile 装在 `package.json` 的 `dsh.profile` 里，所以这里也认
 * `{ "bnm": { "profile": { … } } }` / `{ "dsh": { "profile": { … } } }` 两种包一层写法。
 */
data class BnmProfile(
    val name: String,
    val bundles: List<String> = emptyList(),
    val patch: String? = null,
    val raw: JSONObject = JSONObject()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("bundles", JSONArray(bundles))
        patch?.let { put("patch", it) }
    }
}

object BnmProfiles {

    /** dsh 默认 profile 名（我们默认就叫「默认」）。 */
    const val DEFAULT_NAME = "默认"

    /** 从一段 JSON 解析 profile；空 / 坏了就退回"只有默认名、没有 bundle"。 */
    fun parse(text: String?, fallbackName: String = DEFAULT_NAME): BnmProfile {
        val root = text?.takeIf { it.isNotBlank() }
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: return BnmProfile(fallbackName)
        return fromJson(root, fallbackName)
    }

    fun fromJson(root: JSONObject, fallbackName: String = DEFAULT_NAME): BnmProfile {
        val body = profileBody(root) ?: root
        val name = firstString(body, "name", "名字", "名称").ifBlank { fallbackName }
        val bundles = firstArray(body, "bundles", "组合包", "插件包")
            ?.let { array -> (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotBlank() } } }
            .orEmpty()
        val patch = firstString(body, "patch", "补丁").takeIf { it.isNotBlank() }
        return BnmProfile(name, bundles, patch, root)
    }

    /** 兼容 `{ bnm: { profile: … } }` / `{ dsh: { profile: … } }` / 顶层直接写。 */
    fun profileBody(root: JSONObject): JSONObject? {
        listOf("bnm", "dsh", "profile", "组合").forEach { key ->
            val wrapper = root.optJSONObject(key) ?: return@forEach
            wrapper.optJSONObject("profile")?.let { return it }
            if (key == "profile") return wrapper
            return wrapper
        }
        return null
    }

    private fun firstString(obj: JSONObject, vararg keys: String): String {
        keys.forEach { key -> if (obj.has(key)) return obj.optString(key, "") }
        return ""
    }

    private fun firstArray(obj: JSONObject, vararg keys: String): JSONArray? {
        keys.forEach { key -> obj.optJSONArray(key)?.let { return it } }
        return null
    }
}

/**
 * bundle 包内路径校验（对标 dsh 的 `dsh.bundle.patch` 声明路径）。
 *
 * dsh 因为没校验这个路径出过路径遍历漏洞（能读到包目录之外的任意文件），
 * 所以这里把规则写死：**只允许包目录内的相对路径** ——
 * 绝对路径、盘符、`..` 段、以及解析后逃出包目录的路径一律拒绝。
 */
object BnmBundlePath {

    fun isSafeRelative(declared: String?): Boolean {
        val text = declared?.trim().orEmpty()
        if (text.isEmpty()) return false
        if (text.startsWith("/") || text.startsWith("\\")) return false
        if (Regex("^[A-Za-z]:[/\\\\]").containsMatchIn(text)) return false
        val normalized = text.replace('\\', '/')
        if (normalized.split('/').any { it == ".." }) return false
        return true
    }

    /** 解析到包目录内的绝对文件；不安全或逃逸时返回 null。 */
    fun resolve(packageDir: java.io.File, declared: String?): java.io.File? {
        if (!isSafeRelative(declared)) return null
        val target = java.io.File(packageDir, declared!!.trim())
        val root = runCatching { packageDir.canonicalFile }.getOrNull() ?: return null
        val file = runCatching { target.canonicalFile }.getOrNull() ?: return null
        val rootPath = root.path.trimEnd(java.io.File.separatorChar)
        if (file.path != rootPath && !file.path.startsWith(rootPath + java.io.File.separator)) return null
        return file
    }
}
