package com.beenm.bnm.core.security

import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.beenm.bnm.BuildConfig
import java.io.File
import java.security.MessageDigest

object SecurityCapability {
    private const val TTL_MS = 1_800L
    private const val RETRY_COUNT = 3
    private const val MAX_REUSE_COUNT = 1
    private val tokenPattern = Regex("^[0-9a-f]{64}$")

    @Volatile
    private var cachedToken: String = ""

    @Volatile
    private var expiresAtElapsedMs: Long = 0L

    @Volatile
    private var remainingUses: Int = 0

    @Volatile
    private var lastIssueDetail: String = "uninitialized"

    @Synchronized
    fun currentOrIssue(context: Context, apkPath: String): String? {
        val now = SystemClock.elapsedRealtime()
        if (cachedToken.isNotBlank() && now < expiresAtElapsedMs && remainingUses > 0) {
            remainingUses -= 1
            lastIssueDetail = "cache-hit"
            return cachedToken
        }

        var issued: String? = null
        val failures = ArrayList<String>(RETRY_COUNT)
        for (attempt in 0 until RETRY_COUNT) {
            val nonce = buildNonce()
            val sentinel = Oo0oO0o0.issueCapability(context, apkPath, nonce)
            if (sentinel.length < 8) {
                val sentinelRisk = Oo0oO0o0.detectStartupRisk(
                    context = context,
                    apkPath = apkPath,
                    allowDebuggable = BuildConfig.DEBUG,
                    requirePayload = BuildConfig.ENABLE_PAYLOAD_LOADER
                )
                failures += "a${attempt + 1}:sentinel-empty(len=${sentinel.length},risk=${shorten(sentinelRisk)})"
                continue
            }

            val guard = oO0OooO0.issueCapability(apkPath, nonce, sentinel)
            if (guard.length < 8) {
                val guardRisk = oO0OooO0.detectRisk(apkPath)
                val rwxSummary = if (guardRisk.contains("maps-rwx-page")) {
                    ",rwx=${shorten(readRwxMapsSummary(), 220)}"
                } else {
                    ""
                }
                failures += "a${attempt + 1}:guard-empty(len=${guard.length},risk=${shorten(guardRisk)}$rwxSummary)"
                continue
            }

            val candidate = sha256Hex("${context.packageName}|$nonce|$sentinel|$guard")
            if (!candidate.matches(tokenPattern)) {
                failures += "a${attempt + 1}:candidate-invalid(len=${candidate.length})"
                continue
            }
            issued = candidate
            failures += "a${attempt + 1}:ok"
            break
        }
        val token = issued ?: run {
            lastIssueDetail = failures.joinToString("; ").ifBlank { "issue-failed-no-detail" }.take(640)
            return null
        }

        cachedToken = token
        expiresAtElapsedMs = now + TTL_MS
        remainingUses = MAX_REUSE_COUNT
        lastIssueDetail = failures.joinToString("; ").ifBlank { "issued" }.take(640)
        return token
    }

    @Synchronized
    fun invalidate() {
        cachedToken = ""
        expiresAtElapsedMs = 0L
        remainingUses = 0
        lastIssueDetail = "invalidated"
    }

    fun lastIssueDetail(): String {
        return lastIssueDetail
    }

    private fun buildNonce(): Long {
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val pid = Process.myPid().toLong()
        return nowNs xor (pid shl 17) xor 0x9E3779B97F4A7C15UL.toLong()
    }

    private fun shorten(raw: String, maxLen: Int = 120): String {
        val text = raw.ifBlank { "none" }
        return if (text.length <= maxLen) text else text.take(maxLen)
    }

    private fun readRwxMapsSummary(maxEntries: Int = 3): String {
        return runCatching {
            val rows = File("/proc/self/maps")
                .readLines()
                .asSequence()
                .map { it.trim() }
                .filter { it.contains(" rwxp ") || it.contains(" rwxs ") }
                .take(maxEntries)
                .toList()
            if (rows.isEmpty()) "none" else rows.joinToString(" || ")
        }.getOrElse {
            "maps-read-failed:${it.javaClass.simpleName}"
        }
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
    }
}
