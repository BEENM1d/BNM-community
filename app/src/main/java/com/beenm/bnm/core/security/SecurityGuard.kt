package com.beenm.bnm.core.security

import android.content.Context
import android.util.Log
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.beenm.bnm.BuildConfig
import java.security.SecureRandom
import java.util.Locale

data class SecurityCheckResult(
    val blocked: Boolean,
    val code: Int,
    val detail: String = ""
)

private object SecurityCode {
    const val NETWORK = 1001
    const val DEBUGGER = 1002
    const val VPN = 1003
    const val HOOK_ARTIFACT = 1004
    const val STACK_INJECT = 1005
    const val ROOT = 1006
    const val SIGNATURE = 1007
    const val NATIVE_GUARD = 1008
    const val INTEGRITY = 1009
    const val CLOCK = 1010
    const val CORE = 1011
}

object SecurityGuardImpl {
    private const val TAG = "BNM_Security"
    private const val HEARTBEAT_MIN_DELAY_MS = 2400L
    private const val HEARTBEAT_JITTER_MS = 4200L
    private const val HEARTBEAT_CORE_RECHECK_MIN_ROUNDS = 2
    private const val HEARTBEAT_CORE_RECHECK_JITTER_ROUNDS = 3
    private const val PROBE_SALT = 0x6A09E667F3BCC909L
    private val PROBE_DELTA = 0x9E3779B97F4A7C15UL.toLong()

    @Volatile
    private var heartbeatStarted: Boolean = false

    @Volatile
    private var crashScheduled: Boolean = false

    private fun bypassChecks(): Boolean = BuildConfig.DISABLE_SECURITY_CHECKS

    private fun reportBlock(context: Context, code: Int, detail: String): String {
        val message = "Blocked($code): ${explain(code)} $detail".trim()
        persistLastBlock(context, message)
        Log.e(TAG, message)
        return message
    }

