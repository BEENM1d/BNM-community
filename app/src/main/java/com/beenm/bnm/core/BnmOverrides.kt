package com.beenm.bnm.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * 资源覆盖层：**不改 APK 也能换图标、换内置素材、换文案**。
 *
 * 目录（放进去就生效，删掉就回到随包版本）：
 *   BNM/资源/图片/<名字>.png|webp|jpg   → 覆盖代码里用的 drawable（按名字，如 bubble_icon、bnm_logo）
 *   BNM/资源/素材/<assets 相对路径>      → 覆盖 assets 里的文件（如 textures.zip、command_library_default.json、minecraft_sounds/note.bell.wav）
 *   BNM/资源/文案.json                  → {"键":"值"}，覆盖界面文案（我们自己的文本，见 BnmText）
 *
 * 说明：
 *   - 覆盖只影响"按名字走这一层"的东西；APK 里的 resources.arsc（主题、通知小图标、启动图标）仍随包。
 *   - 安全相关资源（assets 里的加密 payload）**故意不参与覆盖**。
 *   - 全部读写都在这里做，管理页直接调 describe() 展示当前生效的覆盖。
 */
object BnmOverridesImpl {

    private const val TAG = "BNM_Overrides"
    private const val ROOT = "BNM/资源"
    private const val DIR_IMAGE = "图片"
    private const val DIR_ASSET = "素材"
    private const val FILE_TEXT = "文案.json"

    private val imageCache = ConcurrentHashMap<String, Drawable>()
    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()
    private val textCache = ConcurrentHashMap<String, String>()
    @Volatile private var textLoaded = false

    /** 覆盖根目录（外置存储优先，没权限时退回 App 私有目录） */
    fun rootDir(context: Context): File {
        val external = File(Environment.getExternalStorageDirectory(), ROOT)
        return if (external.isDirectory || external.mkdirs()) external
        else File(context.getExternalFilesDir(null) ?: context.filesDir, ROOT)
    }

    fun imageDir(context: Context): File = File(rootDir(context), DIR_IMAGE)
    fun assetDir(context: Context): File = File(rootDir(context), DIR_ASSET)
    fun textFile(context: Context): File = File(rootDir(context), FILE_TEXT)

    /** 重载时清缓存（插件页/管理页的"重新加载"会调） */
    fun invalidate() {
        imageCache.clear()
        bitmapCache.clear()
        textCache.clear()
        textLoaded = false
    }

    // ── 图片 ────────────────────────────────────────────────────────────────

    private fun findImage(context: Context, name: String): File? {
        val dir = imageDir(context)
        if (!dir.isDirectory) return null
        for (ext in listOf("png", "webp", "jpg", "jpeg")) {
            val f = File(dir, name + "." + ext)
            if (f.isFile && f.length() > 0L) return f
        }
        return null
    }

    /** 覆盖图存在就用它，否则用随包 drawable */
    fun image(context: Context, name: String, fallbackRes: Int): Drawable? {
        imageCache[name]?.let { return it }
        val file = findImage(context, name)
        if (file != null) {
            bitmap(context, name)?.let { bmp ->
                val d = BitmapDrawable(context.resources, bmp)
                imageCache[name] = d
                Log.i(TAG, "使用外部覆盖图片：" + file.absolutePath)
                return d
            }
        }
        return runCatching { ContextCompat.getDrawable(context, fallbackRes) }.getOrNull()
    }

