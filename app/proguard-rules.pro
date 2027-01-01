# Entry components referenced by Android framework/manifest.
-keep class com.beenm.bnm.BnmApp
-keep,allowobfuscation class com.beenm.bnm.MainActivity
-keep,allowobfuscation class com.beenm.bnm.BnmAccessibilityService
-keep,allowobfuscation class com.beenm.bnm.plugins.overlayengine.OverlayService
-keep,allowobfuscation class com.beenm.bnm.BootReceiver

# Shizuku user-service bridge depends on stable AIDL descriptors and service entrypoints.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.api.** { *; }
-keep class moe.shizuku.server.** { *; }
-keep class com.beenm.bnm.core.shizuku.IBnmShellService { *; }
-keep class com.beenm.bnm.core.shizuku.IBnmShellService$Stub { *; }
-keep class com.beenm.bnm.core.shizuku.IBnmShellService$Stub$Proxy { *; }
-keep class com.beenm.bnm.core.shizuku.BnmShellUserService { *; }
-keepclassmembers class com.beenm.bnm.core.shizuku.BnmShellUserService {
    public <init>(android.content.Context);
    public boolean sendKeyEvent(int);
    public boolean runShellCommand(java.lang.String);
    public void destroy();
}

# Keep JNI bridge names stable for native lookup.
-keep class com.beenm.bnm.core.security.oO0OooO0
-keep class com.beenm.bnm.core.security.Oo0oO0o0

# Payload path may instantiate Kotlin-generated data classes via reflection.
-keep class kotlin.jvm.internal.Intrinsics { *; }

# Keep generic signatures and annotations to avoid runtime incompatibilities.
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod

# Harder reverse engineering defaults.
-repackageclasses ''
-allowaccessmodification
-overloadaggressively
-adaptclassstrings
-renamesourcefileattribute a
-classobfuscationdictionary obfuscation-dictionary.txt
-obfuscationdictionary obfuscation-dictionary.txt
-packageobfuscationdictionary obfuscation-dictionary.txt

# Keep native entry points non-shrinkable.
-keepclassmembers class com.beenm.bnm.core.security.oO0OooO0 {
    public static java.lang.String detectRisk(java.lang.String);
    public static void crashNow(int);
    private native java.lang.String x(java.lang.String);
    private native long p(long);
    private native void k(int);
    private native java.lang.String s(java.lang.String,long,java.lang.String);
    private native java.lang.String d();
}
-keepclassmembers class com.beenm.bnm.core.security.Oo0oO0o0 {
    public static java.lang.String detectRisk(android.content.Context,java.lang.String,boolean,boolean);
    public static java.lang.String detectStartupRisk(android.content.Context,java.lang.String,boolean,boolean);
    private native java.lang.String y(android.content.Context,java.lang.String,boolean,boolean);
    private native java.lang.String u(android.content.Context,java.lang.String,boolean,boolean);
    private native java.lang.String p(android.content.Context,java.lang.String);
    private native java.lang.String c(android.content.Context,java.lang.String,long);
    private native java.lang.String d();
}

# Release log stripping.
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}
