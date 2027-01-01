import java.io.File
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Properties
import java.util.UUID
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipFile
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val skipNativeBuild = providers.gradleProperty("skipNativeBuild")
    .map(String::toBoolean)
    .orElse(false)
    .get()

// open-core build edition:
//   official  = full private build (BCT + network/API features, app/src/official)
//   community = public build (no BCT, no network/API features, app/src/community)
val bnmEdition = (
    providers.gradleProperty("bnmEdition").orNull
        ?: if (file("src/official/java").exists()) "official" else "community"
    ).trim().lowercase()
if (bnmEdition != "official" && bnmEdition != "community") {
    throw GradleException("Unknown bnmEdition=$bnmEdition (expected official or community)")
}
val isCommunityEdition = bnmEdition == "community"

val payloadKotlinc by configurations.creating

val keyProperties = Properties().apply {
    val file = rootProject.file("key.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val obfuscationDictionaryFile = project.file("obfuscation-dictionary.txt")
val nativeSinkReportFile = layout.buildDirectory.file("reports/native-sink/native-sink-report.txt")
val payloadAutoSrcDir = project.file("payload-src-auto")
val payloadMigrateReportFile = layout.buildDirectory.file("reports/payload-migrate/report.txt")
val payloadDemoReportFile = layout.buildDirectory.file("reports/payload-demo/report.txt")
val protectedPayloadAssetDir = layout.buildDirectory.dir("generated/payload-assets/protectedRelease")

/** 设备端插件编译器用的全量 App 类索引目录（产出 assets/compiler/bnm-app-api.jar） */
val bnmAppApiAssetDir = layout.buildDirectory.dir("generated/plugin-api-assets")

/**
 * 把当前 App 的全部 class 打成 bnm-app-api.jar 随包发布。
 * 作用：手机上的 ECJ 只有"契约 + Android API"时，编译引用 App 内部类（如 plugins.overlay_shell.*）会失败；
 * 带上这份索引后，**任何内置插件的源码都能在设备上直接编译**（运行时仍按 child-first 只让被改的类走插件 dex）。
 */
val generateBnmAppApiJar by tasks.registering {
    description = "Bundle all app classes into assets/compiler/bnm-app-api.jar for on-device plugin compilation."
    onlyIf { !isCommunityEdition }
    val classesDir = layout.buildDirectory.dir("tmp/kotlin-classes/debug")
    val outDir = bnmAppApiAssetDir
    inputs.dir(classesDir)
    outputs.dir(outDir)
    dependsOn("compileDebugKotlin")
    doLast {
        val src = classesDir.get().asFile
        if (!src.isDirectory) throw GradleException("classes dir not found: " + src.absolutePath)
        val out = File(outDir.get().asFile, "compiler").apply { mkdirs() }
        val jarFile = File(out, "bnm-app-api.jar")
        if (jarFile.exists()) jarFile.delete()
        ant.withGroovyBuilder { "jar"("destfile" to jarFile, "basedir" to src) }
        logger.lifecycle("bnm-app-api.jar: " + jarFile.length() / 1024 + " KB -> " + jarFile.absolutePath)
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(generateBnmAppApiJar)
}
val protectedPayloadAssetName = "payload/core.bin"
val payloadKdfLabel = "BNM-PAYLOAD-V2"
val payloadAesMagic = byteArrayOf(0x42, 0x4e, 0x4d, 0x50, 0x32, 0x41, 0x45, 0x53) // BNMP2AES
val payloadAesSaltSize = 16
val payloadAesNonceSize = 12
val payloadAesHeaderSize = payloadAesMagic.size + payloadAesSaltSize + payloadAesNonceSize
val payloadBindPackage = "com.beenm.bnm"
val releaseMinifyEnabled = false
val releaseShrinkResourcesEnabled = false
val baseAppVersionName = "1.0"

fun runProjectCommand(vararg args: String): String? {
    return runCatching {
        val process = ProcessBuilder(*args)
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().use { it.readText().trim() }
            .takeIf { process.waitFor() == 0 && it.isNotBlank() }
    }.getOrNull()
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.reader(Charsets.UTF_8).use { load(it) }
    }
}

fun resolveAutoVersionPatch(): Int {
    val envCandidates = listOf(
        providers.environmentVariable("BNM_RELEASE_PATCH").orNull,
        providers.environmentVariable("BUILD_NUMBER").orNull
    )
    val gitCount = runProjectCommand("git", "rev-list", "--count", "HEAD")
    return (envCandidates + gitCount)
        .firstNotNullOfOrNull { value -> value?.trim()?.toIntOrNull() }
        ?.coerceAtLeast(1)
        ?: 1
}

val autoVersionPatch = resolveAutoVersionPatch()
val autoVersionCode = 10_000 + autoVersionPatch
val autoVersionName = "$baseAppVersionName.$autoVersionPatch"

fun sha256Bytes(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(input)

fun ByteArray.toHexUpper(): String = joinToString(separator = "") { "%02X".format(it) }

fun derivePayloadAesKey(signerHex: String, salt: ByteArray, packageName: String): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    md.update(signerHex.toByteArray(Charsets.UTF_8))
    md.update('|'.code.toByte())
    md.update(payloadKdfLabel.toByteArray(Charsets.UTF_8))
    md.update('|'.code.toByte())
    md.update(packageName.toByteArray(Charsets.UTF_8))
    md.update('|'.code.toByte())
    md.update(salt)
    return md.digest()
}

fun buildPayloadAad(packageName: String, signerHex: String): ByteArray =
    "$payloadKdfLabel|$packageName|$signerHex".toByteArray(Charsets.UTF_8)

fun resolveReleaseSignerSha256Hex(): String {
    val storePath = keyProperties.getProperty("storeFile")
        ?: throw GradleException("Missing key.properties storeFile for payload encryption")
    val storePassword = keyProperties.getProperty("storePassword")
        ?: throw GradleException("Missing key.properties storePassword for payload encryption")
    val keyAlias = keyProperties.getProperty("keyAlias")
        ?: throw GradleException("Missing key.properties keyAlias for payload encryption")

    val ksFile = rootProject.file(storePath)
    if (!ksFile.exists()) {
        throw GradleException("Signing keystore not found: ${ksFile.absolutePath}")
    }

    val candidates = buildList {
        keyProperties.getProperty("storeType")?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (storePath.endsWith(".p12", ignoreCase = true) || storePath.endsWith(".pfx", ignoreCase = true)) {
            add("PKCS12")
        }
        add(KeyStore.getDefaultType())
        add("JKS")
        add("PKCS12")
    }.distinct()

    var certBytes: ByteArray? = null
    var seenAliases: List<String> = emptyList()
    var resolvedAlias = keyAlias
    for (type in candidates) {
        val bytes = runCatching {
            val ks = KeyStore.getInstance(type)
            ksFile.inputStream().use { ks.load(it, storePassword.toCharArray()) }
            val aliases = ks.aliases().toList()
            seenAliases = aliases
            val chosenAlias = aliases.firstOrNull { it == keyAlias }
                ?: aliases.firstOrNull { it.equals(keyAlias, ignoreCase = true) }
                ?: aliases.firstOrNull { ks.isKeyEntry(it) && ks.getCertificate(it) != null }
                ?: aliases.firstOrNull { ks.getCertificate(it) != null }
                ?: return@runCatching null
            resolvedAlias = chosenAlias
            val cert = ks.getCertificate(chosenAlias) ?: return@runCatching null
            cert.encoded
        }.getOrNull()
        if (bytes != null) {
            certBytes = bytes
            break
        }
    }
    val encoded = certBytes ?: throw GradleException(
        "Cannot load cert for alias '$keyAlias' from keystore; available aliases: ${seenAliases.joinToString()}"
    )
    if (!resolvedAlias.equals(keyAlias, ignoreCase = false)) {
        println("resolveReleaseSignerSha256Hex: alias '$keyAlias' not found, fallback to '$resolvedAlias'")
    }
    return sha256Bytes(encoded).toHexUpper()
}

fun resolveReleaseSignerSha256HexOrEmpty(): String {
    return runCatching { resolveReleaseSignerSha256Hex() }.getOrDefault("")
}

fun encryptPayloadAesGcm(plain: ByteArray, signerHex: String, packageName: String): ByteArray {
    val salt = ByteArray(payloadAesSaltSize)
    val nonce = ByteArray(payloadAesNonceSize)
    val random = SecureRandom()
    random.nextBytes(salt)
    random.nextBytes(nonce)

    val key = derivePayloadAesKey(signerHex, salt, packageName)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
        Cipher.ENCRYPT_MODE,
        SecretKeySpec(key, "AES"),
        GCMParameterSpec(128, nonce)
    )
    cipher.updateAAD(buildPayloadAad(packageName, signerHex))
    val cipherData = cipher.doFinal(plain)

    val out = ByteArray(payloadAesHeaderSize + cipherData.size)
    System.arraycopy(payloadAesMagic, 0, out, 0, payloadAesMagic.size)
    System.arraycopy(salt, 0, out, payloadAesMagic.size, salt.size)
    System.arraycopy(nonce, 0, out, payloadAesMagic.size + salt.size, nonce.size)
    System.arraycopy(cipherData, 0, out, payloadAesHeaderSize, cipherData.size)
    return out
}

fun decryptPayloadAesGcm(encrypted: ByteArray, signerHex: String, packageName: String): ByteArray {
    if (encrypted.size <= payloadAesHeaderSize) {
        throw GradleException("Encrypted payload too small for AES header")
    }
    if (!encrypted.copyOfRange(0, payloadAesMagic.size).contentEquals(payloadAesMagic)) {
        throw GradleException("Encrypted payload magic mismatch")
    }

    val saltStart = payloadAesMagic.size
    val nonceStart = saltStart + payloadAesSaltSize
    val cipherStart = nonceStart + payloadAesNonceSize
    val salt = encrypted.copyOfRange(saltStart, nonceStart)
    val nonce = encrypted.copyOfRange(nonceStart, cipherStart)
    val cipherData = encrypted.copyOfRange(cipherStart, encrypted.size)

    val key = derivePayloadAesKey(signerHex, salt, packageName)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
        Cipher.DECRYPT_MODE,
        SecretKeySpec(key, "AES"),
        GCMParameterSpec(128, nonce)
    )
    cipher.updateAAD(buildPayloadAad(packageName, signerHex))
    return cipher.doFinal(cipherData)
}

