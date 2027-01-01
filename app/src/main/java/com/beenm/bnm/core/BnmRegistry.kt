package com.beenm.bnm.core

import com.beenm.bnm.core.kernel.BnmDisposable
import com.beenm.bnm.core.kernel.disposableOf
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 通用有序注册表：所有扩展点都用它。
 *
 * 设计要点：
 *  - 每条贡献都记住提供者 providerId，插件停用时可以一次性移除；
 *  - 排序规则：order 升序，同 order 按注册先后（稳定）。
 */
class BnmRegistry<T : Any>(
    val point: String,
    private val keyOf: (T) -> String
) {
    private data class Entry<T : Any>(val providerId: String, val order: Int, val seq: Int, val item: T)

    private val entries = LinkedHashMap<String, Entry<T>>()
    private var seqCounter = 0

    /** 变化通知（挂载点这类"注册完要重绘"的扩展点用）：注册表增删时回调。 */
    private val changeListeners = CopyOnWriteArrayList<(String) -> Unit>()

    fun addChangeListener(listener: (String) -> Unit): BnmDisposable {
        changeListeners += listener
        return disposableOf { changeListeners -= listener }
    }

    private fun notifyChanged(action: String) {
        if (changeListeners.isEmpty()) return
        changeListeners.toList().forEach { runCatching { it(action) } }
    }

    @Synchronized
    fun add(providerId: String, item: T, order: Int = 0): T {
        val key = keyOf(item)
        entries[key] = Entry(providerId, order, seqCounter++, item)
        notifyChanged("add:" + key)
        return item
    }

    @Synchronized
    fun remove(providerId: String, key: String) {
        val current = entries[key] ?: return
        if (current.providerId == providerId) {
            entries.remove(key)
            notifyChanged("remove:" + key)
        }
    }

    @Synchronized
    fun removeByProvider(providerId: String): Int {
        val victims = entries.filterValues { it.providerId == providerId }.keys.toList()
        victims.forEach { entries.remove(it) }
        if (victims.isNotEmpty()) notifyChanged("removeByProvider:" + providerId)
        return victims.size
    }

    @Synchronized
    fun clear() {
        if (entries.isEmpty()) return
        entries.clear()
        notifyChanged("clear")
    }

    @Synchronized
    fun all(): List<T> = entries.values
        .sortedWith(compareBy({ it.order }, { it.seq }))
        .map { it.item }

    @Synchronized
    fun entriesOf(providerId: String): List<T> = entries.values
        .filter { it.providerId == providerId }
        .sortedWith(compareBy({ it.order }, { it.seq }))
        .map { it.item }

    @Synchronized
    fun find(key: String): T? = entries[key]?.item

    @Synchronized
    fun contains(key: String): Boolean = entries.containsKey(key)

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun providerIds(): Set<String> = entries.values.map { it.providerId }.toSet()

    /** 某一项贡献的提供方 id；用于 Inspect 等只读投影，不改变注册关系。 */
    @Synchronized
    fun providerOf(key: String): String? = entries[key]?.providerId
}
