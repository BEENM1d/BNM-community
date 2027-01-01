// AUTO-MIGRATED CANDIDATE. Source of truth stays in src/main/java.
package com.beenm.bnm.plugins.overlayengine

import com.beenm.bnm.plugins.overlayengine.commandLibraryLoader

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import com.beenm.bnm.core.BnmOverrides
import com.beenm.bnm.R
import com.beenm.bnm.plugins.data.BnmCommandSources

open class CommandLibraryStorage {
    private val TAG = "BNM_CmdLibDiag"
    private val DEFAULT_ASSET = "command_library_default.json"
    private val LIB_DIR_NAME = "BNM/命令库"
    private val README_FILE_NAME = "说明.txt"
    private val README_VERSION = 2
    private val META_SCHEMA_VERSION = 2
    private val META_KEY_EFFECTIVE_SOURCE_STAMP = "effectiveSourceStamp"

    enum class LibraryFile(
        val fileName: String,
        val rootKey: String?
    ) {
        COMMANDS("命令.json", "命令"),
        ENUMS("枚举.json", "枚举"),
        SELECTORS("选择器.json", "选择器"),
        EXECUTE("执行语法.json", "执行语法"),
        CONFIG("配置.json", "配置"),
        META("元数据.json", null),
        EFFECTIVE("合并结果.json", null)
    }

    data class MergeResult(
        val success: Boolean,
        val error: String? = null
    )

    private val EFFECTIVE_SOURCE_FILES = listOf(
        LibraryFile.COMMANDS,
        LibraryFile.ENUMS,
        LibraryFile.SELECTORS,
        LibraryFile.EXECUTE,
        LibraryFile.CONFIG
    )

    open fun hasStoragePermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    open fun getStorageDirPath(context: Context): String {
        return libDir(context).absolutePath
    }

    open fun isWatchedLibraryFileName(fileName: String?): Boolean {
        val normalized = fileName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
        if (normalized.isBlank()) return false
        if (!normalized.endsWith(".json", ignoreCase = true)) return false
        return LibraryFile.entries.any { it.fileName.equals(normalized, ignoreCase = true) }
    }

    open fun loadEffectiveLibrary(context: Context): CommandLibrary {
        // 命令库来源改为插件注册表驱动：内置资产 + 各插件贡献的命令库增量
        val library = com.beenm.bnm.plugins.data.BnmCommandSources.effectiveLibrary(context, DEFAULT_ASSET)
        Log.i(
            TAG,
            "loadEffectiveLibrary source=plugin_registry commands=${library.commands.size} enums=${library.enums.size} selectors=${library.selectors.size}"
        )
        return library
    }

    open fun ensureEffectiveFresh(context: Context): Boolean {
        if (!hasStoragePermission(context)) return false
        initializeIfNeededWithoutMerge(context)
        val currentStamp = sourceSectionsStamp(context)
        val metaObj = parseObject(readText(context, LibraryFile.META) ?: "{}") ?: JSONObject()
        val savedStamp = metaObj.optString(META_KEY_EFFECTIVE_SOURCE_STAMP, "")
        val effectiveExists = file(context, LibraryFile.EFFECTIVE).exists()
        if (effectiveExists && savedStamp.equals(currentStamp, ignoreCase = true)) {
            return false
        }
        val mergeResult = mergeAndWriteEffective(context)
        if (!mergeResult.success) {
            Log.w(
                TAG,
                "ensureEffectiveFresh merge_failed reason=${mergeResult.error ?: "unknown"}"
            )
            return false
        }
        return true
    }

