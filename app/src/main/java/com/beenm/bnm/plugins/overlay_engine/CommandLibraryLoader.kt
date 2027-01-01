// AUTO-MIGRATED CANDIDATE. Source of truth stays in src/main/java.
package com.beenm.bnm.plugins.overlayengine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import com.beenm.bnm.core.BnmOverrides

open class CommandLibraryLoader {
    open fun loadFromAssets(context: Context, fileName: String): CommandLibrary {
        val jsonText = BnmOverrides.assetText(context, fileName) ?: throw java.io.FileNotFoundException(fileName)
        return loadFromJsonText(jsonText)
    }

    open fun loadFromJsonText(jsonText: String): CommandLibrary {
        val root = JSONObject(jsonText)
        return CommandLibrary(
            commands = parseCommands(firstObject(root, "commands", "命令", "指令") ?: JSONObject()),
            enums = parseEnums(firstObject(root, "enums", "枚举") ?: JSONObject()),
            selectors = parseSelectors(firstObject(root, "selectors", "选择器") ?: JSONObject()),
            executeSyntax = parseExecuteSyntax(firstObject(root, "executeSyntax", "执行语法", "execute语法") ?: JSONObject()),
            config = parseConfig(firstObject(root, "config", "配置", "补全配置") ?: JSONObject())
        )
    }

    private fun parseCommands(commandsObj: JSONObject): Map<String, CommandDefinition> {
        val map = linkedMapOf<String, CommandDefinition>()
        val commandNames = commandsObj.keys().asSequence().toSet()
        commandsObj.keys().forEach { commandName ->
            if (shouldDropOldSuffixCommand(commandName, commandNames)) return@forEach
            val item = commandsObj.optJSONObject(commandName) ?: JSONObject()
            val commandDescriptionZh = firstDisplayString(item, "描述", "descriptionZh", "description_zh")
            val commandDescriptionEn = firstDisplayString(item, "description", "描述英文", "descriptionEn", "description_en")
            val commandDescription = commandDescriptionZh
                .ifBlank { commandDescriptionEn }
                .ifBlank { commandName }
            val commandHelpZh = firstDisplayString(item, "帮助", "helpZh", "help_zh")
            val commandHelpEn = firstDisplayString(item, "help", "帮助英文", "helpEn", "help_en")
            val commandHelp = commandHelpZh.ifBlank { commandHelpEn }.ifBlank { null }
            val patternsObj = firstObject(item, "patterns", "模式") ?: JSONObject()
            val patterns = linkedMapOf<String, CommandPattern>()
            patternsObj.keys().forEach { patternName ->
                val p = patternsObj.optJSONObject(patternName) ?: JSONObject()
                val patternDescriptionZh = firstDisplayString(p, "描述", "descriptionZh", "description_zh")
                    .ifBlank { commandDescriptionZh }
                val patternDescriptionEn = firstDisplayString(p, "description", "描述英文", "descriptionEn", "description_en")
                    .ifBlank { commandDescriptionEn }
                val patternDescription = patternDescriptionZh
                    .ifBlank { patternDescriptionEn }
                    .ifBlank { commandDescription }
                val paramsArray = firstArray(p, "params", "参数") ?: JSONArray()
                val params = mutableListOf<CommandParam>()
                for (i in 0 until paramsArray.length()) {
                    val paramObj = paramsArray.optJSONObject(i) ?: JSONObject()
                    params += CommandParam(
                        type = normalizeParamType(firstString(paramObj, "type", "类型").ifBlank { "string" }),
                        name = firstString(paramObj, "name", "名称").ifBlank { "参数" },
                        prompt = firstDisplayString(paramObj, "prompt", "提示").ifBlank { null },
                        description = firstDisplayString(paramObj, "description", "描述").ifBlank { null },
                        optional = firstBoolean(paramObj, "optional", "可选"),
                        canIgnore = firstBoolean(paramObj, "canIgnore", "可忽略"),
                        repeat = firstBoolean(paramObj, "repeat", "可重复"),
                        list = firstString(paramObj, "list", "列表").ifBlank { null },
                        suggestion = firstString(paramObj, "suggestion", "建议").ifBlank { null },
                        subject = firstString(paramObj, "subject", "主体").ifBlank { null },
                        mainCommand = firstString(paramObj, "mainCommand", "主命令").ifBlank { null },
                        inputRegex = firstString(paramObj, "input", "输入", "输入正则").ifBlank { null },
                        finishRegex = firstString(paramObj, "finish", "完成", "完成正则").ifBlank { null },
                        jsonEditor = parseJsonEditorSpec(
                            firstObject(
                                paramObj,
                                "jsonEditor",
                                "json编辑器",
                                "json编辑"
                            )
                        )
                    )
                }
                patterns[patternName] = CommandPattern(
                    name = patternName,
                    description = patternDescription,
                    descriptionZh = patternDescriptionZh.ifBlank { null },
                    descriptionEn = patternDescriptionEn.ifBlank { null },
                    params = params
                )
            }
            map[commandName] = CommandDefinition(
                description = commandDescription,
                help = commandHelp,
                descriptionZh = commandDescriptionZh.ifBlank { null },
                descriptionEn = commandDescriptionEn.ifBlank { null },
                helpZh = commandHelpZh.ifBlank { null },
                helpEn = commandHelpEn.ifBlank { null },
                alias = firstString(item, "alias", "别名").ifBlank { null },
                patterns = patterns
            )
        }
        return map
    }