fun resolveManifestEntryClassNames(manifestFile: File, appPackage: String): Set<String> {
    if (!manifestFile.exists()) return emptySet()
    val manifestText = manifestFile.readText(Charsets.UTF_8)
    val componentRegex = Regex(
        """<(application|activity|service|receiver|provider)\b[^>]*android:name\s*=\s*"([^"]+)""""
    )
    return componentRegex.findAll(manifestText)
        .mapNotNull { match ->
            val rawName = match.groupValues[2].trim()
            when {
                rawName.isBlank() -> null
                rawName.startsWith(".") -> appPackage + rawName
                rawName.startsWith(appPackage) -> rawName
                else -> null
            }
        }
        .toSet()
}

val autoMigratePayloadCandidates by tasks.registering {
    outputs.upToDateWhen { false }
    outputs.file(payloadMigrateReportFile)
    doLast {
        val packageRoot = "com.beenm.bnm"
        val srcRoot = project.file("src/main/java")
        val manifestFile = project.file("src/main/AndroidManifest.xml")
        if (!srcRoot.exists()) {
            throw GradleException("Source root not found: ${srcRoot.absolutePath}")
        }

        val componentFqcn = mutableSetOf<String>()
        if (manifestFile.exists()) {
            val manifestText = manifestFile.readText(Charsets.UTF_8)
            val regex = Regex("""android:name\s*=\s*"([^"]+)"""")
            regex.findAll(manifestText).forEach { match ->
                val value = match.groupValues[1].trim()
                if (value.isBlank()) return@forEach
                if (value.startsWith(".")) {
                    componentFqcn += packageRoot + value
                } else if (value.startsWith(packageRoot)) {
                    componentFqcn += value
                }
            }
        }

        val hardExcludeSuffix = setOf("Activity.kt", "Service.kt", "Receiver.kt", "Application.kt")
        val hardExcludePath = listOf(
            "com/beenm/bnm/core/security/",
            "com/beenm/bnm/ui/",
            "com/beenm/bnm/core/shizuku/"
        )
        val hardExcludeToken = listOf(
            "@Composable",
            "androidx.compose.",
            "androidx.work.",
            "ComponentActivity",
            "BroadcastReceiver",
            "AccessibilityService",
            "SecurityGuard",
            "com.beenm.bnm.core.security.",
            "com.beenm.bnm.BuildConfig",
            "com.beenm.bnm.MainActivity",
            "com.beenm.bnm.R",
            "IBnmShellService",
            "BnmShellUserService",
            "getInstalledApkMd5",
            "UpdatePolicyClient",
            "android.view.",
            "android.widget."
        )

        data class Item(val src: File, val rel: String, val fqcn: String)
        val skippedByReason = linkedMapOf<String, MutableList<String>>()
        val candidates = mutableListOf<Item>()

        srcRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                val rel = file.relativeTo(srcRoot).invariantSeparatorsPath
                if (!rel.startsWith("com/beenm/bnm/")) return@forEach

                val fqcn = rel.removeSuffix(".kt").removeSuffix(".java").replace('/', '.')
                val text = file.readText(Charsets.UTF_8)

                fun skip(reason: String) {
                    skippedByReason.getOrPut(reason) { mutableListOf() }.add(rel)
                }

                if (componentFqcn.contains(fqcn)) return@forEach skip("manifest_component")
                if (hardExcludeSuffix.any { rel.endsWith(it) }) return@forEach skip("entry_suffix")
                if (hardExcludePath.any { rel.startsWith(it) }) return@forEach skip("exclude_path")
                if (hardExcludeToken.any { text.contains(it) }) return@forEach skip("framework_token")

                candidates += Item(file, rel, fqcn)
            }

        payloadAutoSrcDir.deleteRecursively()
        payloadAutoSrcDir.mkdirs()

        candidates.forEach { item ->
            val outFile = File(payloadAutoSrcDir, item.rel)
            outFile.parentFile.mkdirs()
            val original = item.src.readText(Charsets.UTF_8)
            val comment = if (item.src.extension == "java") {
                "// AUTO-MIGRATED CANDIDATE. Source of truth stays in src/main/java.\n"
            } else {
                "// AUTO-MIGRATED CANDIDATE. Source of truth stays in src/main/java.\n"
            }
            outFile.writeText(comment + original, Charsets.UTF_8)
        }

        val report = buildString {
            appendLine("Payload auto migration report")
            appendLine("candidates=${candidates.size}")
            appendLine("outputDir=${payloadAutoSrcDir.invariantSeparatorsPath}")
            appendLine()
            appendLine("[migrated]")
            candidates.sortedBy { it.rel }.forEach { appendLine(it.rel) }
            appendLine()
            appendLine("[skipped]")
            skippedByReason.forEach { (reason, files) ->
                appendLine("$reason=${files.size}")
                files.sorted().take(200).forEach { appendLine("  $it") }
            }
        }
        val out = payloadMigrateReportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(report, Charsets.UTF_8)
    }
}