    /** 覆盖图 bitmap（没有覆盖时返回 null） */
    fun bitmap(context: Context, name: String): Bitmap? {
        bitmapCache[name]?.let { return it }
        val file = findImage(context, name) ?: return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }
            .getOrNull()
            ?.also { bitmapCache[name] = it }
    }

    /** 有没有覆盖图 */
    fun hasImage(context: Context, name: String): Boolean = findImage(context, name) != null

    /**
     * 按 drawable 资源 id 取图，带覆盖。
     * 覆盖文件名直接用资源的 entry 名（如 R.drawable.bnm_overlay_bct → BNM/资源/图片/bnm_overlay_bct.png），
     * 所以任何走这个助手的图标都能被外部文件替换。
     */
    fun imageByRes(context: Context, resId: Int): Drawable? {
        val name = runCatching { context.resources.getResourceEntryName(resId) }.getOrNull()
        if (name.isNullOrBlank()) {
            return runCatching { ContextCompat.getDrawable(context, resId) }.getOrNull()
        }
        return image(context, name, resId)
    }

    /**
     * 把一张外部图片（相册/文件）覆盖到某个图标名上，写进 BNM/资源/图片/<名字>.<ext>。
     * 返回写入的文件；失败返回 null（原因写日志）。
     */
    fun putImage(context: Context, name: String, source: java.io.InputStream, extension: String = "png"): File? {
        return runCatching {
            val dir = imageDir(context).apply { mkdirs() }
            val clean = name.trim().ifBlank { return null }
            val ext = extension.lowercase().let { if (it == "jpeg") "jpg" else it }.ifBlank { "png" }
            // 同一名字只留一个文件，避免 png/webp 同时存在导致不确定
            listOf("png", "webp", "jpg", "jpeg").forEach { e -> File(dir, clean + "." + e).delete() }
            val target = File(dir, clean + "." + ext)
            source.use { input -> target.outputStream().use { input.copyTo(it) } }
            invalidate()
            Log.i(TAG, "已写入图标覆盖：" + target.absolutePath + "（" + target.length() + "B）")
            target
        }.onFailure { Log.w(TAG, "写入图标覆盖失败：" + it.message, it) }.getOrNull()
    }

    /** 从相册/文件 Uri 覆盖图标 */
    fun putImageFromUri(context: Context, name: String, uri: android.net.Uri): File? {
        val resolver = context.contentResolver
        val ext = (resolver.getType(uri) ?: "image/png").substringAfterLast('/').let {
            if (it == "jpeg") "jpg" else it
        }
        val input = runCatching { resolver.openInputStream(uri) }.getOrNull() ?: return null
        return putImage(context, name, input, ext)
    }

    /** 还原某个图标（删掉覆盖文件） */
    fun clearImage(context: Context, name: String): Boolean {
        val dir = imageDir(context)
        var removed = false
        listOf("png", "webp", "jpg", "jpeg").forEach { e ->
            val f = File(dir, name + "." + e)
            if (f.isFile && f.delete()) removed = true
        }
        if (removed) {
            invalidate()
            Log.i(TAG, "已还原图标：" + name)
        }
        return removed
    }

    // ── assets 素材 ─────────────────────────────────────────────────────────

    /** assets 的相对路径 → 优先读 BNM/资源/素材 下的覆盖文件 */
    fun assetFile(context: Context, path: String): File? {
        val f = File(assetDir(context), path)
        return if (f.isFile && f.length() > 0L) f else null
    }

    /**
     * 打开 assets 文件（带覆盖）。覆盖不存在时读随包 assets；两边都没有返回 null。
     * 注意：加密 payload 之类的安全资源不要走这里。
     */
    fun asset(context: Context, path: String): InputStream? {
        assetFile(context, path)?.let { f ->
            Log.i(TAG, "使用外部覆盖素材：" + f.absolutePath)
            return runCatching { FileInputStream(f) as InputStream }.getOrNull()
        }
        return runCatching { context.assets.open(path) }.getOrNull()
    }

    /** 读 assets 文本（带覆盖），失败返回 null */
    fun assetText(context: Context, path: String): String? =
        asset(context, path)?.use { runCatching { it.bufferedReader(Charsets.UTF_8).readText() }.getOrNull() }

    /** 读 assets 字节（带覆盖），失败返回 null */
    fun assetBytes(context: Context, path: String): ByteArray? =
        asset(context, path)?.use { runCatching { it.readBytes() }.getOrNull() }

    // ── 文案 ────────────────────────────────────────────────────────────────

    private fun ensureText(context: Context) {
        if (textLoaded) return
        textLoaded = true
        val f = textFile(context)
        if (!f.isFile) return
        runCatching {
            val json = JSONObject(f.readText(Charsets.UTF_8))
            json.keys().forEach { key -> textCache[key] = json.optString(key) }
            Log.i(TAG, "已加载外部文案覆盖 " + textCache.size + " 条：" + f.absolutePath)
        }.onFailure { Log.w(TAG, "文案覆盖解析失败：" + it.message) }
    }

    /** 取文案：BNM/资源/文案.json 里有就用它，否则用 fallback */
    fun text(context: Context, key: String, fallback: String): String {
        ensureText(context)
        return textCache[key]?.takeIf { it.isNotBlank() } ?: fallback
    }

    /**
     * 按"屏幕上的原文"覆盖：文案.json 里写 {"插件管理":"我的控制台"} 就能全局改掉这句话，
     * 不需要知道代码里的逻辑键。逻辑键（如 plugins.title）与原文两种写法都支持。
     */
    fun textOf(context: Context, original: String?): String? {
        if (original.isNullOrEmpty()) return original
        ensureText(context)
        return textCache[original] ?: original
    }

    /** 同上，但保证非空（空原值 → ""）；用于 Text 这类必须非空的场景；同时记录"界面上出现过的文案" */
    fun textOr(context: Context, original: String?): String {
        if (!original.isNullOrBlank() && original.length <= 40) recordSeen(original)
        return textOf(context, original) ?: ""
    }

    // ── 界面里直接改文案 ────────────────────────────────────────────────────

    /** 界面上出现过的短文案（给管理页做"点一下就能改"的列表），最多留 400 条 */
    private val seenTexts = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    /** 文案有变化时通知界面刷新（管理页注册） */
    @Volatile
    var onTextsChanged: (() -> Unit)? = null

    fun recordSeen(text: String) {
        if (seenTexts.size >= 400) return
        seenTexts.add(text)
    }

    /** 按出现顺序返回（最近出现的排后面） */
    fun seenTextList(): List<String> = synchronized(seenTexts) { seenTexts.toList() }

    /** 写入一条文案覆盖（界面上直接改）；返回是否成功 */
    fun putText(context: Context, original: String, replacement: String): Boolean {
        return runCatching {
            val json = readTextJson(context)
            if (replacement.isBlank()) json.remove(original) else json.put(original, replacement)
            writeTextJson(context, json)
            invalidate()
            onTextsChanged?.invoke()
            Log.i(
                TAG,
                "已写入文案覆盖：" + original + " → " + replacement +
                    "（当前已记录界面文案 " + seenTexts.size + " 条，可在插件页「资源」里点改）"
            )
            true
        }.onFailure { Log.w(TAG, "写入文案覆盖失败：" + it.message) }.getOrDefault(false)
    }

    fun removeText(context: Context, original: String): Boolean = putText(context, original, "")

    private fun readTextJson(context: Context): JSONObject {
        val f = textFile(context)
        return runCatching { if (f.isFile) JSONObject(f.readText(Charsets.UTF_8)) else JSONObject() }
            .getOrElse { JSONObject() }
    }

    private fun writeTextJson(context: Context, json: JSONObject) {
        textFile(context).writeText(json.toString(2), Charsets.UTF_8)
    }

    /** 只在"确实配了覆盖"时返回覆盖值，否则返回 null —— 用于多级兜底（先逻辑键、再原文） */
    fun overrideOnly(context: Context, key: String?): String? {
        if (key.isNullOrEmpty()) return null
        ensureText(context)
        return textCache[key]?.takeIf { it.isNotBlank() }
    }

    // ── 管理页展示 ──────────────────────────────────────────────────────────

    /** 文案覆盖的条目（最多 limit 条，给管理页展示，方便确认 JSON 写对了） */
    fun textEntries(context: Context, limit: Int = 6): List<String> {
        ensureText(context)
        return textCache.entries.take(limit).map { it.key + " → " + it.value }
    }

    /** 当前检测到的覆盖（给管理页展示） */
    fun describe(context: Context): List<String> {
        val out = ArrayList<String>()
        val images = imageDir(context).listFiles { f -> f.isFile }?.sortedBy { it.name } ?: emptyList()
        images.forEach { out += "图片 · " + it.name + "（" + it.length() / 1024 + "KB）" }
        val assets = assetDir(context).listFiles { f -> f.isFile }?.sortedBy { it.name } ?: emptyList()
        assets.forEach { out += "素材 · " + it.name + "（" + it.length() / 1024 + "KB）" }
        val texts = textFile(context)
        if (texts.isFile) out += "文案 · " + texts.name + "（" + texts.length() / 1024 + "KB）"
        return out
    }
}

