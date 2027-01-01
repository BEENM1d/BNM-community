package com.beenm.bnm.core

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Phase 2 plugin package verification (ECDSA P-256 / SHA-256).
 *
 * Signed bytes: UTF8("bnm-plugin-v2\n" + manifestSha256 + "\n" + treeSha256)
 * Tree digest:  UTF8("bnm-plugin-tree-v1\n") + for each sorted file (excluding
 *               plugin.sig.json): UTF8(relPath + NUL + size + NUL + fileSha256 + LF)
 *
 * Trust store: assets/security/plugin-trust.json. An empty store is fail-closed.
 */
object BnmPluginSignature {
    private const val TRUST_ASSET = "security/plugin-trust.json"
    private const val SIG_FILE = "plugin.sig.json"
    private const val SIG_TYPE = "bnm-plugin-signature"
    private const val SIG_ALGORITHM = "ecdsa-p256-sha256"
    private const val DOMAIN = "bnm-plugin-v2"
    private const val TREE_DOMAIN = "bnm-plugin-tree-v1\n"
    private const val MAX_SIG_BYTES = 16 * 1024
    private const val MAX_MANIFEST_BYTES = 256 * 1024
    private const val MAX_TREE_FILES = 4096
    private const val MAX_TREE_BYTES = 128L * 1024L * 1024L

    data class Result(
        val ok: Boolean,
        val message: String,
        val keyId: String = "",
        val publisher: String = "",
        val manifestSha256: String = "",
        val treeSha256: String = ""
    )

    fun verifyDirectory(context: Context, dir: File, trustStoreJson: String? = null): Result {
        return runCatching { verify(context, dir, trustStoreJson) }
            .getOrElse { Result(false, "插件签名校验异常：" + (it.message ?: it.javaClass.simpleName)) }
    }

    private fun verify(context: Context, dir: File, trustStoreJson: String?): Result {
        val root = dir.canonicalFile
        if (!root.isDirectory) return Result(false, "插件目录不存在")
        val manifestFile = File(root, "plugin.json")
        if (!manifestFile.isFile) return Result(false, "plugin.json 缺失")
        val manifestBytes = manifestFile.readBytes()
        if (manifestBytes.size > MAX_MANIFEST_BYTES) return Result(false, "plugin.json 过大")
        val manifest = runCatching { JSONObject(String(manifestBytes, Charsets.UTF_8)) }.getOrNull()
            ?: return Result(false, "plugin.json 不是合法 JSON")
        val publisher = manifest.optString("publisher", "").trim()
        if (publisher.isBlank()) return Result(false, "plugin.json 缺少 publisher")
        val manifestSha256 = sha256(manifestBytes)
        val tree = computeTree(root) ?: return Result(false, "插件树包含符号链接或超过大小限制")
        val treeSha256 = tree.second

        val sigFile = File(root, SIG_FILE)
        if (!sigFile.isFile) return Result(false, "缺少 $SIG_FILE（正式版要求插件签名）")
        if (sigFile.length() > MAX_SIG_BYTES) return Result(false, "plugin.sig.json 过大")
        val envelope = runCatching { JSONObject(sigFile.readText(Charsets.UTF_8)) }.getOrNull()
            ?: return Result(false, "plugin.sig.json 不是合法 JSON")
        if (envelope.optInt("schemaVersion", -1) != 1) return Result(false, "签名 schemaVersion 非法")
        if (envelope.optString("type") != SIG_TYPE) return Result(false, "签名类型非法")
        if (envelope.optString("algorithm") != SIG_ALGORITHM) return Result(false, "签名算法非法")
        val keyId = envelope.optString("keyId", "").trim()
        if (keyId.isBlank()) return Result(false, "签名缺少 keyId")
        if (envelope.optString("publisher") != publisher) return Result(false, "签名 publisher 与 manifest 不一致")
        if (envelope.optString("manifestSha256") != manifestSha256) return Result(false, "plugin.json 哈希与签名不一致")
        if (envelope.optString("treeSha256") != treeSha256) return Result(false, "插件树哈希与签名不一致")

        val trustText = trustStoreJson ?: runCatching {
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
        if (record == null) return Result(false, "未知发布者 keyId：$keyId")
        if (record.optString("status") != "active") return Result(false, "发布者密钥状态不可用：$keyId")
        if (record.optString("publisherId") != publisher) return Result(false, "publisher 与信任记录不一致")
        val publicKey = parsePublicKey(record.optString("publicKeySpkiPem", ""))
            ?: return Result(false, "信任记录公钥无效")
        val signatureBytes = runCatching { Base64.decode(envelope.optString("signature", ""), Base64.DEFAULT) }.getOrNull()
            ?: return Result(false, "签名 base64 无效")
        val message = "$DOMAIN\n$manifestSha256\n$treeSha256".toByteArray(Charsets.UTF_8)
        val ok = runCatching {
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(message)
            verifier.verify(signatureBytes)
        }.getOrDefault(false)
        if (!ok) return Result(false, "ECDSA P-256 签名验证失败")
        return Result(true, "ok", keyId, publisher, manifestSha256, treeSha256)
    }

    /** Returns Pair(fileCount, treeSha256) or null on symlink/oversize. */
    private fun computeTree(root: File): Pair<Int, String>? {
        val files = ArrayList<Pair<String, File>>()
        var totalBytes = 0L
        root.walkTopDown().forEach { file ->
            if (isSymlink(file)) return null
            if (file.isFile && file.name != SIG_FILE) {
                val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
                totalBytes += file.length()
                files += rel to file
                if (files.size > MAX_TREE_FILES || totalBytes > MAX_TREE_BYTES) return null
            }
        }
        files.sortBy { it.first }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(TREE_DOMAIN.toByteArray(Charsets.UTF_8))
        for ((rel, file) in files) {
            val fileSha = sha256(file.readBytes())
            val line = "$rel\u0000${file.length()}\u0000$fileSha\n"
            digest.update(line.toByteArray(Charsets.UTF_8))
        }
        return files.size to digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isSymlink(file: File): Boolean = runCatching {
        val mode = Os.lstat(file.absolutePath).st_mode
        OsConstants.S_ISLNK(mode)
    }.getOrDefault(false)

    private fun parsePublicKey(pem: String): PublicKey? = runCatching {
        val cleaned = pem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace(Regex("\\s+"), "")
        val der = Base64.decode(cleaned, Base64.DEFAULT)
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
    }.getOrNull()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