tasks.register("migrateAndAssembleProtectedRelease") {
    group = "release"
    description = "Auto-migrate payload candidates, then build protectedRelease APK."
    dependsOn(autoMigratePayloadCandidates)
    dependsOn(":app:assembleProtectedRelease")
}

val generateProtectedPayloadAsset by tasks.registering {
    outputs.upToDateWhen { false }
    outputs.dir(protectedPayloadAssetDir)
    doLast {
        val payloadSourceRoots = listOf(project.file("payload-src"), payloadAutoSrcDir)
            .filter { it.exists() }
        val payloadJavaFiles = payloadSourceRoots.asSequence()
            .flatMap { root ->
                root.walkTopDown().filter { it.isFile && it.extension.equals("java", ignoreCase = true) }
            }
            .toList()
        val payloadKotlinFiles = payloadSourceRoots.asSequence()
            .flatMap { root ->
                root.walkTopDown().filter { it.isFile && it.extension.equals("kt", ignoreCase = true) }
            }
            .toList()
        if (payloadJavaFiles.isEmpty() && payloadKotlinFiles.isEmpty()) {
            throw GradleException("No payload source (.java/.kt) under payload-src / payload-src-auto")
        }

        val sdkRoot = run {
            val localPropsFile = rootProject.file("local.properties")
            val localSdk = if (localPropsFile.exists()) {
                Properties().apply {
                    localPropsFile.inputStream().use { load(it) }
                }.getProperty("sdk.dir")
            } else {
                null
            }
            localSdk
                ?: System.getenv("ANDROID_HOME")
                ?: System.getenv("ANDROID_SDK_ROOT")
                ?: throw GradleException("sdk.dir / ANDROID_HOME / ANDROID_SDK_ROOT not found")
        }
        val platformsDir = File(sdkRoot, "platforms")
        val androidJar = listOf("android-36", "android-35", "android-34", "android-33")
            .map { File(platformsDir, "$it/android.jar") }
            .firstOrNull { it.exists() }
            ?: throw GradleException("android.jar not found under: ${platformsDir.absolutePath}")

        val buildToolsDir = File(sdkRoot, "build-tools/35.0.0")
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val d8 = File(buildToolsDir, if (isWindows) "d8.bat" else "d8")
        if (!d8.exists()) {
            throw GradleException("d8 not found: ${d8.absolutePath}")
        }

        val payloadWorkDir = layout.buildDirectory.dir("intermediates/payload/protectedRelease").get().asFile
        val classesDir = File(payloadWorkDir, "classes")
        val dexDir = File(payloadWorkDir, "dex")
        val depDir = File(payloadWorkDir, "deps")
        payloadWorkDir.deleteRecursively()
        classesDir.mkdirs()
        dexDir.mkdirs()
        depDir.mkdirs()

        // Compile payload sources into plain .class files, then D8 into a single classes.dex,
        // then encrypt into assets.
        fun materializeCompileJars(artifacts: Set<File>, outDir: File): List<File> {
            val jars = mutableListOf<File>()
            artifacts.forEach { file ->
                when (file.extension.lowercase()) {
                    "jar" -> jars += file
                    "aar" -> {
                        // kotlinc/javac cannot use .aar directly; extract classes.jar and embedded libs/*.jar.
                        val base = file.nameWithoutExtension + "-" + file.length()
                        val aarOut = File(outDir, base)
                        aarOut.mkdirs()
                        ZipFile(file).use { zip ->
                            zip.entries().asSequence().forEach { entry ->
                                val name = entry.name
                                val isJar = name == "classes.jar" || (name.startsWith("libs/") && name.endsWith(".jar"))
                                if (!isJar) return@forEach
                                val outName = name.replace('/', '_')
                                val outFile = File(aarOut, outName)
                                if (!outFile.exists() || outFile.length() == 0L) {
                                    zip.getInputStream(entry).use { input ->
                                        outFile.outputStream().use { output -> input.copyTo(output) }
                                    }
                                }
                                jars += outFile
                            }
                        }
                    }
                }
            }
            return jars.distinctBy { it.absolutePath }
        }

        val compileArtifacts = configurations.getByName("protectedReleaseCompileClasspath").resolve()
        val compileJars = materializeCompileJars(compileArtifacts, depDir)
        val compileCp = compileJars.joinToString(separator = File.pathSeparator) { it.absolutePath }

        if (payloadKotlinFiles.isNotEmpty()) {
            val compilerCp = payloadKotlinc.resolve().joinToString(separator = File.pathSeparator) { it.absolutePath }
            if (compilerCp.isBlank()) {
                throw GradleException("payloadKotlinc is empty; cannot compile Kotlin payload sources")
            }
            project.javaexec {
                mainClass.set("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
                classpath = files(payloadKotlinc)
                args = listOf(
                    "-no-stdlib",
                    "-no-reflect",
                    "-jvm-target", "11",
                    "-d", classesDir.absolutePath,
                    "-classpath", listOf(androidJar.absolutePath, compileCp, classesDir.absolutePath)
                        .filter { it.isNotBlank() }
                        .joinToString(separator = File.pathSeparator)
                ) + payloadKotlinFiles.map { it.absolutePath }
            }
        }

        val javacCmd = if (isWindows) "javac.exe" else "javac"
        if (payloadJavaFiles.isNotEmpty()) {
            project.exec {
                commandLine(
                    listOf(
                        javacCmd,
                        "-encoding", "UTF-8",
                        "-source", "11",
                        "-target", "11",
                        "-cp", listOf(androidJar.absolutePath, compileCp, classesDir.absolutePath)
                            .filter { it.isNotBlank() }
                            .joinToString(separator = File.pathSeparator),
                        "-d", classesDir.absolutePath
                    ) + payloadJavaFiles.map { it.absolutePath }
                )
            }
        }

        val nonClassFiles = classesDir.walkTopDown()
            .filter { it.isFile && !it.extension.equals("class", ignoreCase = true) }
            .toList()
        nonClassFiles.forEach { it.delete() }
        if (nonClassFiles.isNotEmpty()) {
            println("generateProtectedPayloadAsset: pruned ${nonClassFiles.size} non-class files before D8")
        }

        val payloadClassFiles = classesDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("class", ignoreCase = true) }
            .map { it.absolutePath }
            .toList()
        if (payloadClassFiles.isEmpty()) {
            throw GradleException("Payload compile produced no class files")
        }
        val payloadJar = File(payloadWorkDir, "payload-classes.jar")
        JarOutputStream(payloadJar.outputStream().buffered()).use { jar ->
            payloadClassFiles.forEach { classPath ->
                val classFile = File(classPath)
                val entryName = classFile.relativeTo(classesDir).invariantSeparatorsPath
                val entry = JarEntry(entryName).apply {
                    time = classFile.lastModified()
                }
                jar.putNextEntry(entry)
                classFile.inputStream().use { input -> input.copyTo(jar) }
                jar.closeEntry()
            }
        }
        val d8Input = payloadJar.absolutePath

        if (isWindows) {
            project.exec {
                commandLine(
                    listOf(
                        "cmd",
                        "/c",
                        d8.absolutePath,
                        "--min-api", "24",
                        "--output", dexDir.absolutePath
                    ) + d8Input
                )
            }
        } else {
            project.exec {
                commandLine(
                    listOf(
                        d8.absolutePath,
                        "--min-api", "24",
                        "--output", dexDir.absolutePath
                    ) + d8Input
                )
            }
        }

        val payloadDex = File(dexDir, "classes.dex")
        if (!payloadDex.exists()) {
            throw GradleException("Payload dex missing: ${payloadDex.absolutePath}")
        }
        val plain = payloadDex.readBytes()
        if (plain.isEmpty()) {
            throw GradleException("Payload dex is empty")
        }

        val signerHex = resolveReleaseSignerSha256Hex()
        val encrypted = encryptPayloadAesGcm(
            plain = plain,
            signerHex = signerHex,
            packageName = payloadBindPackage
        )

        val outDir = protectedPayloadAssetDir.get().asFile
        val outFile = File(outDir, protectedPayloadAssetName)
        outFile.parentFile.mkdirs()
        outFile.writeBytes(encrypted)
    }
}

