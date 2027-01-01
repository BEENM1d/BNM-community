package com.beenm.bnm.core.security

import android.content.Context

object Oo0oO0o0 {
    private const val LIB = "OoO0o00o"

    @Volatile
    private var loaded: Boolean = false

    private fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(this) {
            if (loaded) return true
            loaded = runCatching {
                System.loadLibrary(LIB)
                true
            }.getOrDefault(false)
            return loaded
        }
    }

    private fun pack(code: Int, detail: String): String = "c$code:$detail"

    @JvmStatic
    fun detectRisk(
        context: Context,
        apkPath: String,
        allowDebuggable: Boolean,
        requirePayload: Boolean
    ): String {
        if (!ensureLoaded()) return pack(1009, "native:sentinel-load-failed")
        return runCatching { y(context, apkPath, allowDebuggable, requirePayload) }
            .getOrDefault("native:sentinel-bridge-failed")
    }

    @JvmStatic
    fun detectStartupRisk(
        context: Context,
        apkPath: String,
        allowDebuggable: Boolean,
        requirePayload: Boolean
    ): String {
        if (!ensureLoaded()) return pack(1009, "native:sentinel-load-failed")
        return runCatching { u(context, apkPath, allowDebuggable, requirePayload) }
            .getOrDefault("native:sentinel-startup-bridge-failed")
    }

    @JvmStatic
    fun nativeReady(): Boolean = ensureLoaded()

    @JvmStatic
    fun derivePayloadMaterial(context: Context, apkPath: String): String {
        if (!ensureLoaded()) return ""
        return runCatching { p(context, apkPath) }.getOrDefault("")
    }

    @JvmStatic
    fun issueCapability(context: Context, apkPath: String, nonce: Long): String {
        if (!ensureLoaded()) return ""
        return runCatching { c(context, apkPath, nonce) }.getOrDefault("")
    }

    @JvmStatic
    fun selfDescribe(): String {
        if (!ensureLoaded()) return ""
        return runCatching { d() }.getOrDefault("")
    }

    // Short JNI name with RegisterNatives mapping to reduce obvious symbol clues.
    @NativeSink
    private external fun y(
        context: Context,
        apkPath: String,
        allowDebuggable: Boolean,
        requirePayload: Boolean
    ): String

    @NativeSink
    private external fun u(
        context: Context,
        apkPath: String,
        allowDebuggable: Boolean,
        requirePayload: Boolean
    ): String

    @NativeSink
    private external fun p(
        context: Context,
        apkPath: String
    ): String

    @NativeSink
    private external fun c(
        context: Context,
        apkPath: String,
        nonce: Long
    ): String

    @NativeSink
    private external fun d(): String
}
