package com.beenm.bnm.core.kernel

import java.io.File

/**
 * 热更新安全策略（插件商店与 HMR 共用同一份规则）。
 *
 * 安全底座只能随 App 更新；入口类落在内核安全包里的插件也一样。
 * 规则放在 kernel 里是为了让两条路径（在线安装 / 文件监听）不会各写一套后漂移。
 */
object BnmHotReloadPolicy {

    private const val PLUGIN_ENTRY_ROOT = "com.beenm.bnm.plugins."

    val BLOCKED_IDS: Set<String> = setOf(
        "bnm.security",
        "bnm.keyauth",
        "bnm.plugin.update"
    )

    val BLOCKED_ENTRY_PREFIXES: List<String> = listOf(
        "com.beenm.bnm.core.security.",
        "com.beenm.bnm.core.keyauth.",
        PLUGIN_ENTRY_ROOT + "bnm_keyauth."
    )

    /** 返回非 null 表示禁止热更，内容是给用户看的原因。 */
    fun blockReason(pluginId: String, entryClass: String = ""): String? {
        if (pluginId.trim() in BLOCKED_IDS) return "安全底座插件只能随 App 更新"
        val entry = entryClass.trim()
        if (entry.isNotEmpty() && BLOCKED_ENTRY_PREFIXES.any { entry.startsWith(it) }) {
            return "实现位于安全内核，禁止热更"
        }
        return null
    }

    /**
     * 把一次文件变更归到插件 id：优先用加载器记录的真实目录（目录名不一定等于 id），
     * 其次用目录名（兼容 `发现外部插件` 还没把目录登记进来的那一瞬间）。
     *
     * 纯函数，供单测锁死；不读磁盘。
     */
    fun pluginIdForPath(path: String, dirsById: Map<String, File>): String? {
        val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        dirsById.entries
            .mapNotNull { (id, dir) ->
                val root = runCatching { dir.canonicalFile }.getOrNull() ?: return@mapNotNull null
                if (target == root || target.path.startsWith(root.path + File.separator)) {
                    id.trim().ifBlank { null }?.let { it to root.path.length }
                } else {
                    null
                }
            }
            .maxByOrNull { it.second }
            ?.first
            ?.let { return it }
        return null
    }
}
