package com.beenm.bnm.core

import android.content.Context
import android.content.SharedPreferences

/**
 * 命名空间化 KV 存储。
 *
 * 背景：BNM 历史上有 21 个文件各自 getSharedPreferences("bnm_prefs")，键名平铺。
 * 插件化后约定：
 *   - 内核自己的键走 core.*
 *   - 插件自己的键走 plugin.<插件id>.*
 *
 * 为了不破坏老用户数据，BnmPrefStore 读取时按"命名空间键 -> 旧平铺键"顺序兜底，
 * 写入时同时写两处（迁移期），P6 再切换成只写命名空间。
 */
class BnmPrefs(private val prefs: SharedPreferences) {

    /** 老代码/宿主直接读写原始键（迁移期兼容用） */
    fun raw(): SharedPreferences = prefs

    /** 取某个命名空间的 store；namespace 形如 "core" / "plugin.bnm.bct" */
    fun of(namespace: String): BnmPrefStore = BnmPrefStore(prefs, namespace, legacyFallback = true)

    /** 只读写命名空间键，不做旧键兜底 */
    fun strict(namespace: String): BnmPrefStore = BnmPrefStore(prefs, namespace, legacyFallback = false)

    companion object {
        const val CORE_NAMESPACE = "core"
        const val PLUGIN_NAMESPACE_PREFIX = "plugin."

        fun pluginNamespace(pluginId: String): String = PLUGIN_NAMESPACE_PREFIX + pluginId

        fun key(namespace: String, key: String): String =
            if (namespace.isBlank()) key else namespace + "." + key
    }
}

class BnmPrefStore(
    private val prefs: SharedPreferences,
    private val namespace: String,
    private val legacyFallback: Boolean
) {
    private fun namespacedKey(key: String): String = BnmPrefs.key(namespace, key)

    fun getString(key: String, def: String? = null): String? =
        prefs.getString(namespacedKey(key), null)
            ?: if (legacyFallback) prefs.getString(key, def) else def

    fun putString(key: String, value: String?): BnmPrefStore {
        prefs.edit().putString(namespacedKey(key), value).apply()
        return this
    }

    fun getBoolean(key: String, def: Boolean = false): Boolean =
        if (prefs.contains(namespacedKey(key))) prefs.getBoolean(namespacedKey(key), def)
        else if (legacyFallback && prefs.contains(key)) prefs.getBoolean(key, def)
        else def

    fun putBoolean(key: String, value: Boolean): BnmPrefStore {
        prefs.edit().putBoolean(namespacedKey(key), value).apply()
        return this
    }

    fun getInt(key: String, def: Int = 0): Int =
        if (prefs.contains(namespacedKey(key))) prefs.getInt(namespacedKey(key), def)
        else if (legacyFallback && prefs.contains(key)) prefs.getInt(key, def)
        else def

    fun putInt(key: String, value: Int): BnmPrefStore {
        prefs.edit().putInt(namespacedKey(key), value).apply()
        return this
    }

    fun getLong(key: String, def: Long = 0L): Long =
        if (prefs.contains(namespacedKey(key))) prefs.getLong(namespacedKey(key), def)
        else if (legacyFallback && prefs.contains(key)) prefs.getLong(key, def)
        else def

    fun putLong(key: String, value: Long): BnmPrefStore {
        prefs.edit().putLong(namespacedKey(key), value).apply()
        return this
    }

    fun getStringSet(key: String, def: Set<String> = emptySet()): Set<String> =
        prefs.getStringSet(namespacedKey(key), null)
            ?: if (legacyFallback) prefs.getStringSet(key, def) ?: def else def

    fun putStringSet(key: String, value: Set<String>): BnmPrefStore {
        prefs.edit().putStringSet(namespacedKey(key), value).apply()
        return this
    }

    /** 该命名空间下已有的键（去掉前缀） */
    fun keys(): Set<String> {
        val prefix = namespace + "."
        return prefs.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
    }

    fun contains(key: String): Boolean = prefs.contains(namespacedKey(key))

    fun remove(key: String): BnmPrefStore {
        prefs.edit().remove(namespacedKey(key)).apply()
        return this
    }

    fun namespace(): String = namespace
}

/** 插件内核自己的偏好（是否允许代码插件、最近一次组合文件错误等） */
object BnmCorePrefs {
    private const val KEY_ALLOW_CODE_PLUGINS = "allow_code_plugins"
    private const val KEY_LAST_COMPOSITION_ERROR = "last_composition_error"
    private const val KEY_LAST_RELOAD_AT = "last_reload_at"

    fun allowCodePlugins(context: Context): Boolean =
        host(context).of(BnmPrefs.CORE_NAMESPACE).getBoolean(KEY_ALLOW_CODE_PLUGINS, false)

    fun setAllowCodePlugins(context: Context, allow: Boolean) {
        host(context).of(BnmPrefs.CORE_NAMESPACE).putBoolean(KEY_ALLOW_CODE_PLUGINS, allow)
    }

    /**
     * 用户有没有显式动过「允许代码插件」开关。
     * 没动过时在线安装代码插件按默认策略自动放行（只提示），动过则先问用户。
     */
    fun hasUserChosenCodePlugins(context: Context): Boolean =
        host(context).of(BnmPrefs.CORE_NAMESPACE).contains(KEY_ALLOW_CODE_PLUGINS)

    fun lastCompositionError(context: Context): String? =
        host(context).of(BnmPrefs.CORE_NAMESPACE).getString(KEY_LAST_COMPOSITION_ERROR, "").orEmpty().ifBlank { null }

    fun setLastCompositionError(context: Context, message: String?) {
        host(context).of(BnmPrefs.CORE_NAMESPACE).putString(KEY_LAST_COMPOSITION_ERROR, message.orEmpty())
    }

    fun lastReloadAt(context: Context): Long =
        host(context).of(BnmPrefs.CORE_NAMESPACE).getLong(KEY_LAST_RELOAD_AT, 0L)

    fun markReloaded(context: Context) {
        host(context).of(BnmPrefs.CORE_NAMESPACE).putLong(KEY_LAST_RELOAD_AT, System.currentTimeMillis())
    }

    const val PREF_FILE = "bnm_prefs"

    fun host(context: Context): BnmPrefs =
        BnmPrefs(context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE))
}