/**
 * 资源覆盖门面：资源读取走 `engine.assets`，图片/文案等仍委托默认实现。
 * 外部插件覆盖 `engine.assets` 后，所有走这里的素材读取立即跟着换。
 */
object BnmOverrides {
    private fun engine(): com.beenm.bnm.core.engines.BnmAssetEngine? =
        com.beenm.bnm.core.BnmHost.instanceOrNull()?.engines?.assetsOrNull()

    fun rootDir(context: Context): File = engine()?.rootDir(context) ?: BnmOverridesImpl.rootDir(context)
    fun imageDir(context: Context): File = BnmOverridesImpl.imageDir(context)
    fun assetDir(context: Context): File = BnmOverridesImpl.assetDir(context)
    fun textFile(context: Context): File = BnmOverridesImpl.textFile(context)

    fun invalidate() = BnmOverridesImpl.invalidate()

    fun image(context: Context, name: String, fallbackRes: Int): Drawable? =
        BnmOverridesImpl.image(context, name, fallbackRes)

    fun bitmap(context: Context, name: String): Bitmap? = BnmOverridesImpl.bitmap(context, name)
    fun hasImage(context: Context, name: String): Boolean = BnmOverridesImpl.hasImage(context, name)
    fun imageByRes(context: Context, resId: Int): Drawable? = BnmOverridesImpl.imageByRes(context, resId)