    open fun initializeIfNeeded(context: Context) {
        if (!hasStoragePermission(context)) return
        val dir = libDir(context)
        if (!dir.exists()) dir.mkdirs()
        ensureReadmeFile(context, forceUpdate = true)
        val defaultRoot = JSONObject(readDefaultAssetText(context))
        val defaultFingerprint = defaultAssetFingerprint(defaultRoot)
        val needBootstrap = listOf(
            LibraryFile.COMMANDS,
            LibraryFile.ENUMS,
            LibraryFile.SELECTORS,
            LibraryFile.EXECUTE,
            LibraryFile.CONFIG,
            LibraryFile.META
        ).any { file(context, it).exists().not() }
        if (!needBootstrap) {
            val synced = syncBundledDefaultsIntoLocal(context, defaultRoot, defaultFingerprint)
            if (synced || file(context, LibraryFile.EFFECTIVE).exists().not()) {
                mergeAndWriteEffective(context)
            }
            return
        }

        writeText(
            context,
            LibraryFile.COMMANDS,
            firstObject(defaultRoot, "commands", "命令", "指令")?.toString(2) ?: "{}"
        )
        writeText(
            context,
            LibraryFile.ENUMS,
            firstObject(defaultRoot, "enums", "枚举")?.toString(2) ?: "{}"
        )
        writeText(
            context,
            LibraryFile.SELECTORS,
            firstObject(defaultRoot, "selectors", "选择器")?.toString(2) ?: "{}"
        )
        writeText(
            context,
            LibraryFile.EXECUTE,
            firstObject(defaultRoot, "executeSyntax", "执行语法", "execute语法")?.toString(2) ?: "{}"
        )
        writeText(
            context,
            LibraryFile.CONFIG,
            firstObject(defaultRoot, "config", "配置", "补全配置")?.toString(2) ?: "{}"
        )
        writeText(
            context,
            LibraryFile.META,
            JSONObject()
                .put("schemaVersion", META_SCHEMA_VERSION)
                .put("defaultFingerprint", defaultFingerprint)
                .put("readmeVersion", README_VERSION)
                .put("source", "default")
                .toString(2)
        )
        mergeAndWriteEffective(context)
    }

    open fun readSectionText(context: Context, section: LibraryFile): String {
        if (!hasStoragePermission(context)) return "{}"
        initializeIfNeeded(context)
        return readText(context, section) ?: "{}"
    }

    open fun writeSectionText(context: Context, section: LibraryFile, text: String): String? {
        if (!hasStoragePermission(context)) return "请先授予存储权限"
        initializeIfNeeded(context)
        val validateError = validateObjectText(text)
        if (validateError != null) return validateError
        writeText(context, section, pretty(text))
        if (section == LibraryFile.EFFECTIVE) return null
        val mergeResult = mergeAndWriteEffective(context)
        return mergeResult.error
    }

    open fun writeCoreSections(
        context: Context,
        commandsJson: String,
        enumsJson: String,
        selectorsJson: String,
        executeJson: String,
        configJson: String = "{}"
    ): MergeResult {
        if (!hasStoragePermission(context)) return MergeResult(false, "请先授予存储权限")
        initializeIfNeeded(context)
        val validateCommands = validateObjectText(commandsJson)
        if (validateCommands != null) return MergeResult(false, "${LibraryFile.COMMANDS.fileName}: $validateCommands")
        val validateEnums = validateObjectText(enumsJson)
        if (validateEnums != null) return MergeResult(false, "${LibraryFile.ENUMS.fileName}: $validateEnums")
        val validateSelectors = validateObjectText(selectorsJson)
        if (validateSelectors != null) return MergeResult(false, "${LibraryFile.SELECTORS.fileName}: $validateSelectors")
        val validateExecute = validateObjectText(executeJson)
        if (validateExecute != null) return MergeResult(false, "${LibraryFile.EXECUTE.fileName}: $validateExecute")
        val validateConfig = validateObjectText(configJson)
        if (validateConfig != null) return MergeResult(false, "${LibraryFile.CONFIG.fileName}: $validateConfig")

        writeText(context, LibraryFile.COMMANDS, pretty(commandsJson))
        writeText(context, LibraryFile.ENUMS, pretty(enumsJson))
        writeText(context, LibraryFile.SELECTORS, pretty(selectorsJson))
        writeText(context, LibraryFile.EXECUTE, pretty(executeJson))
        writeText(context, LibraryFile.CONFIG, pretty(configJson))
        return mergeAndWriteEffective(context)
    }

    open fun readEffectiveText(context: Context): String {
        return readDefaultAssetText(context)
    }

