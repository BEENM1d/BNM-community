package com.beenm.bnm.core.security

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.Handler
import android.os.Looper
import android.util.Log
import dalvik.system.BaseDexClassLoader
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.jar.JarFile
import java.util.zip.ZipFile
import com.beenm.bnm.BuildConfig

object SecurityForensics {
    private const val TAG = "BNM_Forensics"
    private const val PREF_NAME = "bnm_security"
    private const val KEY_LAST_FORENSICS = "last_forensics"
    private const val KEY_LAST_FORENSICS_SHORT = "last_forensics_short"
    private const val KEY_FORENSICS_SESSION = "forensics_session"
    private const val KEY_FORENSICS_RING = "forensics_ring"
    private const val CLIP_LABEL = "bnm_forensics"
    private val lastClipboardHash = AtomicInteger(0)
    private val suspiciousTokens = listOf(
        "signaturekiller",
        "apk_signature_killer",
        "killerapplication",
        "mt/signature",
        "origin542.apk",
        "srpatch",
        "guqing"
    )

    data class DumpOptions(
        val includeNativeRisk: Boolean = true,
        val autoCopy: Boolean = false
    )

    data class ApkTopology(
        val dexCount: Int,
        val soCount: Int,
        val suspiciousEntries: List<String>,
        val extraDexEntries: List<String>,
        val suspiciousSoEntries: List<String>,
        val suspiciousAssetEntries: List<String>,
        val suspiciousMetaEntries: List<String>,
        val error: String = ""
    )

    data class KnownTamperMarker(
        val marker: String,
        val detail: String
    )

