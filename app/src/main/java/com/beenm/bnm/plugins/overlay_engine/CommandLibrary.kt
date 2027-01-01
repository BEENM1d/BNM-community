// AUTO-MIGRATED CANDIDATE. Source of truth stays in src/main/java.
package com.beenm.bnm.plugins.overlayengine

import java.util.Locale

data class CommandLibrary(
    val commands: Map<String, CommandDefinition>,
    val enums: Map<String, Map<String, String>>,
    val selectors: Map<String, SelectorDefinition>,
    val executeSyntax: ExecuteSyntax = ExecuteSyntax(),
    val config: CompletionConfig = CompletionConfig()
) {
    fun commandSnapshot(language: CommandTextLanguage = CommandTextLanguage.AUTO): Map<String, String> {
        return commands.mapValues { (_, def) -> def.localizedDescription(language) }
    }
}

enum class CommandTextLanguage {
    AUTO,
    ZH,
    EN;

    companion object {
        fun fromRaw(raw: String?): CommandTextLanguage {
            return when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "zh", "zh-cn", "zh_cn", "cn", "chinese" -> ZH
                "en", "en-us", "en_us", "english" -> EN
                else -> AUTO
            }
        }
    }
}

private fun preferChinese(language: CommandTextLanguage): Boolean {
    return when (language) {
        CommandTextLanguage.ZH -> true
        CommandTextLanguage.EN -> false
        CommandTextLanguage.AUTO -> {
            val locale = Locale.getDefault()
            val lang = locale.language.orEmpty().lowercase(Locale.ROOT)
            val region = locale.country.orEmpty().lowercase(Locale.ROOT)
            lang.startsWith("zh") || region in setOf("cn", "hk", "mo", "tw")
        }
    }
}

private fun localizedText(
    language: CommandTextLanguage,
    zh: String?,
    en: String?,
    fallback: String
): String {
    return if (preferChinese(language)) {
        zh.orEmpty().ifBlank { en.orEmpty().ifBlank { fallback } }
    } else {
        en.orEmpty().ifBlank { zh.orEmpty().ifBlank { fallback } }
    }
}

data class SelectorQuickEntry(
    val label: String = "",
    val insert: String,
    val labelZh: String? = null,
    val labelEn: String? = null
) {
    fun localizedLabel(language: CommandTextLanguage): String {
        val fallback = label.ifBlank { insert }
        return localizedText(language, labelZh, labelEn, fallback)
    }
}

data class LocalizedTextEntry(
    val value: String? = null,
    val zh: String? = null,
    val en: String? = null
) {
    fun localized(language: CommandTextLanguage, fallback: String = ""): String {
        val base = value.orEmpty().ifBlank { fallback }
        return localizedText(language, zh, en, base)
    }
}

data class CompletionTextConfig(
    val entries: Map<String, LocalizedTextEntry> = emptyMap()
) {
    fun localized(
        key: String,
        language: CommandTextLanguage,
        fallbackZh: String = "",
        fallbackEn: String = ""
    ): String {
        val fallback = if (preferChinese(language)) {
            fallbackZh.ifBlank { fallbackEn }
        } else {
            fallbackEn.ifBlank { fallbackZh }
        }.ifBlank { key }
        return entries[key]?.localized(language, fallback) ?: fallback
    }
}

data class CoordinateLabelConfig(
    val relative: LocalizedTextEntry = LocalizedTextEntry(value = "{symbol}"),
    val local: LocalizedTextEntry = LocalizedTextEntry(value = "{symbol}"),
    val other: LocalizedTextEntry = LocalizedTextEntry(value = "{symbol}"),
    val angleRelative: LocalizedTextEntry = LocalizedTextEntry(value = "{symbol}"),
    val angleLocal: LocalizedTextEntry = LocalizedTextEntry(value = "{symbol}"),
    val angleOther: LocalizedTextEntry = LocalizedTextEntry(value = "{symbol}")
)

data class CompletionConfig(
    val maxCandidates: Int = 40,
    val commandRegex: String = "^(\\/)?(\\S*)(\\s+)?(.*)$",
    val executeAutoSpace: Boolean = true,
    val selectorSmartSpace: Boolean = true,
    val coordinateSymbols: List<String> = listOf("~", "^"),
    val idQuery: IdQueryConfig = IdQueryConfig(),
    val baseSelectors: List<SelectorQuickEntry> = emptyList(),
    val texts: CompletionTextConfig = CompletionTextConfig(),
    val coordinateLabels: CoordinateLabelConfig = CoordinateLabelConfig()
)

