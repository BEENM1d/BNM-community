package com.beenm.bnm.core


import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.beenm.bnm.BuildConfig

/**
 * 小白友好的崩溃诊断：全局捕获未处理异常，把设备信息 + 启动阶段 + 崩溃堆栈
 * 持久化到 SharedPreferences（同步 commit，进程即将死亡也能落盘），
 * 下次打开应用时由 MainActivity 弹窗展示并提供一键复制，方便直接粘贴回 QQ。
 */
object CrashLogCapture {
    private const val TAG = "BNM_CrashCapture"
    private const val PREFS_NAME = "bnm_crash_report"
    private const val KEY_REPORT = "last_crash_report"
    private const val KEY_STAGE = "startup_stage"
    private const val KEY_REPORT_AT = "last_crash_at_ms"

    @Volatile
    private var installed = false

    @Volatile
    private var appContext: Context? = null

    private val stageLock = Any()

    @Volatile
    private var currentStage: String = "unknown"

    data class CrashReport(
        val text: String,
        val atMs: Long
    )

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            installed = true
            appContext = context.applicationContext
            currentStage = readPersistedStage(context)
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                val ctx = appContext
                if (ctx != null) {
                    try {
                        val report = buildReport(ctx, thread, throwable)
                        persistReport(ctx, report)
                        writeReportFile(ctx, report)
                    } catch (captureError: Throwable) {
                        Log.e(TAG, "crash capture failed", captureError)
                    }
                }
                // 交给系统默认处理，保证进程按系统规则退出。
                previous?.uncaughtException(thread, throwable)
                    ?: Process.killProcess(Process.myPid())
            }
        }
    }

    /** 启动阶段打点：更新内存值与持久化 stage，崩溃报告会带上当前阶段。 */
    fun markStage(stage: String) {
        synchronized(stageLock) {
            currentStage = stage
        }
        // 同时写 logcat（带"进程启动以来毫秒数"），启动慢时可以直接看出卡在哪一段：
        //   adb logcat -s BNM_Stage:V
        runCatching {
            val sinceProcessStart = android.os.SystemClock.elapsedRealtime() -
                android.os.Process.getStartElapsedRealtime()
            Log.i("BNM_Stage", "启动阶段 " + stage + " @" + sinceProcessStart + "ms")
        }
        val ctx = appContext ?: return
        runCatching {
            // 启动打点是高频小写：commit() 会同步刷盘阻塞主线程，改用 apply() 异步落盘。
            // 崩溃落盘路径（persistReport）仍保留 commit()，保证进程将死也能写进去。
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STAGE, stage)
                .apply()
        }.onFailure {
            Log.w(TAG, "markStage persist failed stage=$stage", it)
        }
    }

    /** 读取并清除上一次崩溃报告（消费一次后清空，避免反复弹窗）。 */
    fun consumeReport(context: Context): CrashReport? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_REPORT, "").orEmpty()
        if (raw.isBlank()) return null
        val atMs = prefs.getLong(KEY_REPORT_AT, 0L)
        prefs.edit()
            .remove(KEY_REPORT)
            .remove(KEY_REPORT_AT)
            .commit()
        return CrashReport(text = raw, atMs = atMs)
    }

    fun hasPendingReport(context: Context): Boolean {
        return runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_REPORT, "")
                .orEmpty()
                .isNotBlank()
        }.getOrDefault(false)
    }

    fun copyToClipboard(context: Context, text: String) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("bnm_crash_report", text))
        }.onFailure {
            Log.w(TAG, "copy to clipboard failed", it)
        }
    }

    private fun readPersistedStage(context: Context): String {
        return runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_STAGE, "unknown")
                .orEmpty()
                .ifBlank { "unknown" }
        }.getOrDefault("unknown")
    }

    private fun buildReport(context: Context, thread: Thread, throwable: Throwable): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val stage = synchronized(stageLock) { currentStage }
        val stack = StringWriter().also { sw ->
            PrintWriter(sw).use { throwable.printStackTrace(it) }
        }.toString()
        val processName = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                android.app.Application.getProcessName()
            } else {
                context.packageName
            }
        }.getOrDefault(context.packageName)

        return buildString {
            appendLine("===== BNM 崩溃诊断报告 =====")
            appendLine("时间: $now")
            appendLine("启动阶段: $stage")
            appendLine("包名: ${context.packageName}")
            appendLine("进程: $processName (pid=${Process.myPid()})")
            appendLine("版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE}")
            appendLine("厂商: ${Build.MANUFACTURER}")
            appendLine("型号: ${Build.MODEL} (${Build.DEVICE})")
            appendLine("系统: ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT} / ${Build.DISPLAY}")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(",")}")
            appendLine("崩溃线程: ${thread.name} (${thread.id})")
            appendLine("异常: ${throwable.javaClass.name}: ${throwable.message.orEmpty()}")
            appendLine("---- 堆栈 ----")
            appendLine(stack)
        }.trim()
    }

    private fun persistReport(context: Context, report: String) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_REPORT, report.take(16_000))
                .putLong(KEY_REPORT_AT, System.currentTimeMillis())
                .commit()
        }.onFailure {
            Log.w(TAG, "persist report failed", it)
        }
    }

    private fun writeReportFile(context: Context, report: String) {
        val candidates = buildList {
            // 应用私有目录：必定可写，作为可靠兜底。
            add(File(context.filesDir, "crash_logs"))
            // 公共日志目录：小白可在文件管理器里找到。
            add(File(android.os.Environment.getExternalStorageDirectory(), "BNM/日志"))
            add(File(
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS
                ),
                "BNM/日志"
            ))
        }.distinctBy { it.absolutePath }
        val fileName = "crash_" +
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt"
        candidates.forEach { dir ->
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                val target = File(dir, fileName)
                FileOutputStream(target).use { it.write(report.toByteArray(Charsets.UTF_8)) }
                Log.w(TAG, "crash report written: ${target.absolutePath}")
            }.onFailure {
                Log.w(TAG, "write crash file failed: ${dir.absolutePath}", it)
            }
        }
    }
}