    // 串行后台执行取证快照：启动期在 ContentProvider/Application.onCreate 里
    // 同步扫 APK ZipFile 会卡主线程（debug 构建 SECURITY_FORENSICS_AUTO_DUMP=true），
    // 这里统一丢到单线程池异步执行，保证启动与崩溃路径都不阻塞调用线程。
    private val forensicsExecutor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "bnm-forensics").apply { isDaemon = true }
        }
    }

    fun dumpStartupSnapshot(
        context: Context,
        stage: String,
        guardRisk: String? = null,
        startupRisk: String? = null,
        options: DumpOptions = DumpOptions()
    ) {
        if (!BuildConfig.SECURITY_FORENSICS_AUTO_DUMP) return
        val appContext = context.applicationContext ?: context
        forensicsExecutor.execute {
        runCatching {
            val apkPath = appContext.applicationInfo?.sourceDir.orEmpty()
            val resolvedGuardRisk = guardRisk ?: resolveGuardRisk(apkPath, options.includeNativeRisk)
            val resolvedStartupRisk = startupRisk ?: resolveStartupRisk(appContext, apkPath, options.includeNativeRisk)
            val signerDigests = resolveSignerDigests(appContext)
            val expectedSigner = runCatching { BuildConfig.EXPECTED_SIGNER_SHA256 }.getOrDefault("").lowercase(Locale.US)
            val signerMatchesExpected = expectedSigner.isNotBlank() && signerDigests.any { it.equals(expectedSigner, ignoreCase = true) }
            val topology = inspectApkTopology(apkPath)
            val runtimeAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
            val abiLibDirInApk = runtimeAbiToApkLibDir(runtimeAbi)
            val apkGuardSoHash = hashZipEntryIfExists(apkPath, "lib/$abiLibDirInApk/libo0Ooo0O0.so")
            val apkSentinelSoHash = hashZipEntryIfExists(apkPath, "lib/$abiLibDirInApk/libOoO0o00o.so")
            val apkV1Signers = readApkV1SignerDigests(apkPath)
            val apkV1MatchesExpected = expectedSigner.isNotBlank() && apkV1Signers.any { it.equals(expectedSigner, ignoreCase = true) }
            val dexPath = resolveDexPathSummary(appContext.classLoader)
            val processName = resolveProcessName(appContext)
            val applicationClass = appContext.applicationInfo?.className.orEmpty().ifBlank { "none" }
            val textInclusionStrategyPresent = classExists("android.text.Layout\$TextInclusionStrategy")
            val sdkInt = Build.VERSION.SDK_INT
            val release = Build.VERSION.RELEASE.orEmpty()
            val abi = Build.SUPPORTED_ABIS.joinToString(",")
            val is64Bit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Process.is64Bit() else false
            val nativeLibDir = appContext.applicationInfo?.nativeLibraryDir.orEmpty()
            val guardSoHash = hashIfExists(File(nativeLibDir, "libo0Ooo0O0.so"))
            val sentinelSoHash = hashIfExists(File(nativeLibDir, "libOoO0o00o.so"))
            val mapsLibPaths = readProcSelfMapsLibPaths(
                listOf("libo0Ooo0O0.so", "libOoO0o00o.so")
            )
            val guardSelf = runCatching { oO0OooO0.selfDescribe() }.getOrDefault("")
            val sentinelSelf = runCatching { Oo0oO0o0.selfDescribe() }.getOrDefault("")
            val probeA = runCatching { oO0OooO0.probe(System.nanoTime()) }.getOrDefault(0L)
            val probeB = runCatching { oO0OooO0.probe(System.nanoTime() xor 0x9E3779B97F4A7C15UL.toLong()) }.getOrDefault(0L)
            val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val pid = Process.myPid()
            val uid = Process.myUid()
            val sessionId = ensureSessionId(appContext, stage, now, pid)

            val fullReport = buildString {
                appendLine("forensics_session=$sessionId")
                appendLine("forensics_time=$now")
                appendLine("stage=$stage")
                appendLine("package=${appContext.packageName}")
                appendLine("process=$processName")
                appendLine("pid=$pid uid=$uid")
                appendLine("sdkInt=$sdkInt release=$release is64Bit=$is64Bit")
                appendLine("abis=$abi")
                appendLine("runtimeAbi=$runtimeAbi")
                appendLine("apkPath=$apkPath")
                appendLine("nativeLibDir=$nativeLibDir")
                appendLine("so.guard.hash=$guardSoHash")
                appendLine("so.sentinel.hash=$sentinelSoHash")
                appendLine("mapsLibPaths=${mapsLibPaths.joinToString("|")}")
                appendLine("guardSelf=$guardSelf")
                appendLine("sentinelSelf=$sentinelSelf")
                appendLine("probeA=$probeA probeB=$probeB")
                appendLine("apk.libDir=$abiLibDirInApk")
                appendLine("apk.so.guard.hash=$apkGuardSoHash")
                appendLine("apk.so.sentinel.hash=$apkSentinelSoHash")
                appendLine("apk.v1Signers=${apkV1Signers.joinToString(",")}")
                appendLine("apk.v1MatchesExpected=$apkV1MatchesExpected")
                appendLine("applicationClass=$applicationClass")
                appendLine("guardRisk=$resolvedGuardRisk")
                appendLine("startupRisk=$resolvedStartupRisk")
                appendLine("textInclusionStrategyPresent=$textInclusionStrategyPresent")
                appendLine("expectedSigner=$expectedSigner")
                appendLine("signerMatchesExpected=$signerMatchesExpected")
                appendLine("signers=${signerDigests.joinToString(",")}")
                appendLine("dexPath=$dexPath")
                appendLine("apk.dexCount=${topology.dexCount}")
                appendLine("apk.soCount=${topology.soCount}")
                appendLine("apk.extraDex=${topology.extraDexEntries.joinToString(",")}")
                appendLine("apk.suspiciousSo=${topology.suspiciousSoEntries.joinToString(",")}")
                appendLine("apk.suspiciousAssets=${topology.suspiciousAssetEntries.joinToString(",")}")
                appendLine("apk.suspiciousMeta=${topology.suspiciousMetaEntries.joinToString(",")}")
                appendLine("apk.suspiciousEntries=${topology.suspiciousEntries.joinToString(",")}")
                appendLine("apk.error=${topology.error}")
            }.trim()

            val shortSummary = buildShortSummary(
                stage = stage,
                guardRisk = resolvedGuardRisk,
                startupRisk = resolvedStartupRisk,
                signer = signerDigests.firstOrNull().orEmpty(),
                topology = topology
            )

            val importantBlock = buildString {
                appendLine("stage=$stage time=$now")
                appendLine("sdkInt=$sdkInt release=$release is64Bit=$is64Bit")
                appendLine("abis=$abi")
                appendLine("runtimeAbi=$runtimeAbi")
                appendLine("apkPath=$apkPath")
                appendLine("nativeLibDir=$nativeLibDir")
                appendLine("so.guard.hash=$guardSoHash so.sentinel.hash=$sentinelSoHash")
                if (mapsLibPaths.isNotEmpty()) appendLine("mapsLibPaths=${mapsLibPaths.joinToString("|")}")
                if (guardSelf.isNotBlank()) appendLine("guardSelf=$guardSelf")
                if (sentinelSelf.isNotBlank()) appendLine("sentinelSelf=$sentinelSelf")
                appendLine("probeA=$probeA probeB=$probeB")
                appendLine("apk.libDir=$abiLibDirInApk apk.so.guard.hash=$apkGuardSoHash apk.so.sentinel.hash=$apkSentinelSoHash")
                appendLine("apk.v1Signers=${apkV1Signers.joinToString(",")} apk.v1MatchesExpected=$apkV1MatchesExpected")
                appendLine("expectedSigner=${expectedSigner.ifBlank { "none" }} signerMatchesExpected=$signerMatchesExpected")
                appendLine("signers=${signerDigests.joinToString(",")}")
                appendLine("guardRisk=$resolvedGuardRisk")
                appendLine("startupRisk=$resolvedStartupRisk")
                appendLine("apk.dexCount=${topology.dexCount} apk.soCount=${topology.soCount}")
                if (topology.suspiciousEntries.isNotEmpty()) {
                    appendLine("apk.suspiciousEntries=${topology.suspiciousEntries.joinToString(",")}")
                }
                if (topology.error.isNotBlank()) appendLine("apk.error=${topology.error}")
            }.trim()

            persist(appContext, fullReport, shortSummary, sessionId, stage, shortSummary, importantBlock)
            if (resolvedGuardRisk != "ok" || resolvedStartupRisk != "ok" || topology.suspiciousEntries.isNotEmpty()) {
                Log.e(TAG, fullReport)
            } else {
                Log.i(TAG, fullReport)
            }
            if (options.autoCopy) {
                val combined = loadCombinedReport(appContext, sessionId)
                copyIfChanged(appContext, combined)
            }
        }.onFailure { err ->
            Log.w(TAG, "forensics dump failed stage=$stage err=${err.message}")
        }
        }
    }

    fun detectKnownTamperMarker(apkPath: String): KnownTamperMarker? {
        if (apkPath.isBlank()) return null
        val apk = File(apkPath)
        if (!apk.exists()) return null
        return runCatching {
            ZipFile(apk).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toList()
                val lowers = entries.map { it.lowercase(Locale.US) }
                val dexEntries = entries.filter { it == "classes.dex" || Regex("""classes\d+\.dex""").matches(it) }
                val hasExtraDex = dexEntries.any { it != "classes.dex" }
                val hasSignatureKillerSo = lowers.any { it.startsWith("lib/") && it.contains("signaturekiller") && it.endsWith(".so") }
                val hasOriginApk = lowers.any { it.startsWith("assets/") && it.contains("origin") && it.endsWith(".apk") }
                val hasGuqingMeta = lowers.any { it.startsWith("meta-inf/") && it.contains("guqing") }
                val hasKillerEntry = lowers.any { it.contains("killerapplication") || it.contains("apksignaturekillerex") }
                val hasClasses2Marker = hasDexStringMarker(apkPath, "classes2.dex", "Lbin/mt/signature/KillerApplication")

                if (hasSignatureKillerSo || hasOriginApk || hasGuqingMeta || hasKillerEntry || (hasExtraDex && hasClasses2Marker)) {
                    val detail = buildString {
                        append("extraDex=").append(hasExtraDex)
                        append(",sigSo=").append(hasSignatureKillerSo)
                        append(",originApk=").append(hasOriginApk)
                        append(",guqing=").append(hasGuqingMeta)
                        append(",killerEntry=").append(hasKillerEntry)
                        append(",classes2Marker=").append(hasClasses2Marker)
                    }
                    return@use KnownTamperMarker("known-signature-killer-artifact", detail)
                }
                null
            }
        }.getOrNull()
    }

    private fun hasDexStringMarker(apkPath: String, dexEntry: String, marker: String): Boolean {
        return runCatching {
            ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry(dexEntry) ?: return@use false
                zip.getInputStream(entry).use { input ->
                    val max = 2 * 1024 * 1024
                    val buf = ByteArray(64 * 1024)
                    var total = 0
                    val out = ByteArray(max)
                    while (total < max) {
                        val toRead = minOf(buf.size, max - total)
                        val read = input.read(buf, 0, toRead)
                        if (read <= 0) break
                        System.arraycopy(buf, 0, out, total, read)
                        total += read
                    }
                    if (total <= 0) return@use false
                    val text = String(out, 0, total, Charsets.ISO_8859_1)
                    text.contains(marker)
                }
            }
        }.getOrDefault(false)
    }

    private fun resolveGuardRisk(apkPath: String, includeNativeRisk: Boolean): String {
        if (!includeNativeRisk || apkPath.isBlank()) return "skip"
        val risk = runCatching { oO0OooO0.detectRisk(apkPath) }.getOrDefault("native:guard-check-failed")
        return normalizeRisk(risk)
    }

    private fun resolveStartupRisk(context: Context, apkPath: String, includeNativeRisk: Boolean): String {
        if (!includeNativeRisk || apkPath.isBlank()) return "skip"
        val risk = runCatching {
            Oo0oO0o0.detectStartupRisk(
                context = context,
                apkPath = apkPath,
                allowDebuggable = BuildConfig.DEBUG,
                requirePayload = BuildConfig.ENABLE_PAYLOAD_LOADER
            )
        }.getOrDefault("native:sentinel-check-failed")
        return normalizeRisk(risk)
    }

    private fun normalizeRisk(raw: String): String {
        if (raw.isBlank()) return "ok"
        return raw.take(180)
    }

    private fun resolveSignerDigests(context: Context): List<String> {
        return runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                info.signingInfo?.apkContentsSigners?.toList().orEmpty()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.toList().orEmpty()
            }
            signatures.map { sig ->
                sha256Hex(sig.toByteArray())
            }.distinct().ifEmpty { listOf("none") }
        }.getOrElse { listOf("none:${it.javaClass.simpleName}") }
    }

    private fun inspectApkTopology(apkPath: String): ApkTopology {
        if (apkPath.isBlank()) return ApkTopology(0, 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "apk-path-empty")
        val apkFile = File(apkPath)
        if (!apkFile.exists()) {
            return ApkTopology(0, 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "apk-not-found")
        }
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toList()
                val lowerEntries = entries.map { it.lowercase(Locale.US) }
                val dexEntries = entries.filter { it == "classes.dex" || Regex("""classes\d+\.dex""").matches(it) }
                val extraDexEntries = dexEntries.filter { it != "classes.dex" }
                val soEntries = entries.filter { it.startsWith("lib/") && it.endsWith(".so") }
                val suspiciousEntries = mutableListOf<String>()
                lowerEntries.forEachIndexed { index, lower ->
                    if (suspiciousTokens.any { lower.contains(it) }) {
                        suspiciousEntries += entries[index]
                    }
                }
                if (extraDexEntries.isNotEmpty()) {
                    suspiciousEntries += "extra-dex:${extraDexEntries.joinToString("|")}"
                }
                val suspiciousSoEntries = soEntries.filter {
                    val lower = it.lowercase(Locale.US)
                    lower.contains("signaturekiller") || lower.contains("srpatch")
                }
                val suspiciousAssetEntries = entries.filter {
                    val lower = it.lowercase(Locale.US)
                    lower.startsWith("assets/") && (lower.contains("origin") && lower.endsWith(".apk"))
                }
                val suspiciousMetaEntries = entries.filter {
                    val lower = it.lowercase(Locale.US)
                    lower.startsWith("meta-inf/") && (lower.contains("guqing") || lower.contains("signaturekiller"))
                }
                suspiciousEntries += suspiciousSoEntries
                suspiciousEntries += suspiciousAssetEntries
                suspiciousEntries += suspiciousMetaEntries
                ApkTopology(
                    dexCount = dexEntries.size,
                    soCount = soEntries.size,
                    suspiciousEntries = suspiciousEntries.distinct().take(16),
                    extraDexEntries = extraDexEntries.take(8),
                    suspiciousSoEntries = suspiciousSoEntries.take(8),
                    suspiciousAssetEntries = suspiciousAssetEntries.take(8),
                    suspiciousMetaEntries = suspiciousMetaEntries.take(8)
                )
            }
        }.getOrElse {
            ApkTopology(0, 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "zip-read-failed:${it.javaClass.simpleName}")
        }
    }

    private fun resolveDexPathSummary(classLoader: ClassLoader?): String {
        if (classLoader == null) return "classLoader=null"
        val fallback = classLoader.toString().replace('\n', ' ').take(720)
        if (classLoader !is BaseDexClassLoader) return fallback
        return runCatching {
            val pathListField = BaseDexClassLoader::class.java.getDeclaredField("pathList")
            pathListField.isAccessible = true
            val pathList = pathListField.get(classLoader) ?: return@runCatching fallback
            val dexElementsField = pathList.javaClass.getDeclaredField("dexElements")
            dexElementsField.isAccessible = true
            val dexElements = dexElementsField.get(pathList) as? Array<*> ?: return@runCatching fallback
            val elementPaths = dexElements.mapNotNull { element ->
                if (element == null) return@mapNotNull null
                runCatching {
                    val dexFileField = element.javaClass.getDeclaredField("dexFile")
                    dexFileField.isAccessible = true
                    val dexFile = dexFileField.get(element)
                    val getName = dexFile?.javaClass?.getDeclaredMethod("getName")
                    getName?.isAccessible = true
                    getName?.invoke(dexFile)?.toString()
                }.getOrNull() ?: runCatching {
                    val pathField = element.javaClass.getDeclaredField("path")
                    pathField.isAccessible = true
                    pathField.get(element)?.toString()
                }.getOrNull()
            }.filter { it.isNotBlank() }
            if (elementPaths.isEmpty()) fallback else elementPaths.joinToString("|").take(1200)
        }.getOrDefault(fallback)
    }

    private fun resolveProcessName(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName().orEmpty().ifBlank { context.packageName }
        }
        val reflected = runCatching {
            val clz = Class.forName("android.app.ActivityThread")
            val method = clz.getDeclaredMethod("currentProcessName")
            method.isAccessible = true
            method.invoke(null) as? String
        }.getOrNull()
        return reflected.orEmpty().ifBlank { context.packageName }
    }

    private fun classExists(name: String): Boolean {
        return runCatching {
            Class.forName(name)
            true
        }.getOrDefault(false)
    }

    private fun buildShortSummary(
        stage: String,
        guardRisk: String,
        startupRisk: String,
        signer: String,
        topology: ApkTopology
    ): String {
        val suspicious = if (topology.suspiciousEntries.isEmpty()) "none"
        else topology.suspiciousEntries.joinToString("|").take(200)
        val signerShort = signer.takeLast(16).ifBlank { "none" }
        return buildString {
            append("stage=").append(stage)
            append(";guard=").append(guardRisk.take(72))
            append(";startup=").append(startupRisk.take(72))
            append(";signer=*").append(signerShort)
            append(";dex=").append(topology.dexCount)
            append(";so=").append(topology.soCount)
            append(";sus=").append(suspicious)
        }.take(380)
    }

    private fun persist(
        context: Context,
        full: String,
        short: String,
        sessionId: String,
        stage: String,
        stageShort: String,
        stageImportant: String
    ) {
        runCatching {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_FORENSICS_RING, "").orEmpty()
            val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            val entry = buildString {
                appendLine("[$stamp] $stage")
                appendLine(stageShort)
                appendLine(stageImportant)
                appendLine()
            }
            val updated = (existing + entry).takeLast(12_000)
            prefs
                .edit()
                .putString(KEY_LAST_FORENSICS, full.take(16_000))
                .putString(KEY_LAST_FORENSICS_SHORT, short.take(512))
                .putString(KEY_FORENSICS_SESSION, sessionId.take(96))
                .putString(KEY_FORENSICS_RING, updated)
                .apply()
        }
    }

    private fun copyIfChanged(context: Context, text: String) {
        val hash = text.hashCode()
        synchronized(lastClipboardHash) {
            if (lastClipboardHash.get() == hash) return
            lastClipboardHash.set(hash)
        }
        val cm = runCatching {
            context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        }.getOrNull() ?: return

        val payload = text.take(14_000)
        val doCopy = {
            runCatching {
                cm.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, payload))
            }.onFailure {
                Log.w(TAG, "copyIfChanged failed", it)
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            doCopy()
            return
        }

        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                doCopy()
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await(2500, TimeUnit.MILLISECONDS) }
    }

    private fun sha256Hex(input: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return digest.joinToString(separator = "") { "%02x".format(it) }
    }

    private fun hashIfExists(file: File): String {
        if (!file.exists() || !file.isFile) return "missing"
        return runCatching { fnv1a64Hex(file) }.getOrDefault("err")
    }

    // Match native Hash64Hex() (FNV-1a 64-bit, lowercase hex without padding).
    private fun fnv1a64Hex(file: File): String {
        var hash = 14695981039346656037UL
        val prime = 1099511628211UL
        val buf = ByteArray(8192)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                for (i in 0 until read) {
                    hash = hash xor (buf[i].toUByte().toULong())
                    hash *= prime
                }
            }
        }
        return hash.toString(16)
    }

    private fun readProcSelfMapsLibPaths(needles: List<String>): List<String> {
        return runCatching {
            val lowerNeedles = needles.map { it.lowercase(Locale.US) }
            val out = linkedSetOf<String>()
            File("/proc/self/maps").useLines { lines ->
                lines.forEach { line ->
                    val lower = line.lowercase(Locale.US)
                    if (!lowerNeedles.any { lower.contains(it) }) return@forEach
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.isEmpty()) return@forEach
                    val path = parts.lastOrNull().orEmpty()
                    if (path.contains("/")) out += path
                }
            }
            out.take(8)
        }.getOrDefault(emptyList())
    }

    private fun runtimeAbiToApkLibDir(runtimeAbi: String): String {
        val abi = runtimeAbi.lowercase(Locale.US)
        return when {
            abi == "arm64-v8a" -> "arm64-v8a"
            abi == "armeabi-v7a" -> "armeabi-v7a"
            abi == "x86_64" -> "x86_64"
            abi == "x86" -> "x86"
            else -> runtimeAbi.ifBlank { "unknown" }
        }
    }

    private fun hashZipEntryIfExists(apkPath: String, entryName: String): String {
        if (apkPath.isBlank()) return "apk-empty"
        return runCatching {
            ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry(entryName) ?: return@use "missing"
                zip.getInputStream(entry).use { input ->
                    var hash = 14695981039346656037UL
                    val prime = 1099511628211UL
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        for (i in 0 until read) {
                            hash = hash xor (buf[i].toUByte().toULong())
                            hash *= prime
                        }
                    }
                    hash.toString(16)
                }
            }
        }.getOrDefault("err")
    }

    private fun readApkV1SignerDigests(apkPath: String): List<String> {
        if (apkPath.isBlank()) return listOf("apk-empty")
        return runCatching {
            JarFile(apkPath, true).use { jar ->
                val entry = jar.getJarEntry("classes.dex") ?: jar.getJarEntry("AndroidManifest.xml")
                if (entry == null) return@use listOf("missing")
                // Must fully read to trigger certificate collection.
                jar.getInputStream(entry).use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                    }
                }
                val certs = entry.certificates?.toList().orEmpty()
                if (certs.isEmpty()) return@use listOf("none")
                certs.map { cert ->
                    sha256Hex(cert.encoded)
                }.distinct()
            }
        }.getOrElse { err ->
            listOf("err:${err.javaClass.simpleName}")
        }
    }

    private fun ensureSessionId(context: Context, stage: String, now: String, pid: Int): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val current = prefs.getString(KEY_FORENSICS_SESSION, "").orEmpty()
        val shouldRotate = stage == "provider_entry" || stage == "app_entry" || current.isBlank()
        if (!shouldRotate) return current
        val newId = "${now.replace(' ', 'T')}_pid$pid"
        runCatching {
            prefs.edit()
                .putString(KEY_FORENSICS_SESSION, newId.take(96))
                .putString(KEY_FORENSICS_RING, "")
                .apply()
        }
        return newId
    }

    private fun loadCombinedReport(context: Context, sessionId: String): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val ring = prefs.getString(KEY_FORENSICS_RING, "").orEmpty()
        val lastFull = prefs.getString(KEY_LAST_FORENSICS, "").orEmpty()
        // Make clipboard useful even if ring is empty (first copy call).
        return buildString {
            appendLine("BNM_Forensics combined")
            appendLine("session=$sessionId")
            appendLine()
            if (ring.isNotBlank()) {
                appendLine("[timeline]")
                appendLine(ring.trim())
                appendLine()
            }
            if (lastFull.isNotBlank()) {
                appendLine("[last_full]")
                appendLine(lastFull.trim())
            }
        }.trim().take(14_000)
    }
}