    open fun mergeAndWriteEffective(context: Context): MergeResult {
        if (!hasStoragePermission(context)) return MergeResult(false, "请先授予存储权限")
        initializeIfNeededWithoutMerge(context)
        val defaultRoot = JSONObject(readDefaultAssetText(context))
        val defaultFingerprint = defaultAssetFingerprint(defaultRoot)
        syncBundledDefaultsIntoLocal(context, defaultRoot, defaultFingerprint)
        val commandsText = readText(context, LibraryFile.COMMANDS) ?: "{}"
        val enumsText = readText(context, LibraryFile.ENUMS) ?: "{}"
        val selectorsText = readText(context, LibraryFile.SELECTORS) ?: "{}"
        val executeText = readText(context, LibraryFile.EXECUTE) ?: "{}"
        val configText = readText(context, LibraryFile.CONFIG) ?: "{}"
        val metaText = readText(context, LibraryFile.META) ?: "{}"

        val commandsObj = parseObject(commandsText) ?: return MergeResult(false, "${LibraryFile.COMMANDS.fileName} 不是有效 JSON 对象")
        val enumsObj = parseObject(enumsText) ?: return MergeResult(false, "${LibraryFile.ENUMS.fileName} 不是有效 JSON 对象")
        val selectorsObj = parseObject(selectorsText) ?: return MergeResult(false, "${LibraryFile.SELECTORS.fileName} 不是有效 JSON 对象")
        val executeObj = parseObject(executeText) ?: return MergeResult(false, "${LibraryFile.EXECUTE.fileName} 不是有效 JSON 对象")
        val configObj = parseObject(configText) ?: return MergeResult(false, "${LibraryFile.CONFIG.fileName} 不是有效 JSON 对象")
        val metaObj = parseObject(metaText) ?: JSONObject()

        val root = JSONObject()
            .put("命令", commandsObj)
            .put("枚举", enumsObj)
            .put("选择器", selectorsObj)
            .put("执行语法", executeObj)
            .put("配置", configObj)

        runCatching { commandLibraryLoader.loadFromJsonText(root.toString()) }
            .onFailure { return MergeResult(false, it.message ?: "合并后校验失败") }

        writeText(context, LibraryFile.EFFECTIVE, root.toString(2))
        writeText(
            context,
            LibraryFile.META,
            metaObj
                .put("updatedAt", System.currentTimeMillis())
                .put(META_KEY_EFFECTIVE_SOURCE_STAMP, sourceSectionsStamp(context))
                .toString(2)
        )
        return MergeResult(true)
    }

    open fun importSingleSection(context: Context, section: LibraryFile, text: String): MergeResult {
        if (!hasStoragePermission(context)) return MergeResult(false, "请先授予存储权限")
        if (section == LibraryFile.EFFECTIVE) {
            val root = parseObject(text) ?: return MergeResult(false, "${LibraryFile.EFFECTIVE.fileName} 不是有效 JSON 对象")
            val commands = firstObject(root, "commands", "命令", "指令") ?: JSONObject()
            val enums = firstObject(root, "enums", "枚举") ?: JSONObject()
            val selectors = firstObject(root, "selectors", "选择器") ?: JSONObject()
            val execute = firstObject(root, "executeSyntax", "执行语法", "execute语法") ?: JSONObject()
            val config = firstObject(root, "config", "配置", "补全配置") ?: JSONObject()
            writeText(context, LibraryFile.COMMANDS, commands.toString(2))
            writeText(context, LibraryFile.ENUMS, enums.toString(2))
            writeText(context, LibraryFile.SELECTORS, selectors.toString(2))
            writeText(context, LibraryFile.EXECUTE, execute.toString(2))
            writeText(context, LibraryFile.CONFIG, config.toString(2))
        } else {
            val validateError = validateObjectText(text)
            if (validateError != null) return MergeResult(false, validateError)
            writeText(context, section, pretty(text))
        }
        return mergeAndWriteEffective(context)
    }

    open fun exportSingleSection(context: Context, section: LibraryFile): String {
        val root = JSONObject(readDefaultAssetText(context))
        return when (section) {
            LibraryFile.COMMANDS -> firstObject(root, "commands", "命令", "指令")?.toString(2) ?: "{}"
            LibraryFile.ENUMS -> firstObject(root, "enums", "枚举")?.toString(2) ?: "{}"
            LibraryFile.SELECTORS -> firstObject(root, "selectors", "选择器")?.toString(2) ?: "{}"
            LibraryFile.EXECUTE -> firstObject(root, "executeSyntax", "执行语法", "execute语法")?.toString(2) ?: "{}"
            LibraryFile.CONFIG -> firstObject(root, "config", "配置", "补全配置")?.toString(2) ?: "{}"
            LibraryFile.META -> JSONObject().put("source", "bundled_asset").toString(2)
            LibraryFile.EFFECTIVE -> root.toString(2)
        }
    }