    internal open fun shouldDropOldSuffixCommand(commandName: String, allNames: Set<String>): Boolean {
        val trimmed = commandName.trim()
        if (trimmed.isBlank()) return false
        val normalized = trimmed.lowercase()
        val baseName = when {
            normalized.endsWith("_old") -> trimmed.dropLast(4)
            normalized.endsWith("old") -> trimmed.dropLast(3)
            else -> return false
        }.trimEnd('_')
        if (baseName.isBlank()) return false
        return allNames.any { it.equals(baseName, ignoreCase = true) }
    }

    private fun parseEnums(enumsObj: JSONObject): Map<String, Map<String, String>> {
        val result = linkedMapOf<String, Map<String, String>>()
        enumsObj.keys().forEach { enumName ->
            val value = enumsObj.opt(enumName)
            val parsed = when (value) {
                is JSONArray -> {
                    val map = linkedMapOf<String, String>()
                    for (i in 0 until value.length()) {
                        val key = value.optString(i)
                        if (key.isNotBlank()) map[key] = ""
                    }
                    map
                }

                is JSONObject -> {
                    val map = linkedMapOf<String, String>()
                    value.keys().forEach { key ->
                        map[key] = normalizeDisplayText(value.optString(key))
                    }
                    map
                }

                else -> emptyMap()
            }
            result[enumName] = parsed
        }
        return result
    }

    private fun parseSelectors(selectorsObj: JSONObject): Map<String, SelectorDefinition> {
        val result = linkedMapOf<String, SelectorDefinition>()
        selectorsObj.keys().forEach { selectorName ->
            val item = selectorsObj.optJSONObject(selectorName) ?: JSONObject()
            result[selectorName] = SelectorDefinition(
                name = firstDisplayString(item, "name", "名称").ifBlank { selectorName },
                suggestion = firstDisplayString(item, "suggestion", "建议").ifBlank { null },
                hasInverted = firstBoolean(item, "hasInverted", "支持反向"),
                fieldSuggestions = parseSelectorFieldSuggestions(
                    firstObject(item, "fieldSuggestions", "字段建议", "字段枚举")
                )
            )
        }
        return result
    }

    private fun parseSelectorFieldSuggestions(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val out = linkedMapOf<String, String>()
        obj.keys().forEach { rawField ->
            val field = rawField.trim()
            val enumName = obj.optString(rawField).trim()
            if (field.isBlank() || enumName.isBlank()) return@forEach
            out[field] = enumName
        }
        return out
    }

    private fun parseExecuteSyntax(obj: JSONObject): ExecuteSyntax {
        fun readStringList(fallback: List<String>, vararg keys: String): List<String> {
            val array = firstArray(obj, *keys) ?: return fallback
            val out = mutableListOf<String>()
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim()
                if (value.isNotBlank()) out += value
            }
            return if (out.isEmpty()) fallback else out
        }

