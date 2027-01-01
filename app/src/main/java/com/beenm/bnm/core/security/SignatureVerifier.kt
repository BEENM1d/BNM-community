package com.beenm.bnm.core.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.beenm.bnm.BuildConfig
import java.security.MessageDigest
import java.util.Locale

internal object SignatureVerifier {
    private const val RISK_EXPECTED_EMPTY = "native:sig-expected-empty"
    private const val RISK_EXPECTED_INVALID = "native:sig-expected-invalid"
    private const val RISK_PM_CERT_MISMATCH = "native:sig-pm-cert-mismatch"
    private const val RISK_PM_SIG_EMPTY = "native:sig-pm-signatures-empty"
    private const val RISK_PM_SIG_MISMATCH = "native:sig-pm-signatures-mismatch"
    private const val RISK_PM_EXCEPTION = "native:sig-pm-exception"

    fun detectRisk(context: Context): String? {
        val expected = parseExpectedSigners(BuildConfig.EXPECTED_SIGNER_SHA256)
        if (expected.isEmpty()) {
            val raw = BuildConfig.EXPECTED_SIGNER_SHA256
            return if (raw.isBlank()) RISK_EXPECTED_EMPTY else RISK_EXPECTED_INVALID
        }
        val pm = context.packageManager
        val pkg = context.packageName
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val matched = expected.any { signer ->
                    val cert = hexToBytes(signer) ?: return@any false
                    pm.hasSigningCertificate(pkg, cert, PackageManager.CERT_INPUT_SHA256)
                }
                if (matched) null else RISK_PM_CERT_MISMATCH
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                val signers = info.signatures?.map { sig ->
                    sha256Hex(sig.toByteArray())
                }?.map(::normalizeHex)?.filter { it.isNotBlank() }.orEmpty()
                if (signers.isEmpty()) return@runCatching RISK_PM_SIG_EMPTY
                val matched = signers.any { actual -> expected.any { it == actual } }
                if (matched) null else RISK_PM_SIG_MISMATCH
            }
        }.getOrElse {
            "$RISK_PM_EXCEPTION:${it.javaClass.simpleName}"
        }
    }

    private fun parseExpectedSigners(raw: String): List<String> {
        return raw
            .split('+', ',', ';', '|')
            .map(::normalizeHex)
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun normalizeHex(input: String): String {
        val cleaned = input.trim().replace(":", "").replace(" ", "")
        if (cleaned.isEmpty()) return ""
        if (!cleaned.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return ""
        return cleaned.uppercase(Locale.US)
    }

    private fun hexToBytes(input: String): ByteArray? {
        if (input.length % 2 != 0) return null
        return runCatching {
            ByteArray(input.length / 2) { index ->
                val i = index * 2
                input.substring(i, i + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    private fun sha256Hex(input: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return digest.joinToString(separator = "") { "%02x".format(it) }
    }
}