val generateObfuscationDictionary by tasks.registering {
    outputs.file(obfuscationDictionaryFile)
    doLast {
        val chars = charArrayOf('o', 'O', '0')
        obfuscationDictionaryFile.parentFile?.mkdirs()
        obfuscationDictionaryFile.bufferedWriter(Charsets.US_ASCII).use { writer ->
            for (i in 1..2000) {
                var n = i
                val builder = StringBuilder()
                while (n > 0) {
                    val index = n % 3
                    builder.append(chars[index])
                    n /= 3
                }
                val name = builder.reverse().toString().padStart(7, 'o') +
                    chars[i % 3] + chars[(i * 2) % 3]
                writer.appendLine(name)
            }
        }
    }
}

val verifyNativeSinkCoverage by tasks.registering {
    outputs.file(nativeSinkReportFile)
    doLast {
        data class NativeSinkMethod(
            val path: String,
            val line: Int,
            val name: String,
            val external: Boolean
        )

        val funPattern = Regex("""\bfun\s+([A-Za-z0-9_]+)\s*\(""")
        val methods = mutableListOf<NativeSinkMethod>()
        val sourcesRoot = project.file("src/main/java")
        if (sourcesRoot.exists()) {
            sourcesRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val rel = file.relativeTo(project.projectDir).invariantSeparatorsPath
                    val lines = file.readLines()
                    var pendingAnnotationLine = -1
                    for (i in lines.indices) {
                        val line = lines[i].trim()
                        if (line.startsWith("@NativeSink")) {
                            pendingAnnotationLine = i + 1
                            continue
                        }
                        if (pendingAnnotationLine < 0) continue
                        if (line.isBlank() || line.startsWith("@")) continue
                        val match = funPattern.find(line)
                        if (match != null) {
                            methods += NativeSinkMethod(
                                path = rel,
                                line = i + 1,
                                name = match.groupValues[1],
                                external = line.contains("external fun")
                            )
                        }
                        pendingAnnotationLine = -1
                    }
                }
        }

        if (methods.isEmpty()) {
            throw GradleException(
                "NativeSink check failed: no @NativeSink method found."
            )
        }

        val nonExternal = methods.filterNot { it.external }
        if (nonExternal.isNotEmpty()) {
            val preview = nonExternal.joinToString(separator = "\n") {
                "${it.path}:${it.line} ${it.name} is not external"
            }
            throw GradleException(
                "NativeSink check failed: annotated methods must be external.\n$preview"
            )
        }

        val minRequired = 3
        if (methods.size < minRequired) {
            throw GradleException(
                "NativeSink check failed: expected >= $minRequired @NativeSink methods, got ${methods.size}."
            )
        }

        val report = buildString {
            appendLine("NativeSink methods: ${methods.size}")
            methods.forEach {
                appendLine("${it.path}:${it.line} ${it.name} external=${it.external}")
            }
        }
        val out = nativeSinkReportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(report, Charsets.UTF_8)
    }
}

