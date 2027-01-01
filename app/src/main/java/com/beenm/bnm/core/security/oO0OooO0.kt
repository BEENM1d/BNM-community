package com.beenm.bnm.core.security

import android.os.Process
import kotlin.system.exitProcess

object oO0OooO0 {
    private const val LIB = "o0Ooo0O0"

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
    fun detectRisk(apkPath: String): String {
        if (!ensureLoaded()) return pack(1008, "native:guard-load-failed")
        return runCatching { x(apkPath) }.getOrDefault("native:bridge-failed")
    }

    @JvmStatic
    fun nativeReady(): Boolean = ensureLoaded()

    @JvmStatic
    fun probe(seed: Long): Long {
        if (!ensureLoaded()) return 0L
        return runCatching { p(seed) }.getOrDefault(0L)
    }

    @JvmStatic
    fun selfDescribe(): String {
        if (!ensureLoaded()) return ""
        return runCatching { d() }.getOrDefault("")
    }

    @JvmStatic
    fun issueCapability(apkPath: String, nonce: Long, peerToken: String): String {
        if (!ensureLoaded()) return ""
        return runCatching { s(apkPath, nonce, peerToken) }.getOrDefault("")
    }

    @JvmStatic
    fun crashNow(code: Int): Nothing {
        if (ensureLoaded()) {
            runCatching { k(code) }
        }
        Process.killProcess(Process.myPid())
        exitProcess(code)
    }

    // Short JNI name with RegisterNatives mapping to reduce obvious symbol clues.
    @NativeSink
    private external fun x(apkPath: String): String
    @NativeSink
    private external fun p(seed: Long): Long
    @NativeSink
    private external fun k(code: Int)
    @NativeSink
    private external fun s(apkPath: String, nonce: Long, peerToken: String): String
    @NativeSink
    private external fun d(): String
}