    private fun scheduleCrashWithToast(context: Context, message: String, code: Int, delayMs: Long) {
        if (crashScheduled) return
        crashScheduled = true
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, message.take(160), Toast.LENGTH_LONG).show()
        }
        Thread {
            try {
                Thread.sleep(delayMs)
            } catch (_: InterruptedException) {
            }
            oO0OooO0.crashNow(code)
        }.start()
    }

    fun enforceRuntimeCoreOrCrash(context: Context, deepCheck: Boolean = true) {
        if (bypassChecks()) return
        val coreRisk = detectRuntimeCoreRisk(
            context = context,
            verifyPeerAttestation = deepCheck,
            requirePayloadReady = deepCheck
        ) ?: return
        val message = reportBlock(context, SecurityCode.CORE, coreRisk)
        if (BuildConfig.SHOW_SECURITY_TOAST) {
            scheduleCrashWithToast(context, message, SecurityCode.CORE, 900)
            return
        }
        oO0OooO0.crashNow(SecurityCode.CORE)
    }

    fun enforceStartupIntegrityOrCrash(context: Context) {
        if (bypassChecks()) return
        SignatureVerifier.detectRisk(context)?.let {
            oO0OooO0.crashNow(SecurityCode.SIGNATURE)
        }
        detectRuntimeCoreRisk(
            context = context,
            verifyPeerAttestation = true,
            requirePayloadReady = true
        )?.let {
            oO0OooO0.crashNow(SecurityCode.CORE)
        }
        if (!isNativeProbeHealthy()) {
            oO0OooO0.crashNow(SecurityCode.HOOK_ARTIFACT)
        }

        val apkPath = context.applicationInfo?.sourceDir ?: ""
        val guardRisk = oO0OooO0.detectRisk(apkPath)
        if (guardRisk.isNotBlank()) {
            val code = parsePackedRisk(guardRisk)?.code ?: SecurityCode.NATIVE_GUARD
            oO0OooO0.crashNow(code)
        }

        val startupRisk = Oo0oO0o0.detectStartupRisk(
            context = context,
            apkPath = apkPath,
            allowDebuggable = BuildConfig.DEBUG,
            requirePayload = BuildConfig.ENABLE_PAYLOAD_LOADER
        )
        if (startupRisk.isNotBlank()) {
            val code = parsePackedRisk(startupRisk)?.code ?: SecurityCode.INTEGRITY
            oO0OooO0.crashNow(code)
        }

        startIntegrityHeartbeat(context)
    }

    fun evaluate(context: Context): SecurityCheckResult {
        if (bypassChecks()) return allow()
        detectRuntimeCoreRisk(
            context = context,
            verifyPeerAttestation = true,
            requirePayloadReady = false
        )?.let { detail ->
            return deny(SecurityCode.CORE, detail.take(120))
        }
        if (BuildConfig.ENABLE_PAYLOAD_LOADER) {
            val payloadRisk = PayloadRuntime.evaluateRisk(context)
            if (payloadRisk == null) {
                val detail = PayloadRuntime.getError() ?: "payload:unavailable"
                return deny(SecurityCode.INTEGRITY, detail.take(120))
            }
            if (payloadRisk.isNotBlank()) {
                return parsePackedRisk(payloadRisk)
                    ?: deny(SecurityCode.INTEGRITY, payloadRisk.take(120))
            }
            return allow()
        }
        return evaluateLocal(context)
    }

    private fun evaluateLocal(context: Context): SecurityCheckResult {
        SignatureVerifier.detectRisk(context)?.let { detail ->
            return deny(SecurityCode.SIGNATURE, detail.take(120))
        }
        val sourcePath = context.applicationInfo.sourceDir ?: ""
        val nativeRisk = oO0OooO0.detectRisk(sourcePath)
        if (nativeRisk.isNotBlank()) {
            return parsePackedRisk(nativeRisk)
                ?: deny(SecurityCode.NATIVE_GUARD, nativeRisk.take(120))
        }

        val integrityRisk = Oo0oO0o0.detectRisk(
            context = context,
            apkPath = sourcePath,
            allowDebuggable = BuildConfig.DEBUG,
            requirePayload = BuildConfig.ENABLE_PAYLOAD_LOADER
        )
        if (integrityRisk.isNotBlank()) {
            return parsePackedRisk(integrityRisk)
                ?: deny(SecurityCode.INTEGRITY, integrityRisk.take(120))
        }
        return allow()
    }

    fun enforceOrCrash(context: Context) {
        if (bypassChecks()) return
        val result = evaluate(context)
        if (result.blocked) {
            val message = reportBlock(context, result.code, result.detail)
            if (BuildConfig.SHOW_SECURITY_TOAST) {
                scheduleCrashWithToast(context, message, result.code, 900)
                return
            }
            oO0OooO0.crashNow(result.code)
        }
        startIntegrityHeartbeat(context)
    }

    fun startIntegrityHeartbeat(context: Context) {
        if (bypassChecks()) return
        if (BuildConfig.DEBUG) return
        if (heartbeatStarted) return
        synchronized(this) {
            if (heartbeatStarted) return
            heartbeatStarted = true
        }

        val appContext = context.applicationContext
        val thread = Thread {
            val random = SecureRandom()
            var round = 0
            var nextCoreRecheckRound = HEARTBEAT_CORE_RECHECK_MIN_ROUNDS + random.nextInt(HEARTBEAT_CORE_RECHECK_JITTER_ROUNDS + 1)
            while (true) {
                round += 1
                val delay = HEARTBEAT_MIN_DELAY_MS + random.nextInt(HEARTBEAT_JITTER_MS.toInt()).toLong()
                try {
                    Thread.sleep(delay)
                } catch (_: InterruptedException) {
                }

                if (!isNativeProbeHealthy()) {
                    oO0OooO0.crashNow(SecurityCode.HOOK_ARTIFACT)
                }

                SignatureVerifier.detectRisk(appContext)?.let {
                    oO0OooO0.crashNow(SecurityCode.SIGNATURE)
                }

                val apkPath = appContext.applicationInfo?.sourceDir ?: ""
                val guardRisk = oO0OooO0.detectRisk(apkPath)
                if (guardRisk.isNotBlank()) {
                    val code = parsePackedRisk(guardRisk)?.code ?: SecurityCode.NATIVE_GUARD
                    oO0OooO0.crashNow(code)
                }

                val startupRisk = Oo0oO0o0.detectStartupRisk(
                    context = appContext,
                    apkPath = apkPath,
                    allowDebuggable = BuildConfig.DEBUG,
                    requirePayload = BuildConfig.ENABLE_PAYLOAD_LOADER
                )
                if (startupRisk.isNotBlank()) {
                    val code = parsePackedRisk(startupRisk)?.code ?: SecurityCode.INTEGRITY
                    oO0OooO0.crashNow(code)
                }

                if (round >= nextCoreRecheckRound) {
                    SecurityCapability.invalidate()
                    detectRuntimeCoreRisk(
                        context = appContext,
                        verifyPeerAttestation = true,
                        requirePayloadReady = false
                    )?.let {
                        oO0OooO0.crashNow(SecurityCode.CORE)
                    }
                    round = 0
                    nextCoreRecheckRound = HEARTBEAT_CORE_RECHECK_MIN_ROUNDS +
                        random.nextInt(HEARTBEAT_CORE_RECHECK_JITTER_ROUNDS + 1)
                }
            }
        }
        thread.name = buildHeartbeatThreadName()
        thread.isDaemon = true
        thread.start()
    }

    private fun allow(): SecurityCheckResult = SecurityCheckResult(blocked = false, code = 0, detail = "")
    private fun deny(code: Int, detail: String): SecurityCheckResult =
        SecurityCheckResult(blocked = true, code = code, detail = detail)

    private fun explain(code: Int): String {
        return when (code) {
            SecurityCode.NETWORK -> "Network"
            SecurityCode.DEBUGGER -> "Debugger"
            SecurityCode.VPN -> "VPN"
            SecurityCode.HOOK_ARTIFACT -> "HookArtifact"
            SecurityCode.STACK_INJECT -> "StackInject"
            SecurityCode.ROOT -> "Root"
            SecurityCode.SIGNATURE -> "Signature"
            SecurityCode.NATIVE_GUARD -> "NativeGuard"
            SecurityCode.INTEGRITY -> "Integrity"
            SecurityCode.CLOCK -> "Clock"
            SecurityCode.CORE -> "Core"
            else -> "Unknown"
        }
    }

    private fun parsePackedRisk(raw: String): SecurityCheckResult? {
        if (!raw.startsWith("c")) return null
        val sep = raw.indexOf(':')
        if (sep <= 1) return null
        val code = raw.substring(1, sep).toIntOrNull() ?: return null
        val detail = raw.substring(sep + 1).take(120)
        return deny(code, detail)
    }

    private fun isNativeProbeHealthy(): Boolean {
        val seedA = System.nanoTime() xor PROBE_SALT
        val seedB = seedA xor PROBE_DELTA
        val proofA = oO0OooO0.probe(seedA)
        val proofB = oO0OooO0.probe(seedB)
        if (proofA == 0L || proofB == 0L) return false
        if (proofA == proofB) return false
        if (proofA == seedA || proofB == seedB) return false
        return true
    }

    private fun buildHeartbeatThreadName(): String {
        val randomBytes = ByteArray(4)
        SecureRandom().nextBytes(randomBytes)
        val suffix = randomBytes.joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
        return "bnm-hb-${suffix.lowercase(Locale.US)}"
    }

    private fun persistLastBlock(context: Context, message: String) {
        // Crash paths may kill the process before apply() flushes.
        runCatching {
            context.getSharedPreferences("bnm_security", Context.MODE_PRIVATE)
                .edit()
                .putString("last_block", message.take(512))
                .commit()
        }.onFailure {
            Log.w(TAG, "persistLastBlock failed", it)
        }
    }

    private fun detectRuntimeCoreRisk(
        context: Context,
        verifyPeerAttestation: Boolean,
        requirePayloadReady: Boolean
    ): String? {
        if (!oO0OooO0.nativeReady()) {
            return "native:core-guard-not-loaded"
        }
        if (!Oo0oO0o0.nativeReady()) {
            return "native:core-sentinel-not-loaded"
        }
        if (verifyPeerAttestation || requirePayloadReady) {
            val apkPath = context.applicationInfo?.sourceDir ?: ""
            val capability = SecurityCapability.currentOrIssue(context, apkPath)
            if (capability.isNullOrBlank()) {
                val detail = SecurityCapability.lastIssueDetail().ifBlank { "unknown" }
                Log.e(TAG, "capability issue detail=$detail")
                return "native:capability-unavailable:$detail".take(420)
            }
        }
        if (verifyPeerAttestation) {
            SecurityPeerAttestation.validateFromMainProcess(context)?.let {
                return it
            }
        }
        if (requirePayloadReady && BuildConfig.ENABLE_PAYLOAD_LOADER) {
            PayloadRuntime.init(context)
            val payloadError = PayloadRuntime.getError()
            if (!payloadError.isNullOrBlank()) {
                return "native:core-payload-not-ready"
            }
        }
        return null
    }
}

