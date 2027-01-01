package com.beenm.bnm.plugins.data

import android.content.Context
import com.beenm.bnm.core.BnmCommandSource
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.plugins.overlayengine.CommandLibrary
import com.beenm.bnm.plugins.overlayengine.CommandLibraryLoader
import com.beenm.bnm.plugins.overlayengine.commandLibraryLoader
import com.beenm.bnm.plugins.overlayengine.CompletionConfig

/**
 * 命令库来源合并。
 *
 * 为什么放在插件层：内核不认识"命令库"这种业务概念，只有插件层知道 CommandLibrary 结构。
 * 规则（按注册表 order 顺序）：
 *   - 先加载安装包内置命令库作为底座；
 *   - 再把每个插件贡献的命令库 JSON 合并进来；
 *   - 同名命令/枚举/选择器以"后合并的"为准；
 *   - execute 语法：插件给了非空就覆盖；
 *   - 补全配置：插件给了非默认配置才覆盖，避免插件把内置补全行为改坏；
 *   - 任何一个来源坏了只跳过它，不影响其他来源。
 */
object BnmCommandSources {

    fun effectiveLibrary(context: Context, bundledAssetName: String): CommandLibrary {
        val base = commandLibraryLoader.loadFromAssets(context, bundledAssetName)
        val sources = BnmHost.instanceOrNull()?.registries?.commandSources?.all().orEmpty()
        if (sources.isEmpty()) return base
        var merged = base
        sources.forEach { source -> mergeSourceInto(context, source)?.let { merged = merge(merged, it) } }
        return merged
    }

    private fun mergeSourceInto(context: Context, source: BnmCommandSource): CommandLibrary? {
        val text = runCatching { source.load(context) }.getOrNull()?.trim()
        if (text.isNullOrBlank()) return null
        return runCatching { commandLibraryLoader.loadFromJsonText(text) }.getOrElse { error ->
            BnmHost.instanceOrNull()?.log("命令库来源解析失败 " + source.id + "：" + error.message)
            null
        }
    }

    fun merge(base: CommandLibrary, overlay: CommandLibrary): CommandLibrary {
        val commands = LinkedHashMap(base.commands)
        overlay.commands.forEach { (key, value) -> commands[key] = value }

        val enums = LinkedHashMap(base.enums)
        overlay.enums.forEach { (key, value) -> enums[key] = value }

        val selectors = LinkedHashMap(base.selectors)
        overlay.selectors.forEach { (key, value) -> selectors[key] = value }

        val execute = if (overlay.executeSyntax.modifiers.isNotEmpty() ||
            overlay.executeSyntax.dimensions.isNotEmpty()
        ) {
            overlay.executeSyntax
        } else {
            base.executeSyntax
        }

        val config = if (overlay.config != CompletionConfig()) overlay.config else base.config

        return CommandLibrary(
            commands = commands,
            enums = enums,
            selectors = selectors,
            executeSyntax = execute,
            config = config
        )
    }
}
