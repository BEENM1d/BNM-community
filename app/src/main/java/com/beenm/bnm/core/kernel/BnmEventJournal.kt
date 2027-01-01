package com.beenm.bnm.core.kernel

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * 追加式事件日志（对标 dsh 的可观测性 C1/C2）。
 *
 * 规则：
 *   - 每条记录只追加，不重写、不截断；文件被外部改坏时只跳过坏行，不覆盖原文件；
 *   - 记录带来源（事件命名空间 / 插件 id）和类别（event / log）；
 *   - 回放默认只把记录交给调用方查看，不重新派发事件，避免轨迹回放产生真实副作用。
 *
 * 文件格式：一行一个 JSON 对象，字段固定为 seq / at / source / kind / event / detail。
 */
class BnmEventJournal(private val file: File?) {

    data class Entry(
        val seq: Long,
        val atMs: Long,
        val source: String,
        val kind: String,
        val event: String,
        val detail: String
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("seq", seq)
            .put("at", atMs)
            .put("source", source)
            .put("kind", kind)
            .put("event", event)
            .put("detail", detail)

        fun toLine(): String = toJson().toString()
    }

    private val lock = Any()
    private var nextSeq = 1L
    private var seqInitialized = false

    /** 异步入队（事件流很密，不能让磁盘 IO 卡住 UI / 事件分发线程）。 */
    private val queue = LinkedBlockingQueue<Entry>(20_000)
    private val pending = AtomicInteger(0)
    private var workerStarted = false

    val path: String? get() = file?.absolutePath

    /** 追加一条记录；写盘失败只返回 false，绝不影响宿主运行。 */
    fun append(source: String, kind: String, event: String, detail: String = ""): Boolean {
        synchronized(lock) {
            ensureSeqLocked()
            val entry = newEntryLocked(source, kind, event, detail)
            return appendLocked(entry)
        }
    }

    /**
     * 追加式日志的异步入口：调用方只入队，实际写盘由单独的守护线程批量完成。
     * 入队失败（队列满）返回 false，绝不阻塞调用方。
     */
    fun appendQueued(source: String, kind: String, event: String, detail: String = ""): Boolean {
        val entry: Entry
        synchronized(lock) {
            ensureSeqLocked()
            entry = newEntryLocked(source, kind, event, detail)
            if (!queue.offer(entry)) return false
            pending.incrementAndGet()
            startWorkerLocked()
        }
        return true
    }

    private fun newEntryLocked(source: String, kind: String, event: String, detail: String): Entry = Entry(
        seq = nextSeq++,
        atMs = System.currentTimeMillis(),
        source = source.ifBlank { "host" },
        kind = kind.ifBlank { "event" },
        event = event,
        detail = detail
    )

    private fun startWorkerLocked() {
        if (workerStarted) return
        workerStarted = true
        Thread({
            while (true) {
                val first = runCatching { queue.take() }.getOrNull() ?: break
                val batch = ArrayList<Entry>(64)
                batch += first
                queue.drainTo(batch, 255)
                val text = buildString { batch.forEach { append(it.toLine()).append('\n') } }
                val target = file
                if (target != null) {
                    runCatching {
                        target.parentFile?.takeIf { !it.exists() }?.mkdirs()
                        FileOutputStream(target, true).use { output ->
                            output.write(text.toByteArray(StandardCharsets.UTF_8))
                            output.flush()
                        }
                    }
                }
                pending.addAndGet(-batch.size)
            }
        }, "BNM-EventJournal").apply { isDaemon = true }.start()
    }

    /** 等异步队列写完（回放 / 测试 / 退出前用）；超时返回 false。 */
    fun flush(timeoutMs: Long = 2_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (pending.get() > 0) {
            if (System.currentTimeMillis() >= deadline) return false
            runCatching { Thread.sleep(10L) }
        }
        return true
    }

    private fun appendLocked(entry: Entry): Boolean {
        val target = file ?: return false
        return runCatching {
            target.parentFile?.takeIf { !it.exists() }?.mkdirs()
            FileOutputStream(target, true).use { output ->
                output.write((entry.toLine() + "\n").toByteArray(StandardCharsets.UTF_8))
                output.flush()
            }
            true
        }.getOrDefault(false)
    }

    /**
     * 进程重启后继续用旧的序号，而不是从 1 重来（append-only 文件里序号必须单调）。
     * 只读文件尾 64KB，避免日志变大后每次启动都整文件读一遍。
     */
    private fun ensureSeqLocked() {
        if (seqInitialized) return
        seqInitialized = true
        val target = file
        if (target == null || !target.isFile || target.length() <= 0L) return
        var lastSeq = 0L
        runCatching {
            RandomAccessFile(target, "r").use { raf ->
                val end = raf.length()
                val chunk = minOf(end, 64 * 1024L).toInt()
                val bytes = ByteArray(chunk)
                raf.seek(end - chunk)
                raf.readFully(bytes)
                val text = String(bytes, StandardCharsets.UTF_8)
                val lines = text.split('\n')
                for (index in lines.indices.reversed()) {
                    val parsed = parseLine(lines[index]) ?: continue
                    lastSeq = parsed.seq
                    break
                }
            }
        }
        nextSeq = lastSeq + 1L
    }

    /** 读取最近 [limit] 条；[source] 为空表示全部来源。坏行直接跳过。 */
    fun read(source: String? = null, limit: Int = 200): List<Entry> {
        val target = file ?: return emptyList()
        if (!target.isFile) return emptyList()
        val safeLimit = limit.coerceIn(1, 10_000)
        val wanted = source?.trim().orEmpty()
        return runCatching {
            val lines = target.readLines(StandardCharsets.UTF_8)
            val start = (lines.size - safeLimit).coerceAtLeast(0)
            lines.subList(start, lines.size).mapNotNull { line ->
                parseLine(line)?.takeIf { wanted.isBlank() || it.source == wanted }
            }
        }.getOrDefault(emptyList())
    }

    fun sources(): List<String> = read(limit = 10_000).map { it.source }.distinct().sorted()

    /** 回放给调用方查看；不碰事件总线，因此不会触发插件副作用。 */
    fun replay(source: String? = null, limit: Int = 200, sink: (Entry) -> Unit): Int {
        val entries = read(source = source, limit = limit)
        entries.forEach(sink)
        return entries.size
    }

    private fun parseLine(line: String): Entry? {
        if (line.isBlank()) return null
        return runCatching {
            val json = JSONObject(line)
            Entry(
                seq = json.optLong("seq", 0L),
                atMs = json.optLong("at", 0L),
                source = json.optString("source", "host"),
                kind = json.optString("kind", "event"),
                event = json.optString("event", ""),
                detail = json.optString("detail", "")
            )
        }.getOrNull()
    }
}
