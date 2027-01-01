package com.beenm.bnm.core

import org.json.JSONObject

/**
 * BNM 插件内核 API 版本。
 * 插件的 plugin.json 里 apiVersion 与此不一致时一律拒载（管理页显示"不兼容"）。
 */
const val BNM_PLUGIN_API_VERSION = 1

/** 插件来源：内置 / 资产声明 / 外部目录 */
enum class BnmPluginSource(val label: String) {
    BUILTIN("内置"),
    ASSET("随包声明"),
    EXTERNAL("外部目录")
}

/** 插件类型：内置代码插件 / 纯声明式插件 / 外部代码插件 */
enum class BnmPluginKind(val label: String) {
    BUILTIN("内置代码"),
    DECLARATIVE("声明式"),
    CODE("外部代码")
}

/** 插件运行状态 */
enum class BnmPluginState(val label: String) {
    LOADED("已装载"),
    STARTED("已启动"),
    DISABLED("已停用"),
    BROKEN("依赖缺失"),
    FAILED("加载失败"),
    INCOMPATIBLE("不兼容"),
    MISSING("未找到")
}

/** 插件设置项类型，用于管理页自动生成表单 */
enum class BnmSettingType {
    STRING, BOOL, INT, ENUM, TEXT;

    companion object {
        fun from(raw: String?): BnmSettingType = when (raw?.trim()?.lowercase()) {
            null, "" -> STRING
            "bool", "boolean", "开关", "布尔" -> BOOL
            "int", "number", "整数", "数字" -> INT
            "enum", "select", "枚举", "选择" -> ENUM
            "text", "multiline", "多行", "长文本" -> TEXT
            else -> STRING
        }
    }
}

/** 单个设置项声明（插件自己在 plugin.json 里写，管理页自动渲染） */
data class BnmSettingSpec(
    val key: String,
    val title: String,
    val type: BnmSettingType = BnmSettingType.STRING,
    val defaultValue: String = "",
    val description: String = "",
    val options: List<String> = emptyList(),
    val order: Int = 0
)

/** 插件清单：内置插件用代码构造，外部插件从 plugin.json 解析 */
data class BnmPluginManifest(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val apiVersion: Int = BNM_PLUGIN_API_VERSION,
    val kind: BnmPluginKind = BnmPluginKind.BUILTIN,
    val description: String = "",
    val author: String = "",
    val entry: String? = null,
    val dependsOn: List<String> = emptyList(),
    val requires: List<String> = emptyList(),
    val settings: List<BnmSettingSpec> = emptyList(),
    val source: BnmPluginSource = BnmPluginSource.BUILTIN,
    val directory: String? = null,
    val config: JSONObject = JSONObject(),
    /** 插件包即 bundle：包内相对路径的 patch 文件（对标 dsh 的 `dsh.bundle.patch`）。 */
    val bundlePatch: String? = null
) {
    val isExternal: Boolean get() = source == BnmPluginSource.EXTERNAL
}

/**
 * 插件入口。内置插件与外部代码插件都实现这个接口。
 *
 * 约定：
 *  - install() 只做"注册贡献"，不要在这里起服务、开线程、弹窗；
 *  - start() 才做真正的启动动作，可省略；
 *  - stop() 需要释放自己申请的资源，可省略。
 */
interface BnmPlugin {
    val manifest: BnmPluginManifest

    fun install(ctx: BnmPluginContext)

    fun start(ctx: BnmPluginContext) {}

    fun stop() {}
}

/** 插件运行期状态快照，供插件管理页展示 */
data class BnmPluginStatus(
    val manifest: BnmPluginManifest,
    val state: BnmPluginState,
    val enabled: Boolean,
    val order: Int,
    val lastError: String? = null,
    val contributions: List<String> = emptyList(),
    val startedAtMs: Long = 0L
) {
    val name: String get() = manifest.name
    val id: String get() = manifest.id
}
