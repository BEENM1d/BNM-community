package com.beenm.bnm.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

/** 一条文字样式：颜色 / 加粗 / 字号缩放，都可以不写。 */
data class BnmTextStyle(
    val color: String? = null,
    val bold: Boolean? = null,
    val fontScale: Float? = null
) {
    val isEmpty: Boolean get() = color == null && bold == null && fontScale == null
}

/**
 * 文字样式覆盖层：**不改 APK 也能给界面上的字上色 / 加粗**。
 *
 * key 就是屏幕上的原话（和 `BNM/资源/文案.json` 同一套思路），例如：
 * ```
 * { "插件更新": { "颜色": "#E53935", "加粗": true } }
 * ```
 * 两个来源，插件优先：
 *   1. 插件贡献：`plugin.json` 的 `贡献.文字样式`（或插件目录里的 `文字样式.json`）
 *   2. 用户文件：`BNM/资源/文字样式.json`
 *
 * 匹配是**全局按原话**的：写 "插件更新"，所有显示"插件更新"的地方都会变
 * （设置里的入口、页面标题…）。插件停用/卸载后自动恢复原样。
 */
object BnmTextStyles {
    const val FILE_NAME = "文字样式.json"

    private val pluginRules = LinkedHashMap<String, Map<String, BnmTextStyle>>()
    @Volatile private var fileRules: Map<String, BnmTextStyle>? = null

    /**
     * Compose 可观察的版本号：插件装上/卸载、文件重读后会变，
     * 正在显示的界面会自动重绘（不需要重启）。
     */
    var revision by mutableStateOf(0)
        private set

    // ── 注册（插件用；卸载时 revoke 回去） ──────────────────────────────────

    fun provide(sourceId: String, rules: Map<String, BnmTextStyle>) {
        if (rules.isEmpty()) return
        synchronized(pluginRules) { pluginRules[sourceId] = rules }
        revision++
    }

    fun revoke(sourceId: String) {
        val removed = synchronized(pluginRules) { pluginRules.remove(sourceId) != null }
        if (removed) revision++
    }

    /** 清文件层缓存（改了 资源/文字样式.json 之后调）。 */
    fun invalidate() {
        fileRules = null
        revision++
    }

    fun pluginRuleCount(): Int = synchronized(pluginRules) { pluginRules.values.sumOf { it.size } }

    // ── 查询 ────────────────────────────────────────────────────────────────

    /** 命中就用，没命中返回 null（调用方继续用原来的样式）。 */
    fun styleFor(context: Context?, text: String): BnmTextStyle? {
        val key = text.trim()
        if (key.isEmpty()) return null
        synchronized(pluginRules) {
            pluginRules.values.reversed().forEach { rules -> rules[key]?.let { return it } }
        }
        return fileRules(context)?.get(key)
    }

    fun colorArgb(context: Context?, text: String): Int? =
        parseColor(styleFor(context, text)?.color)

    fun boldOf(context: Context?, text: String): Boolean? = styleFor(context, text)?.bold

    fun fontScaleOf(context: Context?, text: String): Float? = styleFor(context, text)?.fontScale

    /** `#RRGGBB` / `#AARRGGBB` / 6~8 位十六进制；写错返回 null（当没写）。 */
    fun parseColor(raw: String?): Int? {
        val value = raw?.trim()?.removePrefix("#") ?: return null
        if (value.length != 6 && value.length != 8) return null
        if (!value.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        val number = runCatching { value.toLong(16) }.getOrNull() ?: return null
        return if (value.length == 6) {
            (0xFF000000L or number).toInt()
        } else {
            number.toInt()
        }
    }

    // ── 解析 ────────────────────────────────────────────────────────────────

    /**
     * 解析样式表：值可以直接写颜色字符串，也可以写对象。
     * ```
     * { "插件更新": "#E53935",
     *   "在线插件": { "颜色": "#E53935", "加粗": true, "字号": 1.2 } }
     * ```
     * 也接受外面再包一层 `{ "文字样式": { ... } }`。
     */
    fun parseRules(json: JSONObject): Map<String, BnmTextStyle> {
        val source = firstObject(json, "文字样式", "styles", "rules", "textStyles") ?: json
        val out = LinkedHashMap<String, BnmTextStyle>()
        source.keys().forEach { rawKey ->
            val key = rawKey.trim()
            if (key.isEmpty()) return@forEach
            val style = parseStyle(source.opt(rawKey)) ?: return@forEach
            if (!style.isEmpty) out[key] = style
        }
        return out
    }

    private fun parseStyle(value: Any?): BnmTextStyle? = when (value) {
        is String -> BnmTextStyle(color = value)
        is JSONObject -> BnmTextStyle(
            color = firstString(value, "颜色", "color", "文字颜色", "textColor"),
            bold = firstBoolean(value, "加粗", "bold", "粗体"),
            fontScale = firstDouble(value, "字号", "缩放", "fontScale", "scale")?.toFloat()
        )
        else -> null
    }

    // ── 文件层（BNM/资源/文字样式.json） ────────────────────────────────────

    private fun fileRules(context: Context?): Map<String, BnmTextStyle> {
        fileRules?.let { return it }
        val loaded = if (context == null) {
            emptyMap()
        } else {
            runCatching {
                val file = File(BnmOverrides.rootDir(context), FILE_NAME)
                if (!file.isFile) emptyMap()
                else parseRules(JSONObject(file.readText(Charsets.UTF_8)))
            }.getOrDefault(emptyMap())
        }
        fileRules = loaded
        return loaded
    }

    private fun firstObject(obj: JSONObject, vararg keys: String): JSONObject? {
        keys.forEach { key -> obj.optJSONObject(key)?.let { return it } }
        return null
    }

    private fun firstString(obj: JSONObject, vararg keys: String): String? {
        keys.forEach { key ->
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.optString(key, "").trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    private fun firstBoolean(obj: JSONObject, vararg keys: String): Boolean? {
        keys.forEach { key ->
            if (obj.has(key) && !obj.isNull(key)) {
                return when (val raw = obj.opt(key)) {
                    is Boolean -> raw
                    is String -> raw.trim().lowercase().let { it == "true" || it == "1" || it == "是" || it == "开" }
                    else -> null
                }
            }
        }
        return null
    }

    private fun firstDouble(obj: JSONObject, vararg keys: String): Double? {
        keys.forEach { key ->
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.optDouble(key, Double.NaN)
                if (!value.isNaN()) return value
            }
        }
        return null
    }
}