        val grammar = parseExecuteGrammar(
            obj = firstObject(obj, "grammar", "语法规则"),
            fallback = ExecuteSyntax().grammar
        )
        return ExecuteSyntax(
            modifiers = readStringList(ExecuteSyntax().modifiers, "modifiers", "修饰词"),
            dimensions = readStringList(ExecuteSyntax().dimensions, "dimensions", "维度"),
            anchors = readStringList(ExecuteSyntax().anchors, "anchors", "锚点"),
            alignAxes = readStringList(ExecuteSyntax().alignAxes, "alignAxes", "对齐轴"),
            conditions = readStringList(ExecuteSyntax().conditions, "conditions", "条件"),
            blocksScanMode = readStringList(ExecuteSyntax().blocksScanMode, "blocksScanMode", "方块扫描模式"),
            scoreCompareOperators = readStringList(
                ExecuteSyntax().scoreCompareOperators,
                "scoreCompareOperators",
                "分数比较运算符"
            ),
            grammar = grammar
        )
    }

    private fun parseExecuteGrammar(obj: JSONObject?, fallback: ExecuteGrammar): ExecuteGrammar {
        if (obj == null) return fallback
        fun readString(fallbackValue: String, vararg keys: String): String {
            val value = firstString(obj, *keys).trim()
            return if (value.isBlank()) fallbackValue else value
        }
        fun readStringList(fallbackValue: List<String>, vararg keys: String): List<String> {
            val array = firstArray(obj, *keys) ?: return fallbackValue
            val out = mutableListOf<String>()
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim()
                if (value.isNotBlank()) out += value
            }
            return if (out.isEmpty()) fallbackValue else out
        }
        fun readInt(fallbackValue: Int, min: Int, max: Int, vararg keys: String): Int {
            return firstInt(obj, fallbackValue, *keys).coerceIn(min, max)
        }
        fun readBoolean(fallbackValue: Boolean, vararg keys: String): Boolean {
            return if (hasAnyKey(obj, *keys)) firstBoolean(obj, *keys) else fallbackValue
        }

        return ExecuteGrammar(
            runKeyword = readString(fallback.runKeyword, "runKeyword", "run关键字"),
            selectorModifiers = readStringList(fallback.selectorModifiers, "selectorModifiers", "选择器修饰词"),
            dimensionModifiers = readStringList(fallback.dimensionModifiers, "dimensionModifiers", "维度修饰词"),
            positionedKeyword = readString(fallback.positionedKeyword, "positionedKeyword", "positioned关键字"),
            positionedAsKeyword = readString(fallback.positionedAsKeyword, "positionedAsKeyword", "positionedAs关键字"),
            positionedCoordinateCount = readInt(
                fallback.positionedCoordinateCount,
                0,
                16,
                "positionedCoordinateCount",
                "positioned坐标数量"
            ),
            alignKeyword = readString(fallback.alignKeyword, "alignKeyword", "align关键字"),
            anchoredKeyword = readString(fallback.anchoredKeyword, "anchoredKeyword", "anchored关键字"),
            rotatedKeyword = readString(fallback.rotatedKeyword, "rotatedKeyword", "rotated关键字"),
            rotatedAsKeyword = readString(fallback.rotatedAsKeyword, "rotatedAsKeyword", "rotatedAs关键字"),
            rotatedCoordinateCount = readInt(
                fallback.rotatedCoordinateCount,
                0,
                16,
                "rotatedCoordinateCount",
                "rotated坐标数量"
            ),
            facingKeyword = readString(fallback.facingKeyword, "facingKeyword", "facing关键字"),
            facingEntityKeyword = readString(fallback.facingEntityKeyword, "facingEntityKeyword", "facingEntity关键字"),
            facingCoordinateCount = readInt(
                fallback.facingCoordinateCount,
                0,
                16,
                "facingCoordinateCount",
                "facing坐标数量"
            ),
            facingEntityRequiresAnchor = readBoolean(
                fallback.facingEntityRequiresAnchor,
                "facingEntityRequiresAnchor",
                "facing实体需要锚点"
            ),
            conditionModifiers = readStringList(fallback.conditionModifiers, "conditionModifiers", "条件修饰词"),
            conditionEntityKeyword = readString(
                fallback.conditionEntityKeyword,
                "conditionEntityKeyword",
                "条件实体关键字"
            ),
            conditionBlockKeyword = readString(
                fallback.conditionBlockKeyword,
                "conditionBlockKeyword",
                "条件方块关键字"
            ),
            conditionBlocksKeyword = readString(
                fallback.conditionBlocksKeyword,
                "conditionBlocksKeyword",
                "条件方块组关键字"
            ),
            conditionScoreKeyword = readString(
                fallback.conditionScoreKeyword,
                "conditionScoreKeyword",
                "条件分数关键字"
            ),
            conditionScoreMatchesKeyword = readString(
                fallback.conditionScoreMatchesKeyword,
                "conditionScoreMatchesKeyword",
                "条件分数范围关键字"
            ),
            blockIdEnum = readString(
                fallback.blockIdEnum,
                "blockIdEnum",
                "方块ID枚举"
            ),
            conditionBlockCoordinateCount = readInt(
                fallback.conditionBlockCoordinateCount,
                0,
                32,
                "conditionBlockCoordinateCount",
                "条件block坐标数量"
            ),
            conditionBlocksCoordinateCount = readInt(
                fallback.conditionBlocksCoordinateCount,
                0,
                32,
                "conditionBlocksCoordinateCount",
                "条件blocks坐标数量"
            )
        )
    }

    private fun parseConfig(obj: JSONObject): CompletionConfig {
        val defaults = CompletionConfig()
        val maxCandidates = firstInt(obj, defaults.maxCandidates, "maxCandidates", "最大候选数")
            .coerceIn(5, 200)
        val commandRegex = firstString(obj, "commandRegex", "命令正则")
            .ifBlank { defaults.commandRegex }
        val executeAutoSpace = if (hasAnyKey(obj, "executeAutoSpace", "execute自动空格")) {
            firstBoolean(obj, "executeAutoSpace", "execute自动空格")
        } else {
            defaults.executeAutoSpace
        }
        val selectorSmartSpace = if (hasAnyKey(obj, "selectorSmartSpace", "选择器智能空格")) {
            firstBoolean(obj, "selectorSmartSpace", "选择器智能空格")
        } else {
            defaults.selectorSmartSpace
        }
        val coordinateSymbols = readConfigStringList(obj, defaults.coordinateSymbols, "coordinateSymbols", "坐标符号")
        val idQuery = parseIdQueryConfig(
            obj = firstObject(obj, "idQuery", "ID查询", "id查询", "查询"),
            fallback = defaults.idQuery
        )
        val baseSelectors = parseBaseSelectors(
            array = firstArray(obj, "baseSelectors", "基础选择器"),
            fallback = defaults.baseSelectors
        )
        val texts = parseCompletionTextConfig(
            obj = firstObject(obj, "texts", "textMap", "文案", "文本"),
            fallback = defaults.texts
        )
        val coordinateLabels = parseCoordinateLabelConfig(
            obj = firstObject(obj, "coordinateLabels", "坐标标签", "坐标文案"),
            fallback = defaults.coordinateLabels
        )

        return CompletionConfig(
            maxCandidates = maxCandidates,
            commandRegex = commandRegex,
            executeAutoSpace = executeAutoSpace,
            selectorSmartSpace = selectorSmartSpace,
            coordinateSymbols = coordinateSymbols,
            idQuery = idQuery,
            baseSelectors = baseSelectors,
            texts = texts,
            coordinateLabels = coordinateLabels
        )
    }

    private fun parseIdQueryConfig(obj: JSONObject?, fallback: IdQueryConfig): IdQueryConfig {
        if (obj == null) return fallback
        val enabled = if (hasAnyKey(obj, "enabled", "启用")) {
            firstBoolean(obj, "enabled", "启用")
        } else {
            fallback.enabled
        }
        val showValueDescription = if (hasAnyKey(obj, "showValueDescription", "显示描述")) {
            firstBoolean(obj, "showValueDescription", "显示描述")
        } else {
            fallback.showValueDescription
        }
        val groupsArray = firstArray(obj, "groups", "分组")
        val groups = if (groupsArray == null) {
            fallback.groups
        } else {
            val parsed = mutableListOf<IdQueryGroup>()
            for (i in 0 until groupsArray.length()) {
                val item = groupsArray.optJSONObject(i) ?: continue
                val key = firstString(item, "key", "键", "名称").trim()
                val label = firstString(item, "label", "显示", "标题").trim()
                val enumName = firstString(item, "enum", "枚举", "列表").trim()
                if (key.isBlank() || enumName.isBlank()) continue
                parsed += IdQueryGroup(
                    key = key,
                    label = if (label.isBlank()) key else label,
                    enumName = enumName
                )
            }
            if (parsed.isEmpty()) fallback.groups else parsed
        }
        return IdQueryConfig(
            enabled = enabled,
            showValueDescription = showValueDescription,
            groups = groups
        )
    }

    private fun parseJsonEditorSpec(obj: JSONObject?): JsonEditorSpec? {
        if (obj == null) return null
        // Keep template raw so JSON fragments can preserve literal "\n".
        val template = firstString(obj, "template", "模板").ifBlank { null }
        val validateAsJson = if (hasAnyKey(obj, "validateAsJson", "校验JSON", "校验json")) {
            firstBoolean(obj, "validateAsJson", "校验JSON", "校验json")
        } else {
            true
        }
        val snippetsArray = firstArray(obj, "snippets", "片段", "模板片段")
        val snippets = mutableListOf<JsonSnippet>()
        if (snippetsArray != null) {
            for (i in 0 until snippetsArray.length()) {
                val raw = snippetsArray.opt(i)
                if (raw is JSONObject) {
                    val value = firstString(raw, "value", "值", "内容")
                    if (value.isBlank()) continue
                    val label = firstDisplayString(raw, "label", "显示", "名称").ifBlank { value }
                    snippets += JsonSnippet(label = label, value = value)
                } else {
                    val value = raw?.toString().orEmpty()
                    if (value.isBlank()) continue
                    snippets += JsonSnippet(label = value, value = value)
                }
            }
        }
        return JsonEditorSpec(
            template = template,
            validateAsJson = validateAsJson,
            snippets = snippets
        )
    }

    private fun parseBaseSelectors(array: JSONArray?, fallback: List<SelectorQuickEntry>): List<SelectorQuickEntry> {
        if (array == null) return fallback
        val out = mutableListOf<SelectorQuickEntry>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val label = firstDisplayString(item, "label", "显示", "文本")
            val labelZh = firstDisplayString(item, "labelZh", "label_zh", "中文", "显示中文", "文本中文")
            val labelEn = firstDisplayString(item, "labelEn", "label_en", "英文", "显示英文", "文本英文")
            val insert = firstString(item, "insert", "插入", "值")
            if (insert.isNotBlank()) {
                out += SelectorQuickEntry(
                    label = if (label.isNotBlank()) label else insert,
                    insert = insert,
                    labelZh = labelZh.ifBlank { null },
                    labelEn = labelEn.ifBlank { null }
                )
            }
        }
        return if (out.isEmpty()) fallback else out
    }

    private fun parseCompletionTextConfig(obj: JSONObject?, fallback: CompletionTextConfig): CompletionTextConfig {
        if (obj == null) return fallback
        val parsed = linkedMapOf<String, LocalizedTextEntry>()
        obj.keys().forEach { key ->
            val value = parseLocalizedTextEntry(obj.opt(key)) ?: return@forEach
            parsed[key] = value
        }
        if (parsed.isEmpty()) return fallback
        return CompletionTextConfig(entries = fallback.entries + parsed)
    }

    private fun parseCoordinateLabelConfig(obj: JSONObject?, fallback: CoordinateLabelConfig): CoordinateLabelConfig {
        if (obj == null) return fallback

        fun pick(
            fallbackValue: LocalizedTextEntry,
            vararg keys: String
        ): LocalizedTextEntry {
            keys.forEach { key ->
                parseLocalizedTextEntry(obj.opt(key))?.let { return it }
            }
            return fallbackValue
        }

        return CoordinateLabelConfig(
            relative = pick(fallback.relative, "relative", "相对", "relativeCoordinate", "相对坐标"),
            local = pick(fallback.local, "local", "局部", "localCoordinate", "局部坐标"),
            other = pick(fallback.other, "other", "其它", "其他", "默认", "default"),
            angleRelative = pick(fallback.angleRelative, "angleRelative", "相对角度"),
            angleLocal = pick(fallback.angleLocal, "angleLocal", "局部角度"),
            angleOther = pick(fallback.angleOther, "angleOther", "角度默认", "angleDefault")
        )
    }

    private fun parseLocalizedTextEntry(raw: Any?): LocalizedTextEntry? {
        return when (raw) {
            is JSONObject -> {
                val value = firstDisplayString(raw, "value", "文本", "默认", "default")
                val zh = firstDisplayString(raw, "zh", "zhCN", "zh_cn", "中文")
                val en = firstDisplayString(raw, "en", "enUS", "en_us", "英文")
                if (value.isBlank() && zh.isBlank() && en.isBlank()) {
                    null
                } else {
                    LocalizedTextEntry(
                        value = value.ifBlank { null },
                        zh = zh.ifBlank { null },
                        en = en.ifBlank { null }
                    )
                }
            }

            null -> null
            else -> {
                val value = normalizeDisplayText(raw.toString()).trim()
                if (value.isBlank()) null else LocalizedTextEntry(value = value)
            }
        }
    }

    private fun readConfigStringList(obj: JSONObject, fallback: List<String>, vararg keys: String): List<String> {
        val array = firstArray(obj, *keys) ?: return fallback
        val out = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val value = array.optString(i).trim()
            if (value.isNotBlank()) out += value
        }
        return if (out.isEmpty()) fallback else out
    }

    private fun normalizeParamType(raw: String): String {
        return when (raw.trim().lowercase()) {
            "plain", "纯文本" -> "plain"
            "enum", "枚举" -> "enum"
            "string", "字符串" -> "string"
            "selector", "选择器" -> "selector"
            "command", "命令" -> "command"
            "subcommand", "子命令" -> "subcommand"
            "status", "状态" -> "status"
            "relative", "相对", "相对坐标" -> "relative"
            "position", "坐标" -> "position"
            "uint", "无符号整数" -> "uint"
            "int", "整数" -> "int"
            "float", "浮点数" -> "float"
            "text", "文本" -> "text"
            "rawjson", "原始json" -> "rawjson"
            "json" -> "json"
            "nbt" -> "nbt"
            "custom", "自定义" -> "custom"
            else -> raw.trim().lowercase()
        }
    }

    private fun firstObject(obj: JSONObject, vararg keys: String): JSONObject? {
        keys.forEach { key ->
            val value = obj.opt(key)
            if (value is JSONObject) return value
        }
        return null
    }

    private fun firstArray(obj: JSONObject, vararg keys: String): JSONArray? {
        keys.forEach { key ->
            val value = obj.opt(key)
            if (value is JSONArray) return value
        }
        return null
    }

    private fun firstString(obj: JSONObject, vararg keys: String): String {
        keys.forEach { key ->
            if (obj.has(key)) return obj.optString(key, "")
        }
        return ""
    }

    private fun firstDisplayString(obj: JSONObject, vararg keys: String): String {
        return normalizeDisplayText(firstString(obj, *keys))
    }

    private fun normalizeDisplayText(raw: String): String {
        if (!raw.contains('\\')) return raw
        return raw
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\\r", "\n")
    }

    private fun firstBoolean(obj: JSONObject, vararg keys: String): Boolean {
        keys.forEach { key ->
            if (obj.has(key)) return obj.optBoolean(key, false)
        }
        return false
    }

    private fun firstInt(obj: JSONObject, fallback: Int, vararg keys: String): Int {
        keys.forEach { key ->
            if (obj.has(key)) return obj.optInt(key, fallback)
        }
        return fallback
    }

    private fun hasAnyKey(obj: JSONObject, vararg keys: String): Boolean {
        keys.forEach { key -> if (obj.has(key)) return true }
        return false
    }
}


@Volatile
var commandLibraryLoader = CommandLibraryLoader()