/** 兼容门面：旧调用点仍写 `SecurityGuard.xxx`，实现已经走 `engine.security`。 */
object SecurityGuard {
    private fun engine(): com.beenm.bnm.core.engines.BnmSecurityEngine? =
        com.beenm.bnm.core.BnmHost.instanceOrNull()?.engines?.securityOrNull()

    fun evaluate(context: android.content.Context): SecurityCheckResult =
        engine()?.evaluate(context)
            ?.let { SecurityCheckResult(it.blocked, it.code, it.detail) }
            ?: SecurityGuardImpl.evaluate(context)

    fun enforceRuntimeCoreOrCrash(context: android.content.Context, deepCheck: Boolean = true) {
        (engine() ?: return SecurityGuardImpl.enforceRuntimeCoreOrCrash(context, deepCheck))
            .enforceRuntimeCoreOrCrash(context, deepCheck)
    }

    fun enforceStartupIntegrityOrCrash(context: android.content.Context) {
        (engine() ?: return SecurityGuardImpl.enforceStartupIntegrityOrCrash(context))
            .enforceStartupIntegrityOrCrash(context)
    }

    fun enforceOrCrash(context: android.content.Context) {
        (engine() ?: return SecurityGuardImpl.enforceOrCrash(context)).enforceOrCrash(context)
    }

    fun startIntegrityHeartbeat(context: android.content.Context) {
        (engine() ?: return SecurityGuardImpl.startIntegrityHeartbeat(context))
            .startHeartbeat(context)
    }
}
