package com.beenm.bnm.core.security

import android.content.Context
import android.os.Build
import com.beenm.bnm.BuildConfig
import dalvik.system.DexClassLoader
import dalvik.system.InMemoryDexClassLoader
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object PayloadRuntime {
    private val PAYLOAD_AES_MAGIC = byteArrayOf(
        0x42, 0x4e, 0x4d, 0x50, 0x32, 0x41, 0x45, 0x53
    )
    private const val PAYLOAD_AES_SALT_SIZE = 16
    private const val PAYLOAD_AES_NONCE_SIZE = 12
    private const val PAYLOAD_AES_HEADER_SIZE = 8 + PAYLOAD_AES_SALT_SIZE + PAYLOAD_AES_NONCE_SIZE
    private const val PAYLOAD_AES_GCM_TAG_BITS = 128
    private const val LEGACY_DEX_PREFIX = "p_"
    private const val LEGACY_DEX_SUFFIX = ".dex"
    private val wipeRandom = SecureRandom()

    private data class LoadedPayload(
        val loader: ClassLoader,
        val checkMethod: Method,
        val demoMethod: Method?,
        val policyFetchMethod: Method?
    )

    private data class DexLoadResult(
        val loader: ClassLoader
    )

    @Volatile
    private var checkMethod: Method? = null

    @Volatile
    private var demoMethod: Method? = null

    @Volatile
    private var policyFetchMethod: Method? = null

    @Volatile
    private var initError: String? = null

    private fun packIntegrity(detail: String): String = "c1009:${detail.take(96)}"

    fun init(context: Context) {
        if (!BuildConfig.ENABLE_PAYLOAD_LOADER) return
        if (checkMethod != null) return
        synchronized(this) {
            if (checkMethod != null) return
            if (initError != null) return
            val loadedPayload = runCatching { loadPayload(context) }.getOrNull()
            if (loadedPayload == null) {
                initError = "native:payload-load-failed"
                return
            }
            checkMethod = loadedPayload.checkMethod
            demoMethod = loadedPayload.demoMethod
            policyFetchMethod = loadedPayload.policyFetchMethod
        }
    }

    fun evaluateRisk(context: Context): String? {
        if (!BuildConfig.ENABLE_PAYLOAD_LOADER) return null
        if (checkMethod == null && initError == null) {
            init(context)
        }
        initError?.let { return packIntegrity(it) }
        val method = checkMethod ?: return packIntegrity("payload:check-missing")
        return runCatching {
            (method.invoke(null, context, BuildConfig.DEBUG) as? String).orEmpty()
        }.getOrElse {
            initError = "native:payload-invoke-failed"
            packIntegrity("native:payload-invoke-failed")
        }
    }

    fun getError(): String? = initError

    fun demoProof(context: Context, seed: String): String {
        if (!BuildConfig.ENABLE_PAYLOAD_LOADER) return "payload:disabled"
        if (checkMethod == null && initError == null) {
            init(context)
        }
        val method = demoMethod ?: return initError ?: "payload:demo-unavailable"
        return runCatching {
            (method.invoke(null, seed) as? String).orEmpty()
        }.getOrElse {
            "payload:demo-invoke-failed"
        }
    }

    fun fetchPolicy(endpoint: String, apkMd5: String): Result<String> {
        if (!BuildConfig.ENABLE_PAYLOAD_LOADER) {
            return Result.failure(IllegalStateException("payload:disabled"))
        }
        val method = policyFetchMethod
            ?: return Result.failure(IllegalStateException(initError ?: "payload:policy-unavailable"))
        return runCatching {
            val value = method.invoke(null, endpoint, apkMd5, "")
            value as? String ?: error("payload:policy-response-type-invalid")
        }
    }

    private fun loadPayload(context: Context): LoadedPayload {
        val assetName = BuildConfig.PAYLOAD_ASSET_NAME
        if (assetName.isBlank()) error("payload asset name is empty")
        val encrypted = context.assets.open(assetName).use { it.readBytes() }
        if (encrypted.isEmpty()) error("payload data empty")
        try {
            val decrypted = decryptPayload(context, encrypted)
            try {
                val loadResult = createDexLoader(context, decrypted)
                val loader = loadResult.loader
                val clazz = loader.loadClass("com.beenm.bnm.payload.PayloadGate")
                val check = clazz.getMethod("check", Context::class.java, Boolean::class.javaPrimitiveType)
                val demo = runCatching {
                    loader.loadClass("com.beenm.bnm.payload.PayloadDemo")
                        .getMethod("proof", String::class.java)
                }.getOrNull()
                val policyFetch = runCatching {
                    loader.loadClass("com.beenm.bnm.payload.UpdatePolicyPayload")
                        .getMethod("fetch", String::class.java, String::class.java, String::class.java)
                }.getOrNull()
                return LoadedPayload(
                    loader = loader,
                    checkMethod = check,
                    demoMethod = demo,
                    policyFetchMethod = policyFetch
                )
            } finally {
                decrypted.fill(0)
            }
        } finally {
            encrypted.fill(0)
        }
    }

    private fun createDexLoader(context: Context, dexBytes: ByteArray): DexLoadResult {
        val parent = context.classLoader
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Use a dedicated copy for in-memory loading, then clear the caller buffer.
            val inMemoryCopy = dexBytes.copyOf()
            return DexLoadResult(
                loader = InMemoryDexClassLoader(ByteBuffer.wrap(inMemoryCopy), parent)
            )
        }
        val dir = File(context.codeCacheDir, "p").apply { mkdirs() }
        cleanupLegacyDexArtifacts(dir, keepFileName = null)

        val dexFile = File(dir, "$LEGACY_DEX_PREFIX${newLegacyDexId()}$LEGACY_DEX_SUFFIX")
        dexFile.writeBytes(dexBytes)
        cleanupLegacyDexArtifacts(dir, keepFileName = dexFile.name)
        return DexLoadResult(
            loader = DexClassLoader(
                dexFile.absolutePath,
                dir.absolutePath,
                null,
                parent
            )
        )
    }

    private fun decryptPayload(context: Context, encrypted: ByteArray): ByteArray {
        if (
            encrypted.size < PAYLOAD_AES_HEADER_SIZE ||
            !encrypted.copyOfRange(0, PAYLOAD_AES_MAGIC.size).contentEquals(PAYLOAD_AES_MAGIC)
        ) {
            error("payload aes header missing")
        }

        val saltStart = PAYLOAD_AES_MAGIC.size
        val nonceStart = saltStart + PAYLOAD_AES_SALT_SIZE
        val cipherStart = nonceStart + PAYLOAD_AES_NONCE_SIZE
        if (encrypted.size <= cipherStart) error("payload aes data empty")

        val salt = encrypted.copyOfRange(saltStart, nonceStart)
        val nonce = encrypted.copyOfRange(nonceStart, cipherStart)
        val cipherData = encrypted.copyOfRange(cipherStart, encrypted.size)
        val apkPath = context.applicationInfo?.sourceDir ?: ""
        SecurityPeerAttestation.validateFromMainProcess(context)?.let {
            error("payload peer attestation failed")
        }
        SecurityCapability.invalidate()
        val capability = SecurityCapability.currentOrIssue(context, apkPath)
        if (capability.isNullOrBlank()) error("payload capability unavailable")
        if (!capability.matches(Regex("^[0-9a-fA-F]{8,128}$"))) {
            error("payload capability malformed")
        }
        val material = Oo0oO0o0.derivePayloadMaterial(context, apkPath)
        if (material.isBlank()) error("payload key material unavailable")

        val key = derivePayloadAesKey(
            material = material,
            salt = salt,
            packageName = context.packageName
        )
        val aad = buildPayloadAad(context.packageName, material)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(PAYLOAD_AES_GCM_TAG_BITS, nonce)
            )
            cipher.updateAAD(aad)
            return cipher.doFinal(cipherData)
        } finally {
            SecurityCapability.invalidate()
            key.fill(0)
            aad.fill(0)
            salt.fill(0)
            nonce.fill(0)
            cipherData.fill(0)
        }
    }

    private fun cleanupLegacyDexArtifacts(dir: File, keepFileName: String?) {
        val files = dir.listFiles().orEmpty()
        for (file in files) {
            if (!file.isFile) continue
            if (!file.name.startsWith(LEGACY_DEX_PREFIX) || !file.name.endsWith(LEGACY_DEX_SUFFIX)) continue
            if (!keepFileName.isNullOrBlank() && file.name == keepFileName) continue
            overwriteAndDeleteQuiet(file)
        }
    }

    private fun overwriteAndDeleteQuiet(file: File) {
        runCatching {
            val length = file.length()
            if (length > 0L) {
                FileOutputStream(file, false).use { out ->
                    val buffer = ByteArray(4096)
                    var remaining = length
                    while (remaining > 0L) {
                        wipeRandom.nextBytes(buffer)
                        val chunk = minOf(remaining.toInt(), buffer.size)
                        out.write(buffer, 0, chunk)
                        remaining -= chunk
                    }
                    out.flush()
                }
            }
        }
        runCatching { file.delete() }
    }

    private fun newLegacyDexId(): String {
        val random = ByteArray(6)
        wipeRandom.nextBytes(random)
        val randomHex = random.joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
        return randomHex + "_" + System.nanoTime().toString(16)
    }

    private fun derivePayloadAesKey(material: String, salt: ByteArray, packageName: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(material.toByteArray(Charsets.UTF_8))
        md.update(0x7c) // '|'
        md.update(BuildConfig.PAYLOAD_KDF_LABEL.toByteArray(Charsets.UTF_8))
        md.update(0x7c)
        md.update(packageName.toByteArray(Charsets.UTF_8))
        md.update(0x7c)
        md.update(salt)
        return md.digest()
    }

    private fun buildPayloadAad(packageName: String, material: String): ByteArray {
        return (BuildConfig.PAYLOAD_KDF_LABEL + "|" + packageName + "|" + material).toByteArray(Charsets.UTF_8)
    }

}