tasks.matching {
    it.name in setOf("minifyReleaseWithR8", "assembleRelease", "bundleRelease")
}.configureEach {
    dependsOn(generateObfuscationDictionary)
    dependsOn(verifyNativeSinkCoverage)
}

tasks.matching {
    it.name in setOf("minifyProtectedReleaseWithR8", "assembleProtectedRelease", "bundleProtectedRelease")
}.configureEach {
    dependsOn(generateObfuscationDictionary)
    dependsOn(verifyNativeSinkCoverage)
    dependsOn(autoMigratePayloadCandidates)
    dependsOn(generateProtectedPayloadAsset)
}

tasks.matching { it.name == "assembleDebug" }.configureEach {
    dependsOn(verifyNativeSinkCoverage)
}

tasks.matching { it.name == "mergeProtectedReleaseAssets" }.configureEach {
    dependsOn(generateProtectedPayloadAsset)
}

val verifyReleaseHardening by tasks.registering {
    doLast {
        val mappingFile = layout.buildDirectory.file("outputs/mapping/release/mapping.txt").get().asFile
        if (!mappingFile.exists() && releaseMinifyEnabled) {
            throw GradleException("mapping.txt not found. Run assembleRelease first.")
        }

        if (mappingFile.exists()) {
            val allowedUnobfuscated = resolveManifestEntryClassNames(
                manifestFile = project.file("src/main/AndroidManifest.xml"),
                appPackage = payloadBindPackage
            ) + setOf(
                // Loaded by WorkManager / Shizuku using runtime class names outside AndroidManifest.xml.
                "com.beenm.bnm.core.update.UpdateCheckWorker",
                "com.beenm.bnm.core.shizuku.IBnmShellService",
                "com.beenm.bnm.core.shizuku.IBnmShellService\$Stub",
                "com.beenm.bnm.core.shizuku.IBnmShellService\$Stub\$Proxy",
                "com.beenm.bnm.core.shizuku.BnmShellUserService",
                "com.beenm.bnm.core.security.oO0OooO0",
                "com.beenm.bnm.core.security.Oo0oO0o0"
            )
            val classPattern = Regex("""^(com\.beenm\.bnm\.[^ ]+) -> ([^:]+):$""")
            val leakedClasses = mutableListOf<String>()
            mappingFile.useLines { lines ->
                lines.forEach { line ->
                    val match = classPattern.matchEntire(line.trim()) ?: return@forEach
                    val from = match.groupValues[1]
                    val to = match.groupValues[2]
                    if (from == to && from !in allowedUnobfuscated) {
                        leakedClasses += from
                    }
                }
            }
            if (leakedClasses.isNotEmpty()) {
                val preview = leakedClasses.take(15).joinToString(separator = "\n")
                throw GradleException(
                    "Hardening check failed: unobfuscated app classes detected.\n$preview"
                )
            }
        } else {
            logger.lifecycle(
                "verifyReleaseHardening: skip mapping leak check because release minify is disabled."
            )
        }

        val apkFile = listOf(
            layout.buildDirectory.file("outputs/apk/release/app-release.apk").get().asFile,
            layout.buildDirectory.file("outputs/apk/release/app-release-unsigned.apk").get().asFile
        ).firstOrNull { it.exists() }
        if (apkFile == null || !apkFile.exists()) {
            throw GradleException("Release APK not found in outputs/apk/release")
        }

        ZipFile(apkFile).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            val hasV1SignerEntry = names.any { entry ->
                val upper = entry.uppercase()
                upper.startsWith("META-INF/") &&
                    (upper.endsWith(".RSA") || upper.endsWith(".EC") || upper.endsWith(".DSA"))
            }
            if (!hasV1SignerEntry && !isCommunityEdition) {
                throw GradleException("Hardening check failed: v1 signer entry missing in META-INF")
            }

            val requiredSo = listOf("libo0Ooo0O0.so", "libOoO0o00o.so")
            if (!skipNativeBuild) {
                requiredSo.forEach { so ->
                    val exists = names.any { it.endsWith("/$so") }
                    if (!exists) {
                        throw GradleException("Hardening check failed: missing native lib $so in APK")
                    }
                }
            }

            val dexEntries = names.filter { it == "classes.dex" || it.matches(Regex("""classes\d+\.dex""")) }
                .sortedWith(
                    compareBy<String> { name ->
                        if (name == "classes.dex") 1 else {
                            Regex("""classes(\d+)\.dex""").matchEntire(name)
                                ?.groupValues
                                ?.getOrNull(1)
                                ?.toIntOrNull()
                                ?: Int.MAX_VALUE
                        }
                    }
                )
            if (dexEntries.isEmpty()) {
                throw GradleException("Hardening check failed: no dex entries found in APK")
            }

            val forbiddenEntries = names.filter { entry ->
                val lower = entry.lowercase()
                lower.contains("signaturekiller") || lower.contains("srpatch")
            }
            if (forbiddenEntries.isNotEmpty()) {
                throw GradleException(
                    "Hardening check failed: tamper markers in APK entries: ${forbiddenEntries.joinToString()}"
                )
            }

        }
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(verifyReleaseHardening)
}