    fun putImage(context: Context, name: String, source: InputStream, extension: String = "png"): File? =
        BnmOverridesImpl.putImage(context, name, source, extension)

    fun putImageFromUri(context: Context, name: String, uri: android.net.Uri): File? =
        BnmOverridesImpl.putImageFromUri(context, name, uri)

    fun clearImage(context: Context, name: String): Boolean = BnmOverridesImpl.clearImage(context, name)

    fun assetFile(context: Context, path: String): File? =
        engine()?.resolve(context, path) ?: BnmOverridesImpl.assetFile(context, path)

    fun asset(context: Context, path: String): InputStream? =
        engine()?.open(context, path) ?: BnmOverridesImpl.asset(context, path)

    fun assetText(context: Context, path: String): String? =
        engine()?.readText(context, path) ?: BnmOverridesImpl.assetText(context, path)

    fun assetBytes(context: Context, path: String): ByteArray? =
        engine()?.readBytes(context, path) ?: BnmOverridesImpl.assetBytes(context, path)

    fun text(context: Context, key: String, fallback: String): String =
        BnmOverridesImpl.text(context, key, fallback)

    fun textOf(context: Context, original: String?): String? = BnmOverridesImpl.textOf(context, original)
    fun textOr(context: Context, original: String?): String = BnmOverridesImpl.textOr(context, original)
    fun recordSeen(text: String) = BnmOverridesImpl.recordSeen(text)
    fun seenTextList(): List<String> = BnmOverridesImpl.seenTextList()
    fun putText(context: Context, original: String, replacement: String): Boolean =
        BnmOverridesImpl.putText(context, original, replacement)
    fun removeText(context: Context, original: String): Boolean = BnmOverridesImpl.removeText(context, original)
    fun overrideOnly(context: Context, key: String?): String? = BnmOverridesImpl.overrideOnly(context, key)
    fun textEntries(context: Context, limit: Int = 6): List<String> = BnmOverridesImpl.textEntries(context, limit)
    fun describe(context: Context): List<String> = BnmOverridesImpl.describe(context)
}
