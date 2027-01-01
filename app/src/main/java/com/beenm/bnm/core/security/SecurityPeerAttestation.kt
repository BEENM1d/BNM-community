package com.beenm.bnm.core.security

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import java.security.MessageDigest
import java.security.SecureRandom

object SecurityPeerAttestation {
    internal const val METHOD_PING = "ping"
    internal const val METHOD_ATTEST = "attest"
    internal const val KEY_TS = "provider_ts"
    internal const val KEY_PID = "provider_pid"
    internal const val KEY_PROCESS = "provider_process"
    internal const val KEY_SIGNER = "provider_signer_material"
    internal const val KEY_PROBE = "provider_probe"
    internal const val KEY_TOKEN = "provider_token"
    internal const val KEY_CHALLENGE = "provider_challenge"
    internal const val KEY_RISK = "provider_risk"

    private const val PROVIDER_PROCESS_SUFFIX = ":secinit"
    private const val MAX_AGE_MS = 20_000L
    private const val RETRY_COUNT = 6
    private const val RETRY_SLEEP_MS = 90L

    fun validateFromMainProcess(context: Context): String? {
        if (!isMainProcess(context)) return null
        val apkPath = context.applicationInfo?.sourceDir.orEmpty()
        val expectedSigner = Oo0oO0o0.derivePayloadMaterial(context, apkPath)
        if (expectedSigner.isBlank()) return null

        var lastRisk = "native:peer-attestation-provider-unavailable"
        repeat(RETRY_COUNT) { attempt ->
            val challenge = buildChallenge()
            triggerProviderInit(context)
            val snapshot = requestSnapshot(context, challenge)
            val risk = evaluateSnapshot(snapshot, expectedSigner, challenge)
            if (risk == null) return null
            lastRisk = risk
            if (!isTransientRisk(risk)) return risk
            if (attempt < RETRY_COUNT - 1) {
                Thread.sleep(RETRY_SLEEP_MS)
            }
        }
        return lastRisk
    }

    private fun requestSnapshot(context: Context, challenge: String): Bundle? {
        val uri = providerUri(context)
        return runCatching {
            context.contentResolver.call(uri, METHOD_ATTEST, challenge, null)
        }.getOrNull()
    }

    private fun evaluateSnapshot(snapshot: Bundle?, expectedSigner: String, challenge: String): String? {
        if (snapshot == null) return "native:peer-attestation-provider-unavailable"
        val providerRisk = snapshot.getString(KEY_RISK, "").orEmpty()
        if (providerRisk.isNotBlank()) return providerRisk

        val ts = snapshot.getLong(KEY_TS, 0L)
        if (ts <= 0L) return "native:peer-attestation-missing"
        val age = System.currentTimeMillis() - ts
        if (age < 0L || age > MAX_AGE_MS) return "native:peer-attestation-stale"

        val providerPid = snapshot.getInt(KEY_PID, -1)
        if (providerPid <= 0 || providerPid == Process.myPid()) return "native:peer-attestation-pid-invalid"

        val providerProcess = snapshot.getString(KEY_PROCESS, "").orEmpty()
        if (!providerProcess.endsWith(PROVIDER_PROCESS_SUFFIX)) return "native:peer-attestation-process-mismatch"

        val signerMaterial = snapshot.getString(KEY_SIGNER, "").orEmpty()
        if (signerMaterial != expectedSigner) return "native:peer-attestation-signer-mismatch"

        val probe = snapshot.getLong(KEY_PROBE, 0L)
        if (probe == 0L) return "native:peer-attestation-probe-empty"
        val returnedChallenge = snapshot.getString(KEY_CHALLENGE, "").orEmpty()
        if (returnedChallenge != challenge) return "native:peer-attestation-challenge-mismatch"

        val storedToken = snapshot.getString(KEY_TOKEN, "").orEmpty()
        val expectedToken = buildToken(ts, providerPid, providerProcess, signerMaterial, probe, challenge)
        if (storedToken.isBlank() || storedToken != expectedToken) {
            return "native:peer-attestation-token-mismatch"
        }
        return null
    }

    private fun triggerProviderInit(context: Context) {
        val uri = providerUri(context)
        runCatching {
            context.contentResolver.call(uri, METHOD_PING, null, null)
        }
    }

    internal fun buildToken(
        ts: Long,
        pid: Int,
        process: String,
        signer: String,
        probe: Long,
        challenge: String
    ): String {
        val payload = "$ts|$pid|$process|$signer|$probe|$challenge"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
    }

    internal fun currentProcessName(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val name = Application.getProcessName().orEmpty()
            if (name.isNotBlank()) return name
        }
        val reflected = runCatching {
            val clz = Class.forName("android.app.ActivityThread")
            val method = clz.getDeclaredMethod("currentProcessName")
            method.isAccessible = true
            method.invoke(null) as? String
        }.getOrNull().orEmpty()
        if (reflected.isNotBlank()) return reflected
        return context.packageName
    }

    private fun isMainProcess(context: Context): Boolean {
        val process = currentProcessName(context)
        return process == context.packageName
    }

    internal fun buildProbeSeed(challenge: String, pid: Int): Long {
        var seed = SystemClock.elapsedRealtimeNanos() xor pid.toLong()
        challenge.forEach { c ->
            seed = (seed shl 7) xor (seed ushr 3) xor c.code.toLong()
        }
        return seed xor 0x6A09E667F3BCC909L
    }

    private fun buildChallenge(): String {
        val random = ByteArray(12)
        SecureRandom().nextBytes(random)
        return random.joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun providerUri(context: Context): Uri {
        val authority = "${context.packageName}.security.init"
        return Uri.parse("content://$authority/ping")
    }

    private fun isTransientRisk(risk: String): Boolean {
        return risk == "native:peer-attestation-provider-unavailable" ||
            risk == "native:peer-attestation-missing" ||
            risk == "native:peer-attestation-stale"
    }
}
