package com.beenm.bnm.core

import com.beenm.bnm.BuildConfig

/**
 * Phase 1 build-time trust boundary for the official release.
 *
 * Debug builds keep the local modding workflow (core dex patch, on-device source
 * compilation, external override of built-in plugins). Official release builds
 * treat the APK core and built-in plugins as read-only: external code may only
 * contribute through the public plugin contract and cannot replace core classes
 * or built-in plugin implementations.
 */
object BnmBuildPolicy {
    val allowCorePatch: Boolean get() = BuildConfig.ALLOW_CORE_PATCH
    val allowBuiltinOverride: Boolean get() = BuildConfig.ALLOW_BUILTIN_OVERRIDE
    val allowOnDeviceCompile: Boolean get() = BuildConfig.ALLOW_ON_DEVICE_COMPILE
    val requirePluginSignature: Boolean get() = BuildConfig.REQUIRE_PLUGIN_SIGNATURE
    val requireUpdateSignature: Boolean get() = BuildConfig.REQUIRE_UPDATE_SIGNATURE

    /** True for release/protectedRelease variants. */
    val officialRelease: Boolean get() = !allowCorePatch && !allowBuiltinOverride && !allowOnDeviceCompile
}
