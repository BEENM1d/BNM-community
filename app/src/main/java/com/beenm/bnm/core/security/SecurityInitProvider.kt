package com.beenm.bnm.core.security

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Process
import com.beenm.bnm.core.CrashLogCapture

class SecurityInitProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val ctx = context ?: return true
        CrashLogCapture.markStage("provider_entry")
        SecurityForensics.dumpStartupSnapshot(
            context = ctx,
            stage = "provider_entry",
            options = SecurityForensics.DumpOptions(
                includeNativeRisk = false,
                autoCopy = false
            )
        )
        SecurityGuard.enforceRuntimeCoreOrCrash(ctx, deepCheck = false)

        SecurityForensics.dumpStartupSnapshot(
            context = ctx,
            stage = "provider_pass",
            guardRisk = "ok",
            startupRisk = "ok",
            options = SecurityForensics.DumpOptions(
                includeNativeRisk = false,
                autoCopy = false
            )
        )
        CrashLogCapture.markStage("provider_pass")
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val result = Bundle()
        if (method == SecurityPeerAttestation.METHOD_PING) {
            result.putString("ok", "1")
            return result
        }
        if (method == SecurityPeerAttestation.METHOD_ATTEST) {
            val ctx = context ?: return result
            val challenge = arg.orEmpty().trim().take(96)
            if (challenge.isBlank()) {
                result.putString(SecurityPeerAttestation.KEY_RISK, "native:peer-attestation-challenge-empty")
                return result
            }

            val apkPath = ctx.applicationInfo?.sourceDir.orEmpty()
            val signerMaterial = Oo0oO0o0.derivePayloadMaterial(ctx, apkPath)
            if (signerMaterial.isBlank()) {
                result.putString(SecurityPeerAttestation.KEY_RISK, "native:peer-attestation-signer-empty")
                return result
            }

            val pid = Process.myPid()
            val process = SecurityPeerAttestation.currentProcessName(ctx)
            if (!process.endsWith(":secinit")) {
                result.putString(SecurityPeerAttestation.KEY_RISK, "native:peer-attestation-process-mismatch")
                return result
            }
            val ts = System.currentTimeMillis()
            val probeSeed = SecurityPeerAttestation.buildProbeSeed(challenge, pid)
            val probe = oO0OooO0.probe(probeSeed)
            if (probe == 0L) {
                result.putString(SecurityPeerAttestation.KEY_RISK, "native:peer-attestation-probe-empty")
                return result
            }

            val token = SecurityPeerAttestation.buildToken(
                ts = ts,
                pid = pid,
                process = process,
                signer = signerMaterial,
                probe = probe,
                challenge = challenge
            )
            result.putLong(SecurityPeerAttestation.KEY_TS, ts)
            result.putInt(SecurityPeerAttestation.KEY_PID, pid)
            result.putString(SecurityPeerAttestation.KEY_PROCESS, process)
            result.putString(SecurityPeerAttestation.KEY_SIGNER, signerMaterial)
            result.putLong(SecurityPeerAttestation.KEY_PROBE, probe)
            result.putString(SecurityPeerAttestation.KEY_TOKEN, token)
            result.putString(SecurityPeerAttestation.KEY_CHALLENGE, challenge)
            result.putString(SecurityPeerAttestation.KEY_RISK, "")
            return result
        }
        return result
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

}
