package com.beenm.bnm.core

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Phase 2.5 official plugin-market manifest signature.
 *
 * Signed wrapper: { schemaVersion:1, payloadBase64, signature:{keyId,algorithm,signature} }
 * Signed bytes: UTF8("bnm-market-v1\n" + payloadJson). Release builds reject
 * unsigned/invalid official market manifests; debug keeps legacy compatibility.
 */
object BnmMarketSignature {
    private const val TRUST_ASSET = "security/plugin-trust.json"
    private const val DOMAIN = "bnm-market-v1"
    private const val ALGORITHM = "ecdsa-p256-sha256"

    data class Result(val ok: Boolean, val message: String, val payloadText: String = "")

    fun unwrap(context: Context, text: String): Result {
        return runCatching { unwrapInternal(context, text) }
            .getOrElse { Result(false, "市场清单签名校验异常：" + (it.message ?: it.javaClass.simpleName)) }
    }

    private fun unwrapInternal(context: Context, text: String): Result {
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return Result(false, "市场清单不是合法 JSON")
        val payloadBase64 = root.optString("payloadBase64", "")
        if (payloadBase64.isBlank()) {
            return if (BnmBuildPolicy.requirePluginSignature) {
                Result(false, "正式版市场清单缺少签名包装")
            } else {
                Result(true, "legacy unsigned manifest (debug)", text)
            }
        }
        val signature = root.optJSONObject("signature")
            ?: return Result(false, "市场清单缺少 signature")
        if (signature.optString("algorithm") != ALGORITHM) return Result(false, "市场清单签名算法非法")
        val keyId = signature.optString("keyId", "").trim()
        if (keyId.isBlank()) return Result(false, "市场清单签名缺少 keyId")
        val payloadText = runCatching {
            String(Base64.decode(payloadBase64, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: return Result(false, "市场清单 payloadBase64 无效")
        val trustText = runCatching {
            context.assets.open(TRUST_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull() ?: return Result(false, "插件信任库缺失")
        val trust = runCatching { JSONObject(trustText) }.getOrNull()
            ?: return Result(false, "插件信任库不是合法 JSON")
        val keys = trust.optJSONArray("keys") ?: return Result(false, "插件信任库缺少 keys")
        var record: JSONObject? = null
        for (index in 0 until keys.length()) {
            val candidate = keys.optJSONObject(index) ?: continue
            if (candidate.optString("keyId") == keyId) {
                record = candidate
                break
            }
        }
        if (record == null) return Result(false, "未知市场签名 keyId：$keyId")
        if (record.optString("status") != "active") return Result(false, "市场签名密钥不可用")
        if (record.optString("publisherId") != "bnm") return Result(false, "市场签名发布者非官方")
        val publicKey = parsePublicKey(record.optString("publicKeySpkiPem", ""))
            ?: return Result(false, "市场签名公钥无效")
        val signatureBytes = runCatching {
            Base64.decode(signature.optString("signature", ""), Base64.DEFAULT)
        }.getOrNull() ?: return Result(false, "市场签名 base64 无效")
        val message = "$DOMAIN\n$payloadText".toByteArray(Charsets.UTF_8)
        val ok = runCatching {
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(message)
            verifier.verify(signatureBytes)
        }.getOrDefault(false)
        if (!ok) return Result(false, "市场清单 ECDSA 签名验证失败")
        return Result(true, "ok", payloadText)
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