val verifyProtectedReleaseHardening by tasks.registering {
    doLast {
        val apkFile = layout.buildDirectory.file("outputs/apk/protectedRelease/app-protectedRelease.apk").get().asFile
        if (!apkFile.exists()) {
            throw GradleException("Protected APK not found: ${apkFile.absolutePath}")
        }

        ZipFile(apkFile).use { zip ->
            val payloadEntry = zip.getEntry("assets/$protectedPayloadAssetName")
                ?: throw GradleException("Protected hardening failed: missing assets/$protectedPayloadAssetName")

            val payloadBytes = zip.getInputStream(payloadEntry).use { it.readBytes() }
            if (payloadBytes.size < 640) {
                throw GradleException(
                    "Protected hardening failed: payload too small (${payloadBytes.size} bytes)"
                )
            }

            val plainMagic = byteArrayOf(0x64, 0x65, 0x78, 0x0A) // "dex\n"
            if (payloadBytes.size >= 4 &&
                payloadBytes[0] == plainMagic[0] &&
                payloadBytes[1] == plainMagic[1] &&
                payloadBytes[2] == plainMagic[2] &&
                payloadBytes[3] == plainMagic[3]
            ) {
                throw GradleException("Protected hardening failed: payload appears unencrypted")
            }

            if (payloadBytes.size < payloadAesHeaderSize || !payloadBytes.copyOfRange(0, payloadAesMagic.size)
                    .contentEquals(payloadAesMagic)
            ) {
                throw GradleException("Protected hardening failed: payload AES header missing")
            }

            val signerHex = resolveReleaseSignerSha256Hex()
            val decoded = decryptPayloadAesGcm(payloadBytes, signerHex, payloadBindPackage)
            val decodedMagic = decoded.copyOfRange(0, 4)
            if (!decodedMagic.contentEquals(plainMagic)) {
                throw GradleException(
                    "Protected hardening failed: payload cannot decrypt to dex header with signer-bound key"
                )
            }
        }
    }
}