data class IdQueryConfig(
    val enabled: Boolean = true,
    val showValueDescription: Boolean = true,
    val groups: List<IdQueryGroup> = emptyList()
)

data class IdQueryGroup(
    val key: String,
    val label: String,
    val enumName: String
)

data class ExecuteSyntax(
    val modifiers: List<String> = emptyList(),
    val dimensions: List<String> = emptyList(),
    val anchors: List<String> = emptyList(),
    val alignAxes: List<String> = emptyList(),
    val conditions: List<String> = emptyList(),
    val blocksScanMode: List<String> = emptyList(),
    val scoreCompareOperators: List<String> = emptyList(),
    val grammar: ExecuteGrammar = ExecuteGrammar()
)

data class ExecuteGrammar(
    val runKeyword: String = "",
    val selectorModifiers: List<String> = emptyList(),
    val dimensionModifiers: List<String> = emptyList(),
    val positionedKeyword: String = "",
    val positionedAsKeyword: String = "",
    val positionedCoordinateCount: Int = 0,
    val alignKeyword: String = "",
    val anchoredKeyword: String = "",
    val rotatedKeyword: String = "",
    val rotatedAsKeyword: String = "",
    val rotatedCoordinateCount: Int = 0,
    val facingKeyword: String = "",
    val facingEntityKeyword: String = "",
    val facingCoordinateCount: Int = 0,
    val facingEntityRequiresAnchor: Boolean = true,
    val conditionModifiers: List<String> = emptyList(),
    val conditionEntityKeyword: String = "",
    val conditionBlockKeyword: String = "",
    val conditionBlocksKeyword: String = "",
    val conditionScoreKeyword: String = "",
    val conditionScoreMatchesKeyword: String = "",
    val blockIdEnum: String = "",
    val conditionBlockCoordinateCount: Int = 0,
    val conditionBlocksCoordinateCount: Int = 0
)

data class CommandDefinition(
    val description: String,
    val help: String? = null,
    val descriptionZh: String? = null,
    val descriptionEn: String? = null,
    val helpZh: String? = null,
    val helpEn: String? = null,
    val alias: String? = null,
    val patterns: Map<String, CommandPattern>
) {
    fun localizedDescription(language: CommandTextLanguage): String =
        localizedText(language, descriptionZh, descriptionEn, description)

    fun localizedHelp(language: CommandTextLanguage): String {
        val fallback = help.orEmpty().ifBlank { localizedDescription(language) }
        return localizedText(language, helpZh, helpEn, fallback)
    }
}

data class CommandPattern(
    val name: String,
    val description: String,
    val descriptionZh: String? = null,
    val descriptionEn: String? = null,
    val params: List<CommandParam>
) {
    fun localizedDescription(language: CommandTextLanguage): String =
        localizedText(language, descriptionZh, descriptionEn, description)
}

data class CommandParam(
    val type: String,
    val name: String,
    val prompt: String? = null,
    val description: String? = null,
    val optional: Boolean = false,
    val canIgnore: Boolean = false,
    val repeat: Boolean = false,
    val list: String? = null,
    val suggestion: String? = null,
    val subject: String? = null,
    val mainCommand: String? = null,
    val inputRegex: String? = null,
    val finishRegex: String? = null,
    val jsonEditor: JsonEditorSpec? = null
)

data class JsonEditorSpec(
    val template: String? = null,
    val validateAsJson: Boolean = true,
    val snippets: List<JsonSnippet> = emptyList()
)

typealias JsonSnippet = com.beenm.bnm.core.engines.BnmJsonSnippet

typealias TexturePreviewCategory = com.beenm.bnm.core.engines.BnmTexturePreviewCategory

typealias CompletionCandidate = com.beenm.bnm.core.engines.BnmCompletionCandidate

typealias CompletionResult = com.beenm.bnm.core.engines.BnmCompletionResult

typealias JsonEditorContext = com.beenm.bnm.core.engines.BnmJsonEditorContext

typealias CompletionMode = com.beenm.bnm.core.engines.BnmCompletionMode

/** 选择器定义（命令库 JSON 驱动，不属于引擎契约）。 */
data class SelectorDefinition(
    val name: String,
    val suggestion: String? = null,
    val hasInverted: Boolean = false,
    val fieldSuggestions: Map<String, String> = emptyMap()
)
