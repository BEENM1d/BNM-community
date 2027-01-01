package com.beenm.bnm.core

import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * 插件目录文件监听（A17 HMR 的输入层）。
 *
 * 只负责“哪些文件变了”，不做装载决策：
 *   - 监听根目录 + 该层所有非隐藏子目录（源码 / JSON / 资源改到哪一层都能看见）；
 *   - 事件去抖 [DEBOUNCE_MS]，一次保存产生的多次 WRITE/MOVED 只触发一轮；
 *   - 隐藏目录（.staging / .backup / .state）不监听，避免插件安装过程自己触发自己；
 *   - [suppress] 给宿主一个短时间静默窗口：重载过程自己写出的文件不再触发下一轮。
 *
 * 文件路径原样交给宿主，路径 → 插件 id 的归属由加载器记录的真实目录决定。
 */
class BnmPluginWatcher(
    private val rootProvider: () -> File,
    private val onChanged: (Set<String>) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val observers = LinkedHashMap<String, FileObserver>()
    private val pending = LinkedHashSet<String>()
    private val suppressedUntil = HashMap<String, Long>()
    private var running = false

    private val flush = Runnable {
        val changed: Set<String>
        synchronized(this) {
            changed = pending.toSet()
            pending.clear()
        }
        if (changed.isNotEmpty()) {
            runCatching { onChanged(changed) }
        }
        // 回调里可能新建/删除了目录（例如安装了新插件），重新铺一遍监听。
        refresh()
    }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        rescanLocked()
    }

    @Synchronized
    fun refresh() {
        if (running) rescanLocked()
    }

    @Synchronized
    fun stop() {
        running = false
        main.removeCallbacks(flush)
        pending.clear()
        observers.values.forEach { runCatching { it.stopWatching() } }
        observers.clear()
    }

    /** 让某个插件的后续文件事件在 [durationMs] 内被宿主忽略（宿主重载时写入自己的产物）。 */
    @Synchronized
    fun suppress(pluginId: String, durationMs: Long = 4_000L) {
        if (pluginId.isBlank()) return
        suppressedUntil[pluginId] = System.currentTimeMillis() + durationMs.coerceAtLeast(0L)
    }

    @Synchronized
    fun isSuppressed(pluginId: String): Boolean {
        val until = suppressedUntil[pluginId] ?: return false
        if (until > System.currentTimeMillis()) return true
        suppressedUntil.remove(pluginId)
        return false
    }

    private fun rescanLocked() {
        val root = runCatching { rootProvider().canonicalFile }.getOrNull() ?: return
        if (!root.isDirectory) return
        val wanted = LinkedHashMap<String, File>()
        root.walkTopDown()
            .onEnter { dir -> dir == root || !dir.name.startsWith(".") }
            .filter { it.isDirectory }
            .forEach { dir -> wanted[dir.absolutePath] = dir }

        observers.keys.filter { it !in wanted }.forEach { path ->
            observers.remove(path)?.let { observer -> runCatching { observer.stopWatching() } }
        }
        wanted.values.forEach { dir ->
            if (observers.containsKey(dir.absolutePath)) return@forEach
            val observer = object : FileObserver(dir.absolutePath, MASK) {
                override fun onEvent(event: Int, path: String?) {
                    val changed = if (path.isNullOrBlank()) dir else File(dir, path)
                    val relative = changed.relativeTo(root).path.replace(File.separatorChar, '/')
                    if (relative.split('/').any { it.startsWith(".") }) return
                    synchronized(this@BnmPluginWatcher) { pending += changed.absolutePath }
                    main.removeCallbacks(flush)
                    main.postDelayed(flush, DEBOUNCE_MS)
                }
            }
            runCatching { observer.startWatching() }
                .onSuccess { observers[dir.absolutePath] = observer }
        }
    }

    companion object {
        /** 一次保存通常会连发多个事件，350ms 足够把同一轮合并。 */
        const val DEBOUNCE_MS = 350L

        private const val MASK = FileObserver.CREATE or
            FileObserver.DELETE or
            FileObserver.MODIFY or
            FileObserver.MOVED_FROM or
            FileObserver.MOVED_TO or
            FileObserver.CLOSE_WRITE or
            FileObserver.ATTRIB
    }
}
