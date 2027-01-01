package com.beenm.bnm

import android.app.Activity
import android.app.Application.ActivityLifecycleCallbacks
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmBuildPolicy
import com.beenm.bnm.core.security.Oo0oO0o0
import com.beenm.bnm.core.security.SecurityForensics
import com.beenm.bnm.core.security.SecurityGuard
import com.beenm.bnm.core.security.SignatureVerifier
import com.beenm.bnm.core.security.oO0OooO0
import com.beenm.bnm.core.ui.toast
import java.io.File
import com.beenm.bnm.BuildConfig
import com.beenm.bnm.core.CrashLogCapture
import com.beenm.bnm.core.PREFS_NAME
import com.beenm.bnm.core.handles.BnmAppRuntime

class BnmApp : Application() {
    private companion object {
        const val TAG = "BNM_App"
        const val KEY_FIXED_PANEL_MODE_MIGRATED = "overlay_fixed_panel_mode_migrated_v1"
    }

    private data class PendingBlock(
        val code: Int,
        val message: String,
        val createdAtMs: Long
    )

    @Volatile
    private var pendingStartupBlock: PendingBlock? = null
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // 软件包（宿主）热更新：尽早在类加载器最前面插入 BNM/核心/classes.dex 补丁。
        // 必须在这里做——此时宿主自己的类（OverlayService / MainActivity / 内置插件）都还没被加载。
        if (BnmBuildPolicy.allowCorePatch) {
            runCatching { com.beenm.bnm.core.BnmCoreDexPatcher.installIfPresent(base) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        applyFixedOverlayPanelModeMigration()
        CrashLogCapture.install(this)
        CrashLogCapture.markStage("app_oncreate")
        // 宿主启动：读组合表 → 由唯一的类加载器装载全部插件（内置按类名、外部按 dex、声明式按 json）
        runCatching { BnmHost.boot(this) }
            .onFailure { Log.e(TAG, "插件宿主启动失败: " + it.message, it) }
        CrashLogCapture.markStage("plugin_host_booted")
        // P2 / D5：插件树已就绪 → app.start（此刻订阅者已经在位，能收到）
        BnmAppRuntime.instanceOrNull()?.onApplicationCreate()
        // 软件包热更：BNM/核心/src 有改动就后台自动编译成补丁 dex（下次冷启动生效）
        if (BnmBuildPolicy.allowOnDeviceCompile) {
            Thread {
                runCatching {
                    val patchDir = com.beenm.bnm.core.BnmCoreDexPatcher.patchDir(this)
                    Log.i("BNM_CorePatch", "启动检查核心补丁源码：" + File(patchDir, "src").absolutePath)
                    val depsRoot = File(patchDir.parentFile ?: patchDir, "编译依赖")
                    com.beenm.bnm.core.BnmSourceCompiler.autoCompileCorePatchIfNeeded(this, patchDir, depsRoot)
                }.onFailure { Log.w("BNM_CorePatch", "核心补丁源码检查失败：" + it) }
            }.apply { isDaemon = true; name = "bnm-core-patch-build" }.start()
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                BnmAppRuntime.instanceOrNull()?.onActivityResumed(activity)
                val pending = pendingStartupBlock ?: return
                // Ensure single-fire.
                pendingStartupBlock = null

                if (BuildConfig.SHOW_SECURITY_TOAST) {
                    Toast.makeText(activity, pending.message.take(180), Toast.LENGTH_LONG).show()
                    Thread {
                        try {
                            Thread.sleep(1200)
                        } catch (_: InterruptedException) {
                        }
                        oO0OooO0.crashNow(pending.code)
                    }.start()
                    return
                }
                Thread {
                    try {
                        Thread.sleep(250)
                    } catch (_: InterruptedException) {
                    }
                    oO0OooO0.crashNow(pending.code)
                }.start()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {
                BnmAppRuntime.instanceOrNull()?.onActivityStarted(activity)
            }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {
                BnmAppRuntime.instanceOrNull()?.onActivityStopped(activity)
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {
                BnmAppRuntime.instanceOrNull()?.onActivityDestroyed(activity)
            }
        })

        SecurityForensics.dumpStartupSnapshot(
            context = this,
            stage = "app_entry",
            options = SecurityForensics.DumpOptions(
                includeNativeRisk = false,
                autoCopy = false
            )
        )
        if (!BuildConfig.DISABLE_SECURITY_CHECKS) {
            // Fast startup mode: keep only lightweight core checks on the main thread.
            SecurityGuard.enforceRuntimeCoreOrCrash(this, deepCheck = false)
            SecurityGuard.startIntegrityHeartbeat(this)
        }

        if (!BuildConfig.DISABLE_SECURITY_CHECKS && !BuildConfig.DEBUG) {
            Thread {
                enforceNativePreflight()
            }.apply {
                name = "bnm-startup-preflight"
                isDaemon = true
                start()
            }
        }
        SecurityForensics.dumpStartupSnapshot(
            context = this,
            stage = "app_pass",
            options = SecurityForensics.DumpOptions(
                includeNativeRisk = false,
                autoCopy = false
            )
        )
        CrashLogCapture.markStage("app_oncreate_done")
    }

    /**
     * 固定悬浮窗尺寸后，旧的“全屏面板”会让整块界面铺满屏幕。
     * 一次性把历史 full 模式迁到 half，用户之后仍可在设置里手动改回。
     */
    private fun applyFixedOverlayPanelModeMigration() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_FIXED_PANEL_MODE_MIGRATED, false)) return
        prefs.edit()
            .putString("panel_mode", "half")
            .putBoolean(KEY_FIXED_PANEL_MODE_MIGRATED, true)
            .apply()
    }

    private fun enforceNativePreflight() {
        val apkPath = applicationInfo.sourceDir ?: ""

        val frameworkSigRisk = SignatureVerifier.detectRisk(this)
        if (!frameworkSigRisk.isNullOrBlank()) {
            SecurityForensics.dumpStartupSnapshot(
                context = this,
                stage = "app_sig_block",
                guardRisk = "skip",
                startupRisk = "c1007:$frameworkSigRisk",
                options = SecurityForensics.DumpOptions(
                    includeNativeRisk = false,
                    autoCopy = true
                )
            )
            crashWithReason("c1007:$frameworkSigRisk", 1007)
        }

        val knownTamper = SecurityForensics.detectKnownTamperMarker(apkPath)
        if (knownTamper != null) {
            val risk = "native:${knownTamper.marker}:${knownTamper.detail}"
            SecurityForensics.dumpStartupSnapshot(
                context = this,
                stage = "app_known_tamper_block",
                guardRisk = risk,
                startupRisk = "skip",
                options = SecurityForensics.DumpOptions(
                    includeNativeRisk = false,
                    autoCopy = true
                )
            )
            crashWithReason("c1007:$risk", 1007)
        }

        val guardRisk = oO0OooO0.detectRisk(apkPath)
        if (guardRisk.isNotBlank()) {
            SecurityForensics.dumpStartupSnapshot(
                context = this,
                stage = "app_guard_block",
                guardRisk = guardRisk,
                startupRisk = "skip",
                options = SecurityForensics.DumpOptions(
                    includeNativeRisk = false,
                    autoCopy = true
                )
            )
            crashWithReason(guardRisk, 1008)
        }

        val sentinelRisk = Oo0oO0o0.detectStartupRisk(
            context = this,
            apkPath = apkPath,
            allowDebuggable = BuildConfig.DEBUG,
            requirePayload = BuildConfig.ENABLE_PAYLOAD_LOADER
        )
        if (sentinelRisk.isNotBlank()) {
            SecurityForensics.dumpStartupSnapshot(
                context = this,
                stage = "app_startup_block",
                guardRisk = "ok",
                startupRisk = sentinelRisk,
                options = SecurityForensics.DumpOptions(
                    includeNativeRisk = false,
                    autoCopy = true
                )
            )
            crashWithReason(sentinelRisk, 1009)
        }
    }

    private fun crashWithReason(raw: String, fallback: Int): Nothing {
        val code = parsePackedCode(raw, fallback)
        val detail = parsePackedDetail(raw)
        val message = "Blocked($code): startup $detail".trim()
        // Persist before crashing. Startup preflight crashes are often too fast for async IO.
        persistLastBlockSync(message)

        // If we're still in early startup, defer the final crash to the moment
        // the first Activity reaches foreground.
        val pending = PendingBlock(code = code, message = message, createdAtMs = SystemClock.elapsedRealtime())
        pendingStartupBlock = pending

        // Hard timeout: never keep running indefinitely in a blocked state.
        Thread {
            try {
                Thread.sleep(6500)
            } catch (_: InterruptedException) {
            }
            if (pendingStartupBlock === pending) {
                pendingStartupBlock = null
                oO0OooO0.crashNow(code)
            }
        }.apply {
            name = "bnm-block-timeout"
            isDaemon = true
            start()
        }

        Log.e(TAG, message)
        if (BuildConfig.SHOW_SECURITY_TOAST) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(this, message.take(180), Toast.LENGTH_LONG).show()
            }
            // Don't block the main thread; let the toast render.
            Thread {
                try {
                    Thread.sleep(1200)
                } catch (_: InterruptedException) {
                }
                oO0OooO0.crashNow(code)
            }.start()
            // Make Kotlin happy; process is about to die.
            while (true) {
                try {
                    Thread.sleep(60_000)
                } catch (_: InterruptedException) {
                }
            }
        }
        // In production variants without toasts, we intentionally block here and let the lifecycle callback
        // or timeout thread terminate the process.
        while (true) {
            try {
                Thread.sleep(60_000)
            } catch (_: InterruptedException) {
            }
        }
    }

    private fun parsePackedCode(raw: String, fallback: Int): Int {
        if (!raw.startsWith("c")) return fallback
        val sep = raw.indexOf(':')
        if (sep <= 1) return fallback
        return raw.substring(1, sep).toIntOrNull() ?: fallback
    }

    private fun parsePackedDetail(raw: String): String {
        if (!raw.startsWith("c")) return raw.take(120)
        val sep = raw.indexOf(':')
        if (sep <= 1 || sep >= raw.length - 1) return raw.take(120)
        return raw.substring(sep + 1).take(120)
    }

    private fun persistLastBlockSync(message: String) {
        runCatching {
            // Same store as SecurityGuard.reportBlock(), but commit() to survive immediate crashes.
            getSharedPreferences("bnm_security", Context.MODE_PRIVATE)
                .edit()
                .putString("last_block", message.take(512))
                .commit()
        }.onFailure {
            Log.w(TAG, "persistLastBlockSync failed", it)
        }
    }
}