val verifyPayloadDemoPlacement by tasks.registering {
    outputs.file(payloadDemoReportFile)
    doLast {
        val apkFile = layout.buildDirectory.file("outputs/apk/protectedRelease/app-protectedRelease.apk").get().asFile
        if (!apkFile.exists()) {
            throw GradleException("Protected APK not found: ${apkFile.absolutePath}")
        }

        val demoMarker = "com/beenm/bnm/payload/PayloadDemo"
        ZipFile(apkFile).use { zip ->
            val classesDexEntry = zip.getEntry("classes.dex")
                ?: throw GradleException("Demo verify failed: classes.dex missing")
            val mainDexText = zip.getInputStream(classesDexEntry).use { input ->
                String(input.readBytes(), Charsets.ISO_8859_1)
            }
            val payloadOnlyMarkers = listOf(
                demoMarker,
                "com/beenm/bnm/payload/UpdatePolicyPayload"
            )
            val leaked = payloadOnlyMarkers.filter { marker -> mainDexText.contains(marker) }
            if (leaked.isNotEmpty()) {
                throw GradleException("Demo verify failed: payload-only class leaked into main dex: ${leaked.joinToString()}")
            }
            // Heuristic: the protectedRelease main dex should not include obvious update-client implementation markers.
            val mainDexForbiddenMarkers = listOf(
                "BNM_UpdateClient",
                "parsePolicy",
                "BNM_UpdatePayload"
            )
            val oldHits = mainDexForbiddenMarkers.filter { marker -> mainDexText.contains(marker) }
            if (oldHits.isNotEmpty()) {
                throw GradleException(
                    "Demo verify failed: update markers still found in main dex (expected moved to payload): ${oldHits.joinToString()}"
                )
            }

            val payloadEntry = zip.getEntry("assets/$protectedPayloadAssetName")
                ?: throw GradleException("Demo verify failed: payload asset missing")
            val encrypted = zip.getInputStream(payloadEntry).use { it.readBytes() }
            if (encrypted.isEmpty()) {
                throw GradleException("Demo verify failed: payload asset is empty")
            }
            val signerHex = resolveReleaseSignerSha256Hex()
            val decoded = decryptPayloadAesGcm(encrypted, signerHex, payloadBindPackage)
            val payloadText = String(decoded, Charsets.ISO_8859_1)
            val missing = payloadOnlyMarkers.filterNot { marker -> payloadText.contains(marker) }
            if (missing.isNotEmpty()) {
                throw GradleException("Demo verify failed: missing payload class in payload dex: ${missing.joinToString()}")
            }
            val payloadRequiredMarkers = listOf(
                "BNM_UpdatePayload",
                "Ljava/net/HttpURLConnection;"
            )
            val payloadMissingMarkers = payloadRequiredMarkers.filterNot { marker -> payloadText.contains(marker) }
            if (payloadMissingMarkers.isNotEmpty()) {
                throw GradleException(
                    "Demo verify failed: expected update payload markers not found in payload dex: ${payloadMissingMarkers.joinToString()}"
                )
            }

            val report = buildString {
                appendLine("Payload demo placement check")
                appendLine("apk=${apkFile.invariantSeparatorsPath}")
                appendLine("markers=${payloadOnlyMarkers.joinToString()}")
                appendLine("mainDexContainsMarkers=false")
                appendLine("payloadContainsMarkers=true")
                appendLine("mainDexSize=${mainDexText.length}")
                appendLine("payloadDexDecodedSize=${payloadText.length}")
            }
            val out = payloadDemoReportFile.get().asFile
            out.parentFile.mkdirs()
            out.writeText(report, Charsets.UTF_8)
        }
    }
}

tasks.register("demoProtectedRelease") {
    group = "verification"
    description = "Build protectedRelease and verify demo payload class placement."
    dependsOn(":app:assembleProtectedRelease")
    dependsOn(verifyPayloadDemoPlacement)
}

tasks.matching { it.name == "assembleProtectedRelease" }.configureEach {
    finalizedBy(verifyProtectedReleaseHardening)
    finalizedBy(verifyPayloadDemoPlacement)
}