    open fun importZip(context: Context, inputStream: InputStream): MergeResult {
        if (!hasStoragePermission(context)) return MergeResult(false, "请先授予存储权限")
        initializeIfNeeded(context)
        val incoming = linkedMapOf<LibraryFile, String>()
        val aliasByName = mapOf(
            "commands.json" to LibraryFile.COMMANDS,
            "enums.json" to LibraryFile.ENUMS,
            "selectors.json" to LibraryFile.SELECTORS,
            "execute.json" to LibraryFile.EXECUTE,
            "config.json" to LibraryFile.CONFIG,
            "meta.json" to LibraryFile.META,
            "effective.json" to LibraryFile.EFFECTIVE
        )
        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val match = LibraryFile.entries.firstOrNull { it.fileName.equals(entry.name, ignoreCase = true) }
                    ?: aliasByName[entry.name.lowercase()]
                    ?: continue
                val text = zis.bufferedReader().use { it.readText() }
                incoming[match] = text
            }
        }
        if (incoming.isEmpty()) return MergeResult(false, "ZIP 中未找到可识别的命令库文件")

        incoming.forEach { (section, text) ->
            val err = validateObjectText(text)
            if (err != null) return MergeResult(false, "${section.fileName}: $err")
            writeText(context, section, pretty(text))
        }

        if (incoming.containsKey(LibraryFile.EFFECTIVE)) {
            return importSingleSection(
                context,
                LibraryFile.EFFECTIVE,
                incoming[LibraryFile.EFFECTIVE].orEmpty()
            )
        }
        return mergeAndWriteEffective(context)
    }

    open fun exportZip(context: Context, outputStream: OutputStream, includeEffective: Boolean): String? {
        if (!hasStoragePermission(context)) return "请先授予存储权限"
        initializeIfNeeded(context)
        val mergeResult = mergeAndWriteEffective(context)
        if (!mergeResult.success) return mergeResult.error

        return runCatching {
            ZipOutputStream(outputStream).use { zos ->
                val files = buildList {
                    add(LibraryFile.COMMANDS)
                    add(LibraryFile.ENUMS)
                    add(LibraryFile.SELECTORS)
                    add(LibraryFile.EXECUTE)
                    add(LibraryFile.CONFIG)
                    add(LibraryFile.META)
                    if (includeEffective) add(LibraryFile.EFFECTIVE)
                }
                files.forEach { section ->
                    val content = readSectionText(context, section)
                    zos.putNextEntry(ZipEntry(section.fileName))
                    zos.write(content.toByteArray())
                    zos.closeEntry()
                }
                zos.putNextEntry(ZipEntry(README_FILE_NAME))
                zos.write(readmeText(context).toByteArray())
                zos.closeEntry()
            }
            null
        }.getOrElse { it.message ?: "ZIP 导出失败" }
    }

    open fun resetToDefault(context: Context): MergeResult {
        if (!hasStoragePermission(context)) return MergeResult(false, "请先授予存储权限")
        val dir = libDir(context)
        if (dir.exists()) dir.deleteRecursively()
        initializeIfNeeded(context)
        return mergeAndWriteEffective(context)
    }

    private fun initializeIfNeededWithoutMerge(context: Context) {
        if (!hasStoragePermission(context)) return
        val dir = libDir(context)
        if (!dir.exists()) dir.mkdirs()
        ensureReadmeFile(context, forceUpdate = true)
        val mustFiles = listOf(
            LibraryFile.COMMANDS,
            LibraryFile.ENUMS,
            LibraryFile.SELECTORS,
            LibraryFile.EXECUTE,
            LibraryFile.CONFIG,
            LibraryFile.META
        )
        if (mustFiles.any { file(context, it).exists().not() }) {
            val defaultRoot = JSONObject(readDefaultAssetText(context))
            val defaultFingerprint = defaultAssetFingerprint(defaultRoot)
            writeText(context, LibraryFile.COMMANDS, firstObject(defaultRoot, "commands", "命令", "指令")?.toString(2) ?: "{}")
            writeText(context, LibraryFile.ENUMS, firstObject(defaultRoot, "enums", "枚举")?.toString(2) ?: "{}")
            writeText(context, LibraryFile.SELECTORS, firstObject(defaultRoot, "selectors", "选择器")?.toString(2) ?: "{}")
            writeText(context, LibraryFile.EXECUTE, firstObject(defaultRoot, "executeSyntax", "执行语法", "execute语法")?.toString(2) ?: "{}")
            writeText(context, LibraryFile.CONFIG, firstObject(defaultRoot, "config", "配置", "补全配置")?.toString(2) ?: "{}")
            writeText(
                context,
                LibraryFile.META,
                JSONObject()
                    .put("schemaVersion", META_SCHEMA_VERSION)
                    .put("defaultFingerprint", defaultFingerprint)
                    .put("readmeVersion", README_VERSION)
                    .toString(2)
            )
        }
    }

    private fun syncBundledDefaultsIntoLocal(
        context: Context,
        defaultRoot: JSONObject,
        defaultFingerprint: String
    ): Boolean {
        val meta = parseObject(readText(context, LibraryFile.META) ?: "{}") ?: JSONObject()
        val lastFingerprint = meta.optString("defaultFingerprint", "")
        if (lastFingerprint.equals(defaultFingerprint, ignoreCase = true)) {
            val needMetaTouch =
                meta.optInt("schemaVersion", 0) < META_SCHEMA_VERSION ||
                    meta.optInt("readmeVersion", 0) < README_VERSION
            if (needMetaTouch) {
                meta.put("schemaVersion", META_SCHEMA_VERSION)
                meta.put("readmeVersion", README_VERSION)
                writeText(context, LibraryFile.META, meta.toString(2))
            }
            return false
        }

        var changed = false
        val sections = listOf(
            Triple(LibraryFile.COMMANDS, firstObject(defaultRoot, "commands", "命令", "指令") ?: JSONObject(), "命令"),
            Triple(LibraryFile.ENUMS, firstObject(defaultRoot, "enums", "枚举") ?: JSONObject(), "枚举"),
            Triple(LibraryFile.SELECTORS, firstObject(defaultRoot, "selectors", "选择器") ?: JSONObject(), "选择器"),
            Triple(LibraryFile.EXECUTE, firstObject(defaultRoot, "executeSyntax", "执行语法", "execute语法") ?: JSONObject(), "执行语法"),
            Triple(LibraryFile.CONFIG, firstObject(defaultRoot, "config", "配置", "补全配置") ?: JSONObject(), "配置")
        )

        sections.forEach { (section, defaults, metaName) ->
            val localText = readText(context, section) ?: "{}"
            val defaultText = defaults.toString(2)
            if (localText != defaultText) {
                writeText(context, section, defaultText)
                meta.put("syncReset_$metaName", "default_overwrite_on_fingerprint_change")
                changed = true
            }
        }

        meta.put("schemaVersion", META_SCHEMA_VERSION)
        meta.put("defaultFingerprint", defaultFingerprint)
        meta.put("readmeVersion", README_VERSION)
        meta.put("defaultSyncedAt", System.currentTimeMillis())
        writeText(context, LibraryFile.META, meta.toString(2))
        return changed
    }

    private fun mergeMissingKeys(local: JSONObject, defaults: JSONObject): Boolean {
        var changed = false
        defaults.keys().forEach { key ->
            val defaultValue = defaults.opt(key)
            if (!local.has(key)) {
                local.put(key, deepCopyJsonValue(defaultValue))
                changed = true
                return@forEach
            }
            val localValue = local.opt(key)
            if (localValue is JSONObject && defaultValue is JSONObject) {
                if (mergeMissingKeys(localValue, defaultValue)) {
                    changed = true
                }
            } else if (localValue is JSONArray && defaultValue is JSONArray) {
                if (mergeMissingArray(localValue, defaultValue)) {
                    changed = true
                }
            }
        }
        return changed
    }

    private fun mergeMissingArray(local: JSONArray, defaults: JSONArray): Boolean {
        var changed = false
        for (i in 0 until defaults.length()) {
            val defaultValue = defaults.opt(i)
            if (i >= local.length()) {
                local.put(deepCopyJsonValue(defaultValue))
                changed = true
                continue
            }
            val localValue = local.opt(i)
            if (localValue is JSONObject && defaultValue is JSONObject) {
                if (mergeMissingKeys(localValue, defaultValue)) {
                    changed = true
                }
            } else if (localValue is JSONArray && defaultValue is JSONArray) {
                if (mergeMissingArray(localValue, defaultValue)) {
                    changed = true
                }
            }
        }
        return changed
    }

    private fun jsonObjectDeepEquals(left: JSONObject, right: JSONObject): Boolean {
        val leftKeys = left.keys().asSequence().toSet()
        val rightKeys = right.keys().asSequence().toSet()
        if (leftKeys != rightKeys) return false
        return leftKeys.all { key ->
            jsonValueDeepEquals(left.opt(key), right.opt(key))
        }
    }

    private fun jsonArrayDeepEquals(left: JSONArray, right: JSONArray): Boolean {
        if (left.length() != right.length()) return false
        for (i in 0 until left.length()) {
            if (!jsonValueDeepEquals(left.opt(i), right.opt(i))) return false
        }
        return true
    }

    private fun jsonValueDeepEquals(left: Any?, right: Any?): Boolean {
        if (left === right) return true
        if (left == JSONObject.NULL || right == JSONObject.NULL) {
            return left == JSONObject.NULL && right == JSONObject.NULL
        }
        return when {
            left is JSONObject && right is JSONObject -> jsonObjectDeepEquals(left, right)
            left is JSONArray && right is JSONArray -> jsonArrayDeepEquals(left, right)
            else -> left == right
        }
    }

    private fun deepCopyJsonValue(value: Any?): Any? {
        return when (value) {
            null -> JSONObject.NULL
            is JSONObject -> JSONObject(value.toString())
            is JSONArray -> JSONArray(value.toString())
            else -> value
        }
    }

    private fun validateObjectText(text: String): String? {
        return runCatching { JSONObject(text) }.exceptionOrNull()?.message
    }

    private fun parseObject(text: String): JSONObject? {
        return runCatching { JSONObject(text) }.getOrNull()
    }

    private fun readDefaultAssetText(context: Context): String {
        return BnmOverrides.assetText(context, DEFAULT_ASSET) ?: throw java.io.FileNotFoundException(DEFAULT_ASSET)
    }

    private fun defaultAssetFingerprint(defaultRoot: JSONObject): String {
        return sha256Hex(defaultRoot.toString().toByteArray(Charsets.UTF_8))
    }

    private fun sourceSectionsStamp(context: Context): String {
        val payload = buildString {
            EFFECTIVE_SOURCE_FILES.forEach { section ->
                val f = file(context, section)
                append(section.fileName)
                append(':')
                append(f.length())
                append(':')
                append(f.lastModified())
                append(';')
            }
        }
        return sha256Hex(payload.toByteArray(Charsets.UTF_8))
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { b -> "%02x".format(b) }
    }

    private fun libDir(context: Context): File {
        val externalRoot = Environment.getExternalStorageDirectory()
        return File(externalRoot, LIB_DIR_NAME)
    }

    private fun file(context: Context, section: LibraryFile): File {
        return File(libDir(context), section.fileName)
    }

    private fun readText(context: Context, section: LibraryFile): String? {
        val file = file(context, section)
        if (!file.exists()) return null
        return runCatching { file.readText() }.getOrNull()
    }

    private fun writeText(context: Context, section: LibraryFile, text: String) {
        val file = file(context, section)
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        file.writeText(text)
    }

    private fun pretty(raw: String): String {
        return runCatching { JSONObject(raw).toString(2) }.getOrElse { raw }
    }

    private fun readmeFile(context: Context): File {
        return File(libDir(context), README_FILE_NAME)
    }

    private fun ensureReadmeFile(context: Context, forceUpdate: Boolean = false) {
        val readme = readmeFile(context)
        val parent = readme.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val target = defaultReadmeText()
        if (!readme.exists()) {
            readme.writeText(target)
            return
        }
        if (forceUpdate) {
            val current = runCatching { readme.readText() }.getOrNull()
            if (current != target) {
                readme.writeText(target)
            }
        }
    }

    private fun readmeText(context: Context): String {
        val readme = readmeFile(context)
        if (!readme.exists()) return defaultReadmeText()
        return runCatching { readme.readText() }.getOrElse { defaultReadmeText() }
    }

    private fun defaultReadmeText(): String {
        return """
BNM 命令库目录说明
=================

目录用途
--------
本目录用于存放“命令补全数据”。应用启动悬浮窗后，会读取这里的 JSON 来决定补全内容和校验规则。
如果你用 MT 管理器修改文件，正常情况下保存后悬浮窗会自动热更新。
如果当时悬浮窗没开，或者刚改完权限/服务状态不稳定，再手动执行“重载/应用”即可。

文件总览
--------
1. 命令.json
   作用：定义每条命令的描述、模式、参数。
   被谁使用：CommandLibraryStorage 合并后由 CommandLibraryLoader 解析，最终由 CommandCompletionEngine 补全。
2. 枚举.json
   作用：提供可选值词库（如方块ID、物品ID、效果ID）。
   被谁使用：参数类型是 enum/string/status 时用于候选建议。
3. 选择器.json
   作用：定义选择器参数键（如 type/tag/name）及其行为（是否支持反向、关联枚举）。
   被谁使用：selector 参数补全。
4. 执行语法.json
   作用：定义 execute 语法关键字（修饰词、维度、锚点、条件等）。
   被谁使用：execute 专项补全流程。
5. 配置.json
   作用：定义补全行为开关（最大候选数、坐标符号、自动空格等）和 ID 查询分组（idQuery）。
   被谁使用：CommandCompletionEngine 运行时配置。
6. 元数据.json
   作用：记录版本与更新时间等管理信息。
   被谁使用：存储层内部管理。
7. 合并结果.json
   作用：运行时最终读取的合并文件（由前 5 个核心文件拼装而成）。
   被谁使用：加载命令库的入口文件。

整体逻辑
--------
1. 应用初始化时，若目录或文件缺失，会自动从内置默认数据生成各 JSON。
2. 应用升级后会自动对比“安装包默认 JSON”和“本地 JSON”：
   只要安装包默认命令库发生变化，命令.json / 枚举.json / 选择器.json / 执行语法.json / 配置.json 会整体覆盖为安装包最新版。
   也就是说，这 5 个文件以安装包内置数据为准，不再保留旧值。
3. 你修改 命令.json / 枚举.json / 选择器.json / 执行语法.json / 配置.json 后：
   存储层会重新合并，生成 合并结果.json。
4. 悬浮窗正在运行时，检测到这些 JSON 保存完成后，会自动重新加载本地命令库。
5. 悬浮窗补全引擎读取合并结果进行补全。
6. 若 JSON 结构错误，会提示哪个文件校验失败。

配置.json 新增能力示例
--------------------
{
  "selectorSmartSpace": true,
  "idQuery": {
    "enabled": true,
    "showValueDescription": true,
    "groups": [
      { "key": "item", "label": "物品ID", "enum": "item" },
      { "key": "slot_id", "label": "槽位ID", "enum": "cmd_replaceitem_entity_slot" },
      { "key": "effect", "label": "药水效果ID", "enum": "effect" }
    ]
  }
}

说明：
1. groups[].enum 对应 枚举.json 中的任意枚举名。
2. 你可以自己新增分组（例如 block/entity），查询窗会自动读取。
3. selectorSmartSpace=true 时，选择器补全会“智能空格”：
   选 @a 不会立刻加空格，选 @a[ 也不会立刻加空格；只有表达式完整时才自动补空格。
4. 选择器里即使先写了 选择器.json 里还没定义的键（例如 scores=...），补全也不会直接卡死；
   但如果你想让它显示中文说明、结构字段提示，还是应该把这个键补到 选择器.json 里。

命令.json 结构示例（最小可用）
---------------------------
{
  "tp_test": {
    "描述": "测试传送",
    "模式": {
      "tp_test_default": {
        "描述": "传送目标到坐标",
        "参数": [
          { "类型": "selector", "名称": "目标" },
          { "类型": "relative", "名称": "x" },
          { "类型": "relative", "名称": "y" },
          { "类型": "relative", "名称": "z" }
        ]
      }
    }
  }
}

参数“类型”说明
-------------
plain: 固定字面量（例如 run）
enum: 枚举值，需配合 列表/list
string: 普通字符串，可配合 建议/suggestion
selector: 目标选择器（@a @p @e 等）
command: 命令名
subcommand: 子命令
status: 状态类参数（通常根据主体映射）
relative: 相对坐标
position: 坐标
uint: 无符号整数
int: 整数
float: 浮点数
text: 文本
rawjson/json/nbt: 对应结构文本
json编辑器: 可选，给 rawjson/json 参数提供模板、片段、校验开关
custom: 自定义正则匹配

json编辑器 示例
--------------
{
  "类型": "rawjson",
  "名称": "rawjson",
  "json编辑器": {
    "模板": "[{\"text\":\"你好\"}]",
    "校验JSON": true,
    "片段": [
      { "显示": "文本片段", "值": "{\"text\":\"文本\"}" },
      { "显示": "颜色片段", "值": "{\"text\":\"彩色\",\"color\":\"gold\"}" }
    ]
  }
}

hasitem 选择器参数示例
---------------------
选择器.json:
{
  "hasitem": {
    "名称": "携带物品过滤",
    "字段建议": {
      "item": "item",
      "location": "selector_hasitem_location",
      "slot": "selector_hasitem_slot",
      "quantity": "selector_hasitem_quantity",
      "data": "selector_hasitem_data"
    }
  }
}

枚举.json:
{
  "selector_hasitem": {
    "{item=minecraft:stick}": "携带木棍",
    "{item=minecraft:diamond,quantity=1..}": "至少1个钻石",
    "{item=minecraft:totem_of_undying,location=slot.weapon.mainhand}": "主手图腾"
  },
  "selector_hasitem_location": {
    "slot.weapon.mainhand": "主手",
    "slot.hotbar": "快捷栏",
    "slot.inventory": "背包"
  },
  "selector_hasitem_slot": {
    "0..8": "快捷栏范围",
    "0..26": "背包范围"
  },
  "selector_hasitem_quantity": {
    "1..": "至少 1 个",
    "..64": "最多 64 个"
  },
  "selector_hasitem_data": {
    "0": "data=0",
    "1": "data=1"
  }
}

用法示例:
@a[hasitem={item=minecraft:stick}]

字段说明（Bedrock 常见）:
1. item: 物品 ID（如 minecraft:stick）
2. quantity: 数量范围（如 1..、..64、5）
3. data: 旧物品数据值（整型）
4. location: 物品槽位组（如 slot.inventory / slot.hotbar / slot.weapon.mainhand）
5. slot: 槽位下标或范围（如 0、0..8）

常见编辑建议
-----------
1. 先改 命令.json，保存后先看自动热更新结果；没生效再点“保存并应用”。
2. 新增 enum 参数时，先在 枚举.json 增加对应列表。
3. 新增 selector 键时，在 选择器.json 定义键名与提示来源。
4. execute 行为调整优先改 执行语法.json 与 配置.json。
5. 大改前先导出 ZIP 备份。

推荐扩展方式（小白版）
--------------------
核心原则：先改 JSON，不要先改 Kotlin。

如果你想自己加一个新命令，按下面做就行：
1. 先在 命令.json 里复制一个最像的命令，改命令名、描述、参数。
2. 参数里如果要固定字面量，用 plain。
   例：load / save / delete / run。
3. 参数里如果要给候选列表，用 enum + 列表。
   例：rotation 绑定到 cmd_structure_rotation。
4. 参数里如果只是让用户自己输，就用 string 或 text。
5. 保存后先看是否已自动生效；若没有，再回应用点“保存并应用”。

如果你想改 execute 这类“有专项语法流”的命令：
1. 先改 执行语法.json 里的关键字、条件、维度、锚点。
2. 再改 配置.json -> 文案，补齐提示词。
3. 命令面板里看到的说明文字、空态提示、历史标题，也优先改 配置.json -> 文案。
3. 不要去 Kotlin 里写死某个具体命令名。
   Kotlin 只负责“按 JSON 规则解释”，不负责“偷偷塞一条命令”。

仓库开发时怎么做
----------------
仓库里有一个给默认命令库打补丁的文件：
scripts/command_library_overrides.json

用途：
1. 当官方生成结果不准，或者你想追加本地扩展时，把改动写进这个 JSON。
2. scripts/rebuild_netease_command_library.js 和 scripts/fix_command_completeness.js 会自动合并它。
3. 这样做的好处是：规则都在 JSON，后面别人直接改 JSON 就能扩展，不需要看懂补全代码。

例子 1：给 execute 增加 score 条件
--------------------------------
改 执行语法.json：
{
  "条件": ["entity", "block", "blocks", "score"],
  "分数比较运算符": ["<", "<=", "=", ">=", ">"],
  "语法规则": {
    "条件分数关键字": "score",
    "条件分数范围关键字": "matches"
  }
}

例子 2：给 structure 加一个 load 模式
----------------------------------
改 命令.json：
{
  "structure": {
    "模式": {
      "structure_load_demo": {
        "描述": "加载结构示例",
        "参数": [
          { "类型": "plain", "名称": "load" },
          { "类型": "string", "名称": "name", "建议": "结构ID" },
          { "类型": "relative", "名称": "to" },
          { "类型": "enum", "列表": "cmd_structure_rotation", "名称": "rotation", "可选": true }
        ]
      }
    }
  }
}

你只要记住一句话：
----------------
命令长什么样，优先让 JSON 说了算；代码只做通用解析和补全流程。

例子 3：改命令面板里的提示文案
----------------------------
改 配置.json：
{
  "文案": {
    "overlay.candidate.open_json_editor": {
      "zh": "打开 JSON 编辑器",
      "en": "Open JSON editor"
    },
    "overlay.candidate.history_empty": {
      "zh": "暂无历史命令",
      "en": "No command history yet"
    },
    "overlay.candidate.history_clear_all": {
      "zh": "全部删除历史",
      "en": "Clear all history"
    },
    "overlay.candidate.no_completion_fallback": {
      "zh": "请输入：下一段参数",
      "en": "Please input: next argument"
    }
  }
}
        """.trimIndent()
    }

    private fun firstObject(obj: JSONObject, vararg keys: String): JSONObject? {
        keys.forEach { key ->
            val value = obj.opt(key)
            if (value is JSONObject) return value
        }
        return null
    }
}


@Volatile
var commandLibraryStorage = CommandLibraryStorage()
