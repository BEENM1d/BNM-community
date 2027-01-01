// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

tasks.register("hardenRelease") {
    group = "release"
    description = "Build release APK with local hardening setup (R8 + native checks)."
    dependsOn(":app:assembleRelease")
}