android {
    namespace = "com.beenm.bnm"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.beenm.bnm"
        minSdk = 24
        targetSdk = 36
        versionCode = autoVersionCode
        versionName = autoVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Default to fail-closed behavior without user-visible diagnostics in production variants.
        buildConfigField("boolean", "SHOW_SECURITY_TOAST", "false")
        buildConfigField("boolean", "SECURITY_FORENSICS_AUTO_DUMP", "false")
        buildConfigField("boolean", "DISABLE_SECURITY_CHECKS", "true")
        // Phase 1 trust boundary: debug builds keep local modding/hot-patch tools;
        // official release variants must not allow external code to replace core
        // classes or built-in plugins.
        buildConfigField("boolean", "ALLOW_CORE_PATCH", "true")
        buildConfigField("boolean", "ALLOW_BUILTIN_OVERRIDE", "true")
        buildConfigField("boolean", "ALLOW_ON_DEVICE_COMPILE", "true")
        buildConfigField("boolean", "REQUIRE_PLUGIN_SIGNATURE", "false")
        buildConfigField("boolean", "REQUIRE_UPDATE_SIGNATURE", "false")
        buildConfigField("boolean", "ENABLE_PAYLOAD_LOADER", "false")
        buildConfigField("String", "PAYLOAD_ASSET_NAME", "\"\"")
        buildConfigField("String", "PAYLOAD_KDF_LABEL", "\"BNM-PAYLOAD-V2\"")
        buildConfigField("String", "EXPECTED_SIGNER_SHA256", "\"${resolveReleaseSignerSha256HexOrEmpty()}\"")
        buildConfigField("boolean", "COMMUNITY_EDITION", isCommunityEdition.toString())
        buildConfigField(
            "String",
            "PLUGIN_COMPOSITION_ASSET",
            if (isCommunityEdition) "\"plugins/composition.json\"" else "\"plugins/composition.json\""
        )
    }

    signingConfigs {
        create("release") {
            val storePath = keyProperties.getProperty("storeFile")
            val storePass = keyProperties.getProperty("storePassword")
            val alias = keyProperties.getProperty("keyAlias")
            val aliasPass = keyProperties.getProperty("keyPassword")

            if (!storePath.isNullOrBlank() &&
                !storePass.isNullOrBlank() &&
                !alias.isNullOrBlank() &&
                !aliasPass.isNullOrBlank()
            ) {
                storeFile = file(storePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = aliasPass
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

        buildTypes {
            debug {
                // 调试包独立包名，可与正式版同时安装，不覆盖用户正式数据。
                applicationIdSuffix = ".debug"
                isMinifyEnabled = false
                isShrinkResources = false
                versionNameSuffix = "-debug-ime8"
                resValue("string", "app_name", "BNM 调试")
                // Keep local diagnostics in debug builds only.
                buildConfigField("boolean", "SHOW_SECURITY_TOAST", "true")
                // 诊断包关闭启动安全取证：debug 无 R8 重命名时 native 桥会按旧包名找类并崩溃。
                buildConfigField("boolean", "SECURITY_FORENSICS_AUTO_DUMP", "false")
                buildConfigField("boolean", "DISABLE_SECURITY_CHECKS", "true")
                buildConfigField("boolean", "ALLOW_CORE_PATCH", (!isCommunityEdition).toString())
                buildConfigField("boolean", "ALLOW_BUILTIN_OVERRIDE", (!isCommunityEdition).toString())
                buildConfigField("boolean", "ALLOW_ON_DEVICE_COMPILE", (!isCommunityEdition).toString())
                buildConfigField("boolean", "REQUIRE_PLUGIN_SIGNATURE", "false")
                buildConfigField("boolean", "REQUIRE_UPDATE_SIGNATURE", "false")
            }
            release {
                signingConfig = signingConfigs.getByName("release").takeIf {
                    !keyProperties.getProperty("storeFile").isNullOrBlank() &&
                        !keyProperties.getProperty("storePassword").isNullOrBlank()
                }
                isMinifyEnabled = releaseMinifyEnabled
                isShrinkResources = releaseShrinkResourcesEnabled
                isDebuggable = false
                buildConfigField("boolean", "SHOW_SECURITY_TOAST", "false")
                buildConfigField("boolean", "SECURITY_FORENSICS_AUTO_DUMP", "false")
                buildConfigField("boolean", "DISABLE_SECURITY_CHECKS", "true")
                buildConfigField("boolean", "ALLOW_CORE_PATCH", "false")
                buildConfigField("boolean", "ALLOW_BUILTIN_OVERRIDE", "false")
                buildConfigField("boolean", "ALLOW_ON_DEVICE_COMPILE", "false")
                buildConfigField("boolean", "REQUIRE_PLUGIN_SIGNATURE", "true")
                buildConfigField("boolean", "REQUIRE_UPDATE_SIGNATURE", "true")
                ndk {
                    // Publishing a phone APK does not need emulator-only x86/x86_64 OCR binaries.
                    abiFilters += listOf("arm64-v8a", "armeabi-v7a")
                    debugSymbolLevel = "NONE"
                }
                proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro"
                )
            }
            create("protectedRelease") {
                initWith(getByName("release"))
                matchingFallbacks += listOf("release")
                buildConfigField("boolean", "SHOW_SECURITY_TOAST", "false")
                buildConfigField("boolean", "SECURITY_FORENSICS_AUTO_DUMP", "false")
                buildConfigField("boolean", "DISABLE_SECURITY_CHECKS", "true")
                buildConfigField("boolean", "ALLOW_CORE_PATCH", "false")
                buildConfigField("boolean", "ALLOW_BUILTIN_OVERRIDE", "false")
                buildConfigField("boolean", "ALLOW_ON_DEVICE_COMPILE", "false")
                buildConfigField("boolean", "REQUIRE_PLUGIN_SIGNATURE", "true")
                buildConfigField("boolean", "REQUIRE_UPDATE_SIGNATURE", "true")
                buildConfigField("boolean", "ENABLE_PAYLOAD_LOADER", "true")
                buildConfigField("String", "PAYLOAD_ASSET_NAME", "\"$protectedPayloadAssetName\"")
            }
        }
    sourceSets {
        getByName("debug") {
            java.srcDir(if (isCommunityEdition) "src/communityDebug/java" else "src/officialDebug/java")
        }
        getByName("release") {
            java.srcDir(if (isCommunityEdition) "src/communityRelease/java" else "src/officialRelease/java")
        }
        getByName("protectedRelease") {
            java.srcDir(
                if (isCommunityEdition) "src/communityProtectedRelease/java"
                else "src/officialProtectedRelease/java"
            )
        }
        getByName("protectedRelease") {
            assets.srcDir(protectedPayloadAssetDir)
        }
        getByName("test") {
            java.srcDir(if (isCommunityEdition) "src/testCommunity/java" else "src/testOfficial/java")
        }
        // 设备端编译插件/补丁时用的"全量 App 类索引"（让手机上能编译引用任意 App 内部类的源码）
        getByName("main") {
            assets.srcDir(bnmAppApiAssetDir)
            java.srcDir(if (isCommunityEdition) "src/community/java" else "src/official/java")
            assets.srcDir(if (isCommunityEdition) "src/community/assets" else "src/official/assets")
            res.srcDir(if (isCommunityEdition) "src/community/res" else "src/official/res")
            manifest.srcFile(
                if (isCommunityEdition) "src/community/AndroidManifest.xml"
                else "src/main/AndroidManifest.xml"
            )
        }
    }
    // 单测里 android.util.Log 等桩方法返回默认值，避免"not mocked"打断纯逻辑测试
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
        // 稳定 Kotlin 模块名：插件 DEX 里对 internal 成员的 JVM 名形如 $app，
        // 不再随 debug/release 变成 $app_debug / $app_release，整壳插件才能跨构建型使用。
        freeCompilerArgs += listOf("-module-name=app")
    }
    buildFeatures {
        aidl = true
        buildConfig = true
        compose = true
    }

    if (!skipNativeBuild) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    lint {
        checkReleaseBuilds = false
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.work.runtime.ktx)
    implementation("com.github.leffelmania:android-midi-lib:-SNAPSHOT")
    // 脚本引擎：让用户直接写 JS 代码扩展 BNM（BNM/插件/<id>/scripts 目录）
    implementation(libs.rhino)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Used by generateProtectedPayloadAsset to compile payload Kotlin sources.
    payloadKotlinc("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.0.21")
}

