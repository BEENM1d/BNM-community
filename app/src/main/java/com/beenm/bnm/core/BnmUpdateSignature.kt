package com.beenm.bnm.core

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Phase 3 official update metadata verification (ECDSA P-256 / SHA-256).
 *
 * The server returns the exact JSON string `payloadJson` plus
 * `signature = { keyId, algorithm, signature }`; the signed bytes are
 * UTF8("bnm-update-v1\n" + payloadJson). Release builds require this proof.
 */
object BnmUpdateSignature {
    private const val TRUST_ASSET = "security/update-trust.json"
    private const val DOMAIN = "bnm-update-v1"
    private const val ALGORITHM = "ecdsa-p256-sha256"

    data class Result(val ok: Boolean, val message: String, val keyId: String = "")

    fun verify(context: Context, payloadJson: String, signature: JSONObject?): Result {
        return runCatching { verifyInternal(context, payloadJson, signature) }
            .getOrElse { Result(false, "更新签名校验异常：" + (it.message ?: it.javaClass.simpleName)) }
    }

    private fun verifyInternal(context: Context, payloadJson: String, signature: JSONObject?): Result {
        if (payloadJson.isBlank()) return Result(false, "更新元数据缺少 payloadJson")
        if (signature == null) return Result(false, "更新元数据缺少签名")
        if (signature.optString("algorithm") != ALGORITHM) return Result(false, "更新签名算法非法")
        val keyId = signature.optString("keyId", "").trim()
        if (keyId.isBlank()) return Result(false, "更新签名缺少 keyId")
        val trustText = runCatching {
            context.assets.open(TRUST_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull() ?: return Result(false, "更新信任库缺失")
        val trust = runCatching { JSONObject(trustText) }.getOrNull()
            ?: return Result(false, "更新信任库不是合法 JSON")
        val keys = trust.optJSONArray("keys") ?: return Result(false, "更新信任库缺少 keys")
        var record: JSONObject? = null
        for (index in 0 until keys.length()) {
            val candidate = keys.optJSONObject(index) ?: continue
            if (candidate.optString("keyId") == keyId) {
                record = candidate
                break
            }
        }
        if (record == null) return Result(false, "未知更新签名 keyId：$keyId")
        if (record.optString("status") != "active") return Result(false, "更新签名密钥不可用")
        if (record.optString("publisherId", "bnm") != "bnm") return Result(false, "更新签名 publisher 非官方")
        val publicKey = parsePublicKey(record.optString("publicKeySpkiPem", ""))
            ?: return Result(false, "更新信任库公钥无效")
        val signatureBytes = runCatching {
            Base64.decode(signature.optString("signature", ""), Base64.DEFAULT)
        }.getOrNull() ?: return Result(false, "更新签名 base64 无效")
        val message = "$DOMAIN\n$payloadJson".toByteArray(Charsets.UTF_8)
        val ok = runCatching {
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(message)
            verifier.verify(signatureBytes)
        }.getOrDefault(false)
        if (!ok) return Result(false, "更新元数据 ECDSA 签名验证失败")
        return Result(true, "ok", keyId)
    }

    private fun parsePublicKey(pem: String): PublicKey? = runCatching {
        val cleaned = pem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace(Regex("\\s+"), "")
        val der = Base64.decode(cleaned, Base64.DEFAULT)
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
    }.getOrNull()
}
